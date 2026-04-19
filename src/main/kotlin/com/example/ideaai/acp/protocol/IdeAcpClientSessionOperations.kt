package com.example.ideaai.acp.protocol

import com.agentclientprotocol.common.ClientSessionOperations
import com.agentclientprotocol.common.FileSystemOperations
import com.agentclientprotocol.model.CreateTerminalResponse
import com.agentclientprotocol.model.EnvVariable
import com.agentclientprotocol.model.KillTerminalCommandResponse
import com.agentclientprotocol.model.PermissionOption
import com.agentclientprotocol.model.PermissionOptionKind
import com.agentclientprotocol.model.ReadTextFileResponse
import com.agentclientprotocol.model.ReleaseTerminalResponse
import com.agentclientprotocol.model.RequestPermissionOutcome
import com.agentclientprotocol.model.RequestPermissionResponse
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.model.TerminalExitStatus
import com.agentclientprotocol.model.TerminalOutputResponse
import com.agentclientprotocol.model.WaitForTerminalExitResponse
import com.agentclientprotocol.model.WriteTextFileResponse
import com.example.ideaai.acp.model.AcpStreamEvent
import com.example.ideaai.acp.model.DebugBlockPayload
import com.example.ideaai.acp.model.InteractionOptionPayload
import com.example.ideaai.acp.model.InteractionRequestPayload
import com.example.ideaai.acp.model.ToolBlockPayload
import com.example.ideaai.acp.model.WriteDiffPayload
import com.example.ideaai.acp.tooling.AcpToolActionService
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.createDirectories

internal class IdeAcpClientSessionOperations(
    private val project: Project,
    private val toolActionService: AcpToolActionService,
    private val debugToolEvents: Boolean,
    private val interactionBridge: AcpInteractionBridge,
    private val onToolUiEvent: (AcpStreamEvent) -> Unit,
) : ClientSessionOperations, FileSystemOperations {
    private val log = Logger.getInstance(IdeAcpClientSessionOperations::class.java)
    private val terminals = ConcurrentHashMap<String, ManagedTerminal>()
    private val pendingWriteRequestIdByKey = ConcurrentHashMap<String, String>()
    private val pendingPreviewByRequestId = ConcurrentHashMap<String, PermissionWritePreview>()

    override suspend fun requestPermissions(
        toolCall: SessionUpdate.ToolCallUpdate,
        permissions: List<PermissionOption>,
        _meta: JsonElement?,
    ): RequestPermissionResponse {
        if (permissions.isEmpty()) {
            return RequestPermissionResponse(RequestPermissionOutcome.Cancelled, _meta)
        }
        val operationKeys = if (isLikelyFileMutation(toolCall)) {
            deriveOperationKeys(
                path = toolCall.locations?.firstOrNull()?.path,
                rawTitle = toolCall.title,
            )
        } else {
            emptySet()
        }
        val permissionPreview = if (debugToolEvents) null else parsePermissionWritePreview(toolCall)
        var interactionRequestId: String? = null
        emitToolBlock(
            title = "Permission request",
            details = buildString {
                append("tool: ${toolCall.title ?: "unknown"}\n")
                append("options:\n")
                permissions.forEach { option ->
                    append("- ${option.kind}: ${option.name}\n")
                }
            },
        )
        log.info("ACP permission request: tool='${toolCall.title}', options=${permissions.size}")
        emitDebug(
            title = "DEBUG PERMISSION REQUEST",
            details = buildString {
                append("tool: ${toolCall.title ?: "unknown"}\n")
                append("toolCallId: ${toolCall.toolCallId}\n")
                append("options: ${permissions.size}")
            },
        )

        val selectedOptionId = requestChoice(
            title = "ACP Permission Request",
            message = formatPermissionMessage(toolCall),
            options = permissions.map { permission ->
                InteractionOptionPayload(
                    id = permission.optionId.toString(),
                    label = when (permission.kind) {
                        PermissionOptionKind.ALLOW_ONCE -> "Allow Once: ${permission.name}"
                        PermissionOptionKind.ALLOW_ALWAYS -> "Always Allow: ${permission.name}"
                        PermissionOptionKind.REJECT_ONCE -> "Deny Once: ${permission.name}"
                        PermissionOptionKind.REJECT_ALWAYS -> "Always Deny: ${permission.name}"
                    },
                )
            },
            onRequestCreated = { requestId ->
                interactionRequestId = requestId
                if (permissionPreview != null) {
                    pendingPreviewByRequestId[requestId] = permissionPreview
                }
            },
            onRequestDispatched = { requestId ->
                if (!debugToolEvents) {
                    emitPermissionWritePreview(requestId)
                }
            },
        )
        val selectedOption = permissions.firstOrNull { it.optionId.toString() == selectedOptionId }
        if (!debugToolEvents && selectedOption != null && isAllowOption(selectedOption.kind) && interactionRequestId != null) {
            operationKeys.forEach { pendingWriteRequestIdByKey[it] = interactionRequestId.orEmpty() }
        }
        emitDebug(
            title = "DEBUG PERMISSION DECISION",
            details = selectedOption?.let { "selected: ${it.kind}:${it.name}" } ?: "selected: cancelled",
        )

        return if (selectedOption != null) {
            RequestPermissionResponse(RequestPermissionOutcome.Selected(selectedOption.optionId), _meta)
        } else {
            RequestPermissionResponse(RequestPermissionOutcome.Cancelled, _meta)
        }
    }

    override suspend fun notify(notification: SessionUpdate, _meta: JsonElement?) {
        // No-op: chat UI consumes prompt-scoped events.
    }

    override suspend fun fsReadTextFile(
        path: String,
        line: UInt?,
        limit: UInt?,
        _meta: JsonElement?,
    ): ReadTextFileResponse {
        val fileName = File(path).name.ifBlank { path }
        emitToolBlock(
            title = "Read $fileName",
            details = "path: $path\nline: ${line ?: "start"}\nlimit: ${limit ?: "all"}",
        )

        val file = resolvePath(path)
        val fullText = file.readText(StandardCharsets.UTF_8)

        val sliced = if (line != null || limit != null) {
            val lines = fullText.lines()
            val start = ((line ?: 1u).toInt() - 1).coerceAtLeast(0)
            val endExclusive = if (limit != null) (start + limit.toInt()).coerceAtMost(lines.size) else lines.size
            lines.subList(start.coerceAtMost(lines.size), endExclusive).joinToString("\n")
        } else {
            fullText
        }

        return ReadTextFileResponse(content = sliced, _meta = _meta)
    }

    override suspend fun fsWriteTextFile(
        path: String,
        content: String,
        _meta: JsonElement?,
    ): WriteTextFileResponse {
        val targetFile = resolvePath(path)
        val before = if (targetFile.exists()) targetFile.readText(StandardCharsets.UTF_8) else ""
        val after = content
        val fileName = File(path).name.ifBlank { path }
        val linkedInteractionRequestId = if (debugToolEvents) null else consumeLinkedWriteRequestId(path)

        val actionId = toolActionService.registerWriteDiff(path = path, before = before, after = after)
        emitToolBlock(
            title = "Write $fileName",
            details = buildString {
                append("path: $path\n")
                append("proposed bytes: ${after.toByteArray(StandardCharsets.UTF_8).size}\n")
                append(buildAddedPreview(before, after))
            },
        )
        onToolUiEvent(
            AcpStreamEvent.WriteDiffEvent(
                WriteDiffPayload(
                    actionId = actionId,
                    path = path,
                    addedLines = countAddedLines(before, after),
                    interactionRequestId = linkedInteractionRequestId,
                ),
            ),
        )

        targetFile.toPath().parent?.createDirectories()
        targetFile.writeText(after, StandardCharsets.UTF_8)
        return WriteTextFileResponse(_meta = _meta)
    }

    override suspend fun terminalCreate(
        command: String,
        args: List<String>,
        cwd: String?,
        env: List<EnvVariable>,
        outputByteLimit: ULong?,
        _meta: JsonElement?,
    ): CreateTerminalResponse {
        emitToolBlock(
            title = "terminal/create",
            details = buildString {
                append("command: ").append((listOf(command) + args).joinToString(" ")).append("\n")
                append("cwd: ").append(cwd ?: (project.basePath ?: System.getProperty("user.dir"))).append("\n")
                if (env.isNotEmpty()) append("env count: ${env.size}\n")
            },
        )

        val processBuilder = ProcessBuilder(listOf(command) + args)
        processBuilder.redirectErrorStream(true)
        val dir = cwd?.let(::File) ?: project.basePath?.let(::File)
        if (dir != null) processBuilder.directory(dir)
        env.forEach { processBuilder.environment()[it.name] = it.value }

        val process = processBuilder.start()
        val terminalId = UUID.randomUUID().toString()
        val managed = ManagedTerminal(process = process, outputByteLimit = outputByteLimit?.toLong())
        terminals[terminalId] = managed
        managed.startCaptureThread()

        return CreateTerminalResponse(terminalId = terminalId, _meta = _meta)
    }

    override suspend fun terminalOutput(
        terminalId: String,
        _meta: JsonElement?,
    ): TerminalOutputResponse {
        emitToolBlock(title = "terminal/output", details = "terminalId: $terminalId")

        val terminal = terminals[terminalId] ?: error("Unknown terminal: $terminalId")
        val (output, truncated) = terminal.consumeOutput()
        val exitStatus = if (!terminal.process.isAlive) {
            TerminalExitStatus(exitCode = terminal.process.exitValue().toUInt())
        } else {
            null
        }
        return TerminalOutputResponse(output = output, truncated = truncated, exitStatus = exitStatus, _meta = _meta)
    }

    override suspend fun terminalWaitForExit(
        terminalId: String,
        _meta: JsonElement?,
    ): WaitForTerminalExitResponse {
        emitToolBlock(title = "terminal/wait_for_exit", details = "terminalId: $terminalId")

        val terminal = terminals[terminalId] ?: error("Unknown terminal: $terminalId")
        val code = terminal.process.waitFor()
        return WaitForTerminalExitResponse(exitCode = code.toUInt(), _meta = _meta)
    }

    override suspend fun terminalKill(
        terminalId: String,
        _meta: JsonElement?,
    ): KillTerminalCommandResponse {
        emitToolBlock(title = "terminal/kill", details = "terminalId: $terminalId")

        val terminal = terminals[terminalId] ?: error("Unknown terminal: $terminalId")
        terminal.process.destroyForcibly()
        return KillTerminalCommandResponse(_meta = _meta)
    }

    override suspend fun terminalRelease(
        terminalId: String,
        _meta: JsonElement?,
    ): ReleaseTerminalResponse {
        emitToolBlock(title = "terminal/release", details = "terminalId: $terminalId")

        val terminal = terminals.remove(terminalId)
        terminal?.process?.destroy()
        return ReleaseTerminalResponse(_meta = _meta)
    }

    private fun resolvePath(raw: String): File {
        val candidate = File(raw)
        if (candidate.isAbsolute) return candidate
        return project.basePath?.let { File(it, raw) } ?: candidate
    }

    private suspend fun requestChoice(
        title: String,
        message: String,
        options: List<InteractionOptionPayload>,
        onRequestCreated: (String) -> Unit = {},
        onRequestDispatched: (String) -> Unit = {},
    ): String? {
        emitDebug(
            title = "DEBUG INTERACTION REQUEST",
            details = "title: $title\noptions: ${options.size}",
        )
        val requestId = "consent-${UUID.randomUUID()}"
        onRequestCreated(requestId)
        val deferred = interactionBridge.register(requestId)
        onToolUiEvent(
            AcpStreamEvent.InteractionRequestEvent(
                InteractionRequestPayload(
                    requestId = requestId,
                    title = title,
                    message = message,
                    options = options,
                ),
            ),
        )
        onRequestDispatched(requestId)
        return runCatching { deferred.await() }.getOrNull()
    }

    private fun emitPermissionWritePreview(requestId: String) {
        val preview = pendingPreviewByRequestId.remove(requestId) ?: return
        val actionId = toolActionService.registerWriteDiff(
            path = preview.path,
            before = preview.before,
            after = preview.after,
        )
        onToolUiEvent(
            AcpStreamEvent.WriteDiffEvent(
                WriteDiffPayload(
                    actionId = actionId,
                    path = preview.path,
                    addedLines = countAddedLines(preview.before, preview.after),
                    interactionRequestId = requestId,
                    preview = true,
                ),
            ),
        )
    }

    private fun isLikelyFileMutation(toolCall: SessionUpdate.ToolCallUpdate): Boolean {
        val haystack = buildString {
            append(toolCall.title.orEmpty()).append(' ')
            append(toolCall.rawInput?.toString().orEmpty()).append(' ')
            append(toolCall.rawOutput?.toString().orEmpty())
        }.lowercase(Locale.ROOT)
        return "write" in haystack ||
            "edit" in haystack ||
            "diff" in haystack ||
            "=>" in haystack ||
            "fs/write_text_file" in haystack
    }

    private fun isAllowOption(kind: PermissionOptionKind): Boolean {
        return kind == PermissionOptionKind.ALLOW_ONCE || kind == PermissionOptionKind.ALLOW_ALWAYS
    }

    private fun deriveOperationKeys(path: String?, rawTitle: String?): Set<String> {
        val keys = linkedSetOf<String>()
        path?.trim()?.takeIf { it.isNotBlank() }?.let { normalized ->
            keys += normalizePathKey(normalized)
            keys += normalizePathKey(File(normalized).name)
        }

        val title = rawTitle?.trim().orEmpty()
        if (title.isNotBlank()) {
            Regex("""([A-Za-z0-9._/\-\\]+)""").findAll(title).forEach { match ->
                val token = match.value.trim().trim('"')
                if (token.contains('.')) {
                    keys += normalizePathKey(token)
                    keys += normalizePathKey(File(token).name)
                }
            }
            val beforeColon = title.substringBefore(':', "").trim().trim('"')
            if (beforeColon.isNotBlank()) {
                keys += normalizePathKey(beforeColon)
                keys += normalizePathKey(File(beforeColon).name)
            }
        }
        return keys.filter { it.isNotBlank() }.toSet()
    }

    private fun consumeLinkedWriteRequestId(path: String): String? {
        val fullPath = normalizePathKey(path)
        val fileName = normalizePathKey(File(path).name.ifBlank { path })
        return pendingWriteRequestIdByKey.remove(fullPath)
            ?: pendingWriteRequestIdByKey.remove(fileName)
            ?: pendingWriteRequestIdByKey.entries.firstOrNull { (key, _) ->
                key.endsWith("/$fileName") || key == fileName
            }?.let { entry ->
                pendingWriteRequestIdByKey.remove(entry.key)
            }
    }

    private fun formatPermissionMessage(toolCall: SessionUpdate.ToolCallUpdate): String {
        val rawTitle = toolCall.title?.ifBlank { "Tool call" } ?: "Tool call"
        val parsed = parseCommandWithDescription(rawTitle)
        return if (parsed != null) {
            buildString {
                append("Agent requests permission for operation:\n\n")
                append("Command:\n")
                append("$ ")
                append(parsed.command)
                append('\n')
                if (!parsed.description.isNullOrBlank()) {
                    append("\nDescription: ")
                    append(parsed.description)
                    append('\n')
                }
                append("\nChoose how to proceed:")
            }
        } else {
            buildString {
                append("Agent requests permission for operation:\n")
                append(rawTitle)
                append("\n\nChoose how to proceed:")
            }
        }
    }

    private fun parsePermissionWritePreview(toolCall: SessionUpdate.ToolCallUpdate): PermissionWritePreview? {
        val path = toolCall.locations?.firstOrNull()?.path
            ?: parsePathFromTitle(toolCall.title)
            ?: return null

        val source = toolCall.title.orEmpty()
        val arrowIndex = source.indexOf("=>")
        if (arrowIndex <= 0 || arrowIndex >= source.length - 2) return null

        val left = source.substring(0, arrowIndex).substringAfter(':', "").trim().trim('"')
        val right = source.substring(arrowIndex + 2).trim().trim('"')
        if (left.isBlank() || right.isBlank()) return null
        if (left == right) return null

        return PermissionWritePreview(
            path = path,
            before = left + "\n",
            after = right + "\n",
        )
    }

    private fun parsePathFromTitle(rawTitle: String?): String? {
        val title = rawTitle?.trim().orEmpty()
        if (title.isBlank()) return null
        val beforeColon = title.substringBefore(':', "").trim().trim('"')
        if (beforeColon.isBlank()) return null
        return if (beforeColon.contains('.') || beforeColon.contains('/') || beforeColon.contains('\\')) {
            beforeColon
        } else {
            null
        }
    }

    private fun parseCommandWithDescription(rawTitle: String): ParsedPermissionCommand? {
        val trimmed = rawTitle.trim()
        if (trimmed.isEmpty()) return null

        val withDescription = Regex("""^(.*)\s+\(([^()]*)\)\s*$""").matchEntire(trimmed)
        val commandCandidate = withDescription?.groupValues?.get(1)?.trim() ?: trimmed
        val description = withDescription?.groupValues?.get(2)?.trim()

        val looksLikeCommand =
            commandCandidate.contains("&&") ||
            commandCandidate.contains("||") ||
            commandCandidate.startsWith("./") ||
            commandCandidate.startsWith("/") ||
            commandCandidate.startsWith("cd ") ||
            commandCandidate.contains(" --") ||
            commandCandidate.contains(" /")

        if (!looksLikeCommand) return null
        return ParsedPermissionCommand(command = commandCandidate, description = description)
    }

    private suspend fun askAllowDenyViaFlow(title: String, message: String): Boolean {
        val selected = requestChoice(
            title = title,
            message = message,
            options = listOf(
                InteractionOptionPayload(id = "allow", label = "Allow"),
                InteractionOptionPayload(id = "deny", label = "Deny"),
            ),
        )
        return selected == "allow"
    }

    private fun emitToolBlock(title: String, details: String) {
        onToolUiEvent(AcpStreamEvent.ToolBlockEvent(ToolBlockPayload(title = title, details = details)))
    }

    private fun emitDebug(title: String, details: String) {
        if (!debugToolEvents) return
        onToolUiEvent(AcpStreamEvent.DebugBlockEvent(DebugBlockPayload(title = title, details = details)))
    }

    private fun buildAddedPreview(before: String, after: String): String {
        val beforeSet = before.lines().toSet()
        val addedLines = after.lines().filter { it !in beforeSet && it.isNotBlank() }
        if (addedLines.isEmpty()) return "added lines: 0"
        val preview = addedLines.take(20).joinToString(separator = "\n")
        val more = (addedLines.size - 20).coerceAtLeast(0)
        return buildString {
            append("added lines: ${addedLines.size}\n")
            append("added preview:\n")
            append(preview)
            if (more > 0) append("\n... +$more more")
        }
    }

    private fun countAddedLines(before: String, after: String): Int {
        val beforeSet = before.lines().toSet()
        return after.lines().count { it !in beforeSet && it.isNotBlank() }
    }

    private class ManagedTerminal(
        val process: Process,
        private val outputByteLimit: Long?,
    ) {
        private val outputBuffer = StringBuilder()
        @Volatile private var truncatedSinceLastRead: Boolean = false

        fun startCaptureThread() {
            val thread = Thread {
                runCatching {
                    process.inputStream.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            appendOutput(line + "\n")
                        }
                    }
                }
            }
            thread.isDaemon = true
            thread.name = "ACP-Terminal-Capture"
            thread.start()
        }

        @Synchronized
        fun appendOutput(text: String) {
            outputBuffer.append(text)
            val limit = outputByteLimit ?: return
            val currentBytes = outputBuffer.toString().toByteArray(StandardCharsets.UTF_8).size.toLong()
            if (currentBytes > limit) {
                val charsToKeep = (outputBuffer.length * 0.7).toInt().coerceAtLeast(1)
                outputBuffer.delete(0, outputBuffer.length - charsToKeep)
                truncatedSinceLastRead = true
            }
        }

        @Synchronized
        fun consumeOutput(): Pair<String, Boolean> {
            val out = outputBuffer.toString()
            outputBuffer.setLength(0)
            val truncated = truncatedSinceLastRead
            truncatedSinceLastRead = false
            return out to truncated
        }
    }

    private data class ParsedPermissionCommand(
        val command: String,
        val description: String?,
    )

    private data class PermissionWritePreview(
        val path: String,
        val before: String,
        val after: String,
    )

    private fun normalizePathKey(value: String): String {
        return value.trim().replace('\\', '/').lowercase(Locale.ROOT)
    }
}
