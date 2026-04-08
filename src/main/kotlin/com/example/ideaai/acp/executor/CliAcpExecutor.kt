package com.example.ideaai.acp.executor

import com.agentclientprotocol.client.Client
import com.agentclientprotocol.client.ClientInfo
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.common.ClientSessionOperations
import com.agentclientprotocol.common.Event
import com.agentclientprotocol.common.FileSystemOperations
import com.agentclientprotocol.common.SessionCreationParameters
import com.agentclientprotocol.model.ClientCapabilities
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.CreateTerminalResponse
import com.agentclientprotocol.model.EnvVariable
import com.agentclientprotocol.model.FileSystemCapability
import com.agentclientprotocol.model.Implementation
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
import com.agentclientprotocol.protocol.Protocol
import com.agentclientprotocol.transport.StdioTransport
import com.example.ideaai.acp.model.AcpRunnerProfile
import com.example.ideaai.acp.tooling.AcpToolActionService
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.Base64
import kotlin.io.path.createDirectories

class CliAcpExecutor(
    private val project: Project,
) : AcpExecutor {
    private val log = Logger.getInstance(CliAcpExecutor::class.java)
    private val toolActionService = project.service<AcpToolActionService>()
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }
    private val writeToolCallIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var process: Process? = null
    @Volatile private var scope: CoroutineScope? = null
    @Volatile private var protocol: Protocol? = null
    @Volatile private var client: Client? = null
    @Volatile private var session: ClientSession? = null
    @Volatile private var initialized: Boolean = false
    @Volatile private var currentDeltaConsumer: ((String) -> Unit)? = null
    @Volatile private var connectionKey: String? = null

    @Synchronized
    override fun executePrompt(profile: AcpRunnerProfile, prompt: String, onDelta: (String) -> Unit): Result<Unit> {
        if (!profile.enabled) {
            return Result.failure(IllegalStateException("ACP profile is disabled"))
        }
        if (profile.command.isBlank()) {
            return Result.failure(
                IllegalStateException("ACP profile command is empty. Configure it in Settings > Tools > ACP Runners."),
            )
        }

        return runCatching {
            log.info("ACP executePrompt started: profile='${profile.name}', promptLength=${prompt.length}")
            ensureConnected(profile)
            ensureInitialized(profile)
            ensureSession(profile)

            val activeSession = session ?: error("ACP session is not initialized")
            runBlocking {
                withTimeout(profile.timeoutSeconds * 1000L) {
                    currentDeltaConsumer = onDelta
                    if (profile.debugToolEvents) {
                        onDelta(
                            debugBlockMarker(
                                title = "DEBUG PROMPT START",
                                details = "profile: ${profile.name}\npromptLength: ${prompt.length}",
                            ),
                        )
                    }
                    activeSession.prompt(listOf(ContentBlock.Text(prompt.trim()))).collect { event ->
                        if (profile.debugToolEvents) {
                            val eventKind = when (event) {
                                is Event.SessionUpdateEvent -> "SessionUpdateEvent"
                                is Event.PromptResponseEvent -> "PromptResponseEvent"
                            }
                            onDelta(
                                debugBlockMarker(
                                    title = "DEBUG EVENT: $eventKind",
                                    details = "timestampMs: ${System.currentTimeMillis()}",
                                ),
                            )
                        }
                        when (event) {
                            is Event.SessionUpdateEvent -> handleSessionUpdate(event.update, onDelta, profile.debugToolEvents)
                            is Event.PromptResponseEvent -> {
                                // Prompt completed; nothing extra to emit.
                            }
                        }
                    }
                }
            }
            log.info("ACP executePrompt completed successfully: profile='${profile.name}'")
        }.onFailure {
            log.warn("ACP executePrompt failed: ${it.message}", it)
            resetConnection()
        }.also {
            currentDeltaConsumer = null
        }
    }

    private fun ensureConnected(profile: AcpRunnerProfile) {
        val expectedKey = buildConnectionKey(profile)
        if (
            process?.isAlive == true &&
            protocol != null &&
            client != null &&
            scope != null &&
            connectionKey == expectedKey
        ) {
            return
        }

        resetConnection()

        val args = splitCommandLine(profile.args)
        val command = mutableListOf(profile.command).apply { addAll(args) }
        val workingDir = project.basePath?.let(::File)

        val started = ProcessBuilder(command)
            .directory(workingDir)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        log.info("ACP process started: pid=${started.pid()}, command='${command.joinToString(" ")}'")

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val transport = StdioTransport(
            parentScope = newScope,
            ioDispatcher = Dispatchers.IO,
            input = started.inputStream.asSource().buffered(),
            output = started.outputStream.asSink().buffered(),
        )
        val newProtocol = Protocol(newScope, transport)
        newProtocol.start()

        process = started
        scope = newScope
        protocol = newProtocol
        client = Client(newProtocol)
        connectionKey = expectedKey
    }

    private fun ensureInitialized(profile: AcpRunnerProfile) {
        if (initialized) return

        runBlocking {
            val activeClient = client ?: error("ACP client is not initialized")
            activeClient.initialize(
                ClientInfo(
                    capabilities = ClientCapabilities(
                        fs = FileSystemCapability(readTextFile = true),
                        terminal = true,
                    ),
                    implementation = Implementation(
                        name = "idea-ai-helper",
                        version = "0.1.1",
                    ),
                ),
            )
        }

        initialized = true
    }

    private fun ensureSession(profile: AcpRunnerProfile) {
        if (session != null) return

        val cwd = project.basePath ?: System.getProperty("user.dir")
        runBlocking {
            val activeClient = client ?: error("ACP client is not initialized")
            session = activeClient.newSession(
                SessionCreationParameters(cwd = cwd, mcpServers = emptyList()),
            ) { _, _ ->
                IdeClientSessionOperations(
                    project = project,
                    toolActionService = toolActionService,
                    debugToolEvents = profile.debugToolEvents,
                ) { marker ->
                    currentDeltaConsumer?.invoke(marker)
                }
            }
            log.info("ACP session created: cwd='$cwd'")
        }
    }

    private fun handleSessionUpdate(
        update: SessionUpdate,
        onDelta: (String) -> Unit,
        debugToolEvents: Boolean,
    ) {
        when (update) {
            is SessionUpdate.AgentMessageChunk -> {
                val text = (update.content as? ContentBlock.Text)?.text ?: return
                if (text.isNotBlank()) onDelta(text)
            }
            is SessionUpdate.ToolCall -> {
                if (isFileWriteCall(update)) {
                    writeToolCallIds += update.toolCallId.toString()
                }
                if (debugToolEvents) {
                    onDelta(
                        debugBlockMarker(
                            title = "DEBUG TOOL_CALL: ${update.title.ifBlank { "unnamed" }}",
                            details = buildString {
                                append("status: ${update.status ?: "unknown"}\n")
                                append("kind: ${update.kind ?: "unknown"}\n")
                                if (update.locations.isNotEmpty()) append("locations: ${update.locations.size}\n")
                                if (update.content.isNotEmpty()) append("content items: ${update.content.size}\n")
                                val rawInput = update.rawInput
                                if (rawInput != null) {
                                    append("rawInput:\n")
                                    append(formatJson(rawInput))
                                    append('\n')
                                }
                                val rawOutput = update.rawOutput
                                if (rawOutput != null) {
                                    append("rawOutput:\n")
                                    append(formatJson(rawOutput))
                                    append('\n')
                                }
                            },
                        ),
                    )
                }
            }
            is SessionUpdate.ToolCallUpdate -> {
                if (debugToolEvents) {
                    val debugTitle = when {
                        isFileWriteUpdate(update) -> "DEBUG TOOL_UPDATE(WRITE): ${update.title ?: update.toolCallId.toString()}"
                        else -> "DEBUG TOOL_UPDATE: ${update.title ?: update.toolCallId.toString()}"
                    }
                    onDelta(
                        debugBlockMarker(
                            title = debugTitle,
                            details = buildString {
                                append("status: ${update.status ?: "unknown"}\n")
                                append("kind: ${update.kind ?: "unknown"}\n")
                                if (!update.locations.isNullOrEmpty()) append("locations: ${update.locations?.size ?: 0}\n")
                                if (!update.content.isNullOrEmpty()) append("content items: ${update.content?.size ?: 0}\n")
                                val rawInput = update.rawInput
                                if (rawInput != null) {
                                    append("rawInput:\n")
                                    append(formatJson(rawInput))
                                    append('\n')
                                }
                                val rawOutput = update.rawOutput
                                if (rawOutput != null) {
                                    append("rawOutput:\n")
                                    append(formatJson(rawOutput))
                                    append('\n')
                                }
                            },
                        ),
                    )
                }

                if (!isFileWriteUpdate(update)) return
                val path = update.locations?.firstOrNull()?.path
                val rawWriteInfo = extractRawWriteInfo(update.rawOutput)
                val diffs = update.content
                    ?.filterIsInstance<com.agentclientprotocol.model.ToolCallContent.Diff>()
                    .orEmpty()
                val diffMarkers = mutableListOf<String>()
                diffs.forEach { diff ->
                    val actionId = toolActionService.registerWriteDiff(
                        path = diff.path,
                        before = diff.oldText ?: "",
                        after = diff.newText,
                    )
                    diffMarkers += writeDiffMarker(
                        actionId = actionId,
                        path = diff.path,
                        toolCallId = update.toolCallId.toString(),
                    )
                }
                if (diffMarkers.isEmpty() && !rawWriteInfo?.fileDiff.isNullOrBlank()) {
                    val rawPath = (path ?: rawWriteInfo?.fileName ?: "file").replace("]", "")
                    val rawActionId = toolActionService.registerUnifiedWriteDiff(
                        path = rawPath,
                        unifiedDiff = rawWriteInfo!!.fileDiff!!,
                    )
                    diffMarkers += writeDiffMarker(
                        actionId = rawActionId,
                        path = rawPath,
                        toolCallId = update.toolCallId.toString(),
                    )
                }
                val title = buildWriteTitle(path, diffs, rawWriteInfo?.fileName)
                onDelta(
                    buildString {
                        append(
                            toolBlockMarker(
                                toolCallId = update.toolCallId.toString(),
                                title = title,
                                details = buildString {
                                    append("status: ${update.status ?: "unknown"}\n")
                                    val effectivePath = path ?: rawWriteInfo?.fileName
                                    if (!effectivePath.isNullOrBlank()) append("path: $effectivePath\n")
                                    if (diffs.isNotEmpty()) {
                                        append("diff: available\n")
                                        diffs.forEach { diff ->
                                            val (added, removed) = lineStats(diff.oldText.orEmpty(), diff.newText)
                                            append("changed: ${diff.path} (+$added/-$removed)\n")
                                        }
                                    } else if (!rawWriteInfo?.fileDiff.isNullOrBlank()) {
                                        val addedLines = extractAddedLinesFromUnifiedDiff(rawWriteInfo!!.fileDiff)
                                        append("diff: available (raw)\n")
                                        append("added lines: ${addedLines.size}\n")
                                        if (addedLines.isNotEmpty()) {
                                            append("added preview:\n")
                                            append(addedLines.take(20).joinToString("\n"))
                                            if (addedLines.size > 20) append("\n... +${addedLines.size - 20} more")
                                            append('\n')
                                        }
                                    }
                                    if (update.rawOutput != null) append("rawOutput: ${update.rawOutput}\n")
                                },
                            ),
                        )
                        if (diffMarkers.isNotEmpty()) {
                            append('\n')
                            append(diffMarkers.joinToString(separator = "\n"))
                        }
                    },
                )
                val status = update.status?.toString()?.lowercase()
                if (status == "completed" || status == "failed") {
                    writeToolCallIds.remove(update.toolCallId.toString())
                }
            }
            else -> Unit
        }
    }

    private fun isFileWriteCall(update: SessionUpdate.ToolCall): Boolean {
        val title = update.title.toString().lowercase()
        if ("write_text_file" in title) return true
        val rawInput = update.rawInput?.toString()?.lowercase() ?: ""
        return "\"fs/write_text_file\"" in rawInput || "write_text_file" in rawInput
    }

    private fun isFileWriteUpdate(update: SessionUpdate.ToolCallUpdate): Boolean {
        if (writeToolCallIds.contains(update.toolCallId.toString())) return true
        if (update.content?.any { it is com.agentclientprotocol.model.ToolCallContent.Diff } == true) return true
        if (extractRawWriteInfo(update.rawOutput) != null) return true
        val title = update.title?.toString()?.lowercase() ?: ""
        if ("write_text_file" in title) return true
        val rawInput = update.rawInput?.toString()?.lowercase() ?: ""
        return "\"fs/write_text_file\"" in rawInput || "write_text_file" in rawInput
    }

    private fun buildWriteTitle(
        fallbackPath: String?,
        diffs: List<com.agentclientprotocol.model.ToolCallContent.Diff>,
        rawFileName: String? = null,
    ): String {
        if (diffs.isNotEmpty()) {
            val first = diffs.first()
            val firstName = File(first.path).name.ifBlank { first.path }
            return if (diffs.size == 1) "Write $firstName" else "Write $firstName +${diffs.size - 1}"
        }
        val pathName = (fallbackPath ?: rawFileName)?.let { File(it).name.ifBlank { it } } ?: "file"
        return "Write $pathName"
    }

    private fun lineStats(oldText: String, newText: String): Pair<Int, Int> {
        val oldLines = oldText.lines().toSet()
        val newLines = newText.lines().toSet()
        val added = (newLines - oldLines).size
        val removed = (oldLines - newLines).size
        return added to removed
    }

    private data class RawWriteInfo(
        val fileName: String?,
        val fileDiff: String?,
    )

    private fun extractRawWriteInfo(rawOutput: JsonElement?): RawWriteInfo? {
        val obj = rawOutput as? JsonObject ?: return null
        val fileName = (obj["fileName"] as? JsonPrimitive)?.contentOrNullSafe()
        val fileDiff = (obj["fileDiff"] as? JsonPrimitive)?.contentOrNullSafe()
        if (fileName.isNullOrBlank() && fileDiff.isNullOrBlank()) return null
        return RawWriteInfo(fileName = fileName, fileDiff = fileDiff)
    }

    private fun JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { this.content }.getOrNull()

    private fun extractAddedLinesFromUnifiedDiff(diff: String): List<String> {
        return diff.lineSequence()
            .filter { it.startsWith("+") && !it.startsWith("+++") }
            .map { it.removePrefix("+") }
            .filter { it.isNotBlank() }
            .toList()
    }

    private fun formatJson(element: JsonElement): String {
        return runCatching { prettyJson.encodeToString(JsonElement.serializer(), element) }.getOrElse { element.toString() }
    }

    private fun resetConnection() {
        log.info("ACP resetConnection invoked")
        runCatching { protocol?.close() }
        runCatching { scope?.cancel("ACP reset") }
        runCatching {
            process?.toHandle()?.descendants()?.forEach { child ->
                runCatching { child.destroyForcibly() }
            }
        }
        runCatching { process?.destroyForcibly() }

        process = null
        scope = null
        protocol = null
        client = null
        session = null
        initialized = false
        connectionKey = null
        writeToolCallIds.clear()
    }

    private fun buildConnectionKey(profile: AcpRunnerProfile): String {
        val cwd = project.basePath ?: System.getProperty("user.dir")
        return "${profile.command}\u0000${profile.args}\u0000$cwd"
    }

    private fun splitCommandLine(raw: String): List<String> {
        val result = mutableListOf<String>()
        if (raw.isBlank()) return result

        val current = StringBuilder()
        var quote: Char? = null
        var escaping = false

        for (char in raw) {
            if (escaping) {
                current.append(char)
                escaping = false
                continue
            }

            when {
                char == '\\' -> escaping = true
                quote != null && char == quote -> quote = null
                quote == null && (char == '"' || char == '\'') -> quote = char
                quote == null && char.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        result += current.toString()
                        current.setLength(0)
                    }
                }
                else -> current.append(char)
            }
        }

        if (current.isNotEmpty()) {
            result += current.toString()
        }
        return result
    }

    override fun close() {
        resetConnection()
    }

    private fun toolBlockMarker(toolCallId: String? = null, title: String, details: String): String {
        val encodedToolCallId = toolCallId?.let {
            Base64.getEncoder().encodeToString(it.toByteArray(StandardCharsets.UTF_8))
        }
        val encodedTitle = Base64.getEncoder().encodeToString(title.toByteArray(StandardCharsets.UTF_8))
        val encodedDetails = Base64.getEncoder().encodeToString(details.toByteArray(StandardCharsets.UTF_8))
        return if (encodedToolCallId != null) {
            "[[ACP_TOOL_BLOCK|$encodedToolCallId|$encodedTitle|$encodedDetails]]"
        } else {
            "[[ACP_TOOL_BLOCK|$encodedTitle|$encodedDetails]]"
        }
    }

    private fun debugBlockMarker(title: String, details: String): String {
        val encodedTitle = Base64.getEncoder().encodeToString(title.toByteArray(StandardCharsets.UTF_8))
        val encodedDetails = Base64.getEncoder().encodeToString(details.toByteArray(StandardCharsets.UTF_8))
        return "[[ACP_DEBUG_BLOCK|$encodedTitle|$encodedDetails]]"
    }

    private fun writeDiffMarker(actionId: String, path: String, toolCallId: String? = null): String {
        val safePath = path.replace("]", "")
        return if (toolCallId.isNullOrBlank()) {
            "[[ACP_WRITE_DIFF|$actionId|$safePath]]"
        } else {
            "[[ACP_WRITE_DIFF|$toolCallId|$actionId|$safePath]]"
        }
    }

}

private class IdeClientSessionOperations(
    private val project: Project,
    private val toolActionService: AcpToolActionService,
    private val debugToolEvents: Boolean,
    private val onToolUiMarker: (String) -> Unit,
) : ClientSessionOperations, FileSystemOperations {
    private val log = Logger.getInstance(IdeClientSessionOperations::class.java)
    private val terminals = ConcurrentHashMap<String, ManagedTerminal>()

    override suspend fun requestPermissions(
        toolCall: SessionUpdate.ToolCallUpdate,
        permissions: List<PermissionOption>,
        _meta: JsonElement?,
    ): RequestPermissionResponse {
        if (permissions.isEmpty()) {
            return RequestPermissionResponse(RequestPermissionOutcome.Cancelled, _meta)
        }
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

        val selectedOption = askPermissionOption(
            title = "ACP Permission Request",
            message = formatPermissionMessage(toolCall),
            permissions = permissions,
        )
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
        val allowRead = askAllowDeny(
            title = "ACP File Read",
            message = buildString {
                append("Agent wants to read file:\n")
                append(path)
                if (line != null || limit != null) {
                    append("\n\nRange:")
                    append(" line=")
                    append(line ?: "start")
                    append(", limit=")
                    append(limit ?: "all")
                }
            },
        )
        if (!allowRead) {
            error("Operation denied by user: fs/read_text_file")
        }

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

        val actionId = toolActionService.registerWriteDiff(path = path, before = before, after = after)
        emitToolBlock(
            title = "Write $fileName",
            details = buildString {
                append("path: $path\n")
                append("proposed bytes: ${after.toByteArray(StandardCharsets.UTF_8).size}\n")
                append(buildAddedPreview(before, after))
            },
        )
        onToolUiMarker("[[ACP_WRITE_DIFF|$actionId|${path.replace("]", "")}]]")

        val allowWrite = askAllowDeny(
            title = "ACP File Write",
            message = buildString {
                append("Agent wants to write file:\n")
                append(path)
                append("\n\nApply these changes?")
            },
        )
        if (!allowWrite) {
            error("Operation denied by user: fs/write_text_file")
        }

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
        val allowCreate = askAllowDeny(
            title = "ACP Terminal Create",
            message = buildString {
                append("Agent wants to start a terminal command:\n")
                append((listOf(command) + args).joinToString(" "))
                append("\n\ncwd: ")
                append(cwd ?: (project.basePath ?: System.getProperty("user.dir")))
                if (env.isNotEmpty()) {
                    append("\n\nenv: ")
                    append(env.joinToString { "${it.name}=***" })
                }
            },
        )
        if (!allowCreate) {
            error("Operation denied by user: terminal/create")
        }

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
        val allowOutput = askAllowDeny(
            title = "ACP Terminal Output",
            message = "Agent wants to read output from terminal:\n$terminalId",
        )
        if (!allowOutput) {
            error("Operation denied by user: terminal/output")
        }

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
        val allowWait = askAllowDeny(
            title = "ACP Terminal Wait",
            message = "Agent wants to wait for terminal completion:\n$terminalId",
        )
        if (!allowWait) {
            error("Operation denied by user: terminal/wait_for_exit")
        }

        val terminal = terminals[terminalId] ?: error("Unknown terminal: $terminalId")
        val code = terminal.process.waitFor()
        return WaitForTerminalExitResponse(exitCode = code.toUInt(), _meta = _meta)
    }

    override suspend fun terminalKill(
        terminalId: String,
        _meta: JsonElement?,
    ): KillTerminalCommandResponse {
        emitToolBlock(title = "terminal/kill", details = "terminalId: $terminalId")
        val allowKill = askAllowDeny(
            title = "ACP Terminal Kill",
            message = "Agent wants to kill terminal process:\n$terminalId",
        )
        if (!allowKill) {
            error("Operation denied by user: terminal/kill")
        }

        val terminal = terminals[terminalId] ?: error("Unknown terminal: $terminalId")
        terminal.process.destroyForcibly()
        return KillTerminalCommandResponse(_meta = _meta)
    }

    override suspend fun terminalRelease(
        terminalId: String,
        _meta: JsonElement?,
    ): ReleaseTerminalResponse {
        emitToolBlock(title = "terminal/release", details = "terminalId: $terminalId")
        val allowRelease = askAllowDeny(
            title = "ACP Terminal Release",
            message = "Agent wants to release terminal handle:\n$terminalId",
        )
        if (!allowRelease) {
            error("Operation denied by user: terminal/release")
        }

        val terminal = terminals.remove(terminalId)
        terminal?.process?.destroy()
        return ReleaseTerminalResponse(_meta = _meta)
    }

    private fun resolvePath(raw: String): File {
        val candidate = File(raw)
        if (candidate.isAbsolute) return candidate
        return project.basePath?.let { File(it, raw) } ?: candidate
    }

    private fun askPermissionOption(
        title: String,
        message: String,
        permissions: List<PermissionOption>,
    ): PermissionOption? {
        emitDebug(
            title = "DEBUG OPEN DIALOG",
            details = "type: permission-options\ntitle: $title",
        )
        var selected: PermissionOption? = null
        runOnEdtAndWait {
            val optionLabels = permissions.map { permission ->
                when (permission.kind) {
                    PermissionOptionKind.ALLOW_ONCE -> "Allow Once: ${permission.name}"
                    PermissionOptionKind.ALLOW_ALWAYS -> "Always Allow: ${permission.name}"
                    PermissionOptionKind.REJECT_ONCE -> "Deny Once: ${permission.name}"
                    PermissionOptionKind.REJECT_ALWAYS -> "Always Deny: ${permission.name}"
                }
            }.toTypedArray()

            val chosenIndex = Messages.showDialog(
                project,
                message,
                title,
                optionLabels,
                0,
                Messages.getQuestionIcon(),
            )
            if (chosenIndex in permissions.indices) {
                selected = permissions[chosenIndex]
            }
        }
        log.info(
            if (selected != null) "ACP permission decision: ${selected?.kind}:${selected?.name}"
            else "ACP permission decision: cancelled",
        )
        return selected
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

    private fun askAllowDeny(title: String, message: String): Boolean {
        emitDebug(
            title = "DEBUG OPEN DIALOG",
            details = "type: allow-deny\ntitle: $title",
        )
        var allowed = false
        runOnEdtAndWait {
            val result = Messages.showYesNoDialog(
                project,
                message,
                title,
                "Allow",
                "Deny",
                Messages.getWarningIcon(),
            )
            allowed = result == Messages.YES
        }
        return allowed
    }

    private fun runOnEdtAndWait(block: () -> Unit) {
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) {
            block()
        } else {
            application.invokeAndWait { block() }
        }
    }

    private fun emitToolBlock(title: String, details: String) {
        val encodedTitle = Base64.getEncoder().encodeToString(title.toByteArray(StandardCharsets.UTF_8))
        val encodedDetails = Base64.getEncoder().encodeToString(details.toByteArray(StandardCharsets.UTF_8))
        onToolUiMarker("[[ACP_TOOL_BLOCK|$encodedTitle|$encodedDetails]]")
    }

    private fun emitDebug(title: String, details: String) {
        if (!debugToolEvents) return
        val encodedTitle = Base64.getEncoder().encodeToString(title.toByteArray(StandardCharsets.UTF_8))
        val encodedDetails = Base64.getEncoder().encodeToString(details.toByteArray(StandardCharsets.UTF_8))
        onToolUiMarker("[[ACP_DEBUG_BLOCK|$encodedTitle|$encodedDetails]]")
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
                // Keep recent tail when over limit.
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
}
