package com.example.ideaai.acp.protocol

import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.model.ToolCallContent
import com.example.ideaai.acp.model.AcpStreamEvent
import com.example.ideaai.acp.model.DebugBlockPayload
import com.example.ideaai.acp.model.ToolBlockPayload
import com.example.ideaai.acp.model.ToolKind
import com.example.ideaai.acp.model.ToolCallPhase
import com.example.ideaai.acp.model.WriteDiffPayload
import com.example.ideaai.acp.tooling.AcpToolActionService
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal class AcpEventConverter(
    private val toolActionService: AcpToolActionService,
) {
    private data class ToolRuntimeState(
        val startedAtMs: Long,
        var updateCount: Int = 0,
    )

    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }
    private val writeToolCallIds = ConcurrentHashMap.newKeySet<String>()
    private val toolRuntimeByCallId: ConcurrentHashMap<String, ToolRuntimeState> = ConcurrentHashMap()

    fun onPromptStart(debugToolEvents: Boolean, profileName: String, promptLength: Int, emit: (AcpStreamEvent) -> Unit) {
        if (!debugToolEvents) return
        emit(AcpStreamEvent.DebugBlockEvent(DebugBlockPayload("DEBUG PROMPT START", "profile: $profileName\npromptLength: $promptLength")))
    }

    fun onEnvelopeEvent(debugToolEvents: Boolean, eventKind: String, emit: (AcpStreamEvent) -> Unit) {
        if (!debugToolEvents) return
        emit(AcpStreamEvent.DebugBlockEvent(DebugBlockPayload("DEBUG EVENT: $eventKind", "timestampMs: ${System.currentTimeMillis()}")))
    }

    fun onSessionUpdate(
        update: SessionUpdate,
        debugToolEvents: Boolean,
        emit: (AcpStreamEvent) -> Unit,
    ) {
        when (update) {
            is SessionUpdate.AgentMessageChunk -> {
                val text = (update.content as? ContentBlock.Text)?.text ?: return
                if (text.isNotBlank()) emit(AcpStreamEvent.TextDelta(text))
            }
            is SessionUpdate.ToolCall -> {
                val toolCallId = update.toolCallId.toString()
                if (isFileWriteCall(update)) {
                    writeToolCallIds += toolCallId
                }
                val now = System.currentTimeMillis()
                val state = toolRuntimeByCallId.computeIfAbsent(toolCallId) { ToolRuntimeState(startedAtMs = now) }
                emit(
                    AcpStreamEvent.ToolBlockEvent(
                        ToolBlockPayload(
                            toolCallId = toolCallId,
                            title = update.title.ifBlank { update.kind?.toString() ?: "Tool call" },
                            details = buildString {
                                append("status: ${update.status ?: "started"}\n")
                                append("kind: ${update.kind ?: "unknown"}\n")
                                if (update.locations.isNotEmpty()) append("locations: ${update.locations.size}\n")
                            },
                            phase = toPhase(update.status?.toString()),
                            kind = toKind(update.kind?.toString(), update.title, update.rawInput?.toString(), update.rawOutput?.toString()),
                            rawStatus = update.status?.toString(),
                            startedAtMs = state.startedAtMs,
                            updatedAtMs = now,
                            updateCount = state.updateCount,
                        ),
                    ),
                )
                if (debugToolEvents) {
                    emit(
                        AcpStreamEvent.DebugBlockEvent(
                            DebugBlockPayload(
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
                        ),
                    )
                }
                if (isTerminalStatus(update.status?.toString())) {
                    toolRuntimeByCallId.remove(toolCallId)
                }
            }
            is SessionUpdate.ToolCallUpdate -> {
                val toolCallId = update.toolCallId.toString()
                val now = System.currentTimeMillis()
                val state = toolRuntimeByCallId.computeIfAbsent(toolCallId) { ToolRuntimeState(startedAtMs = now) }
                state.updateCount += 1
                val phase = toPhase(update.status?.toString())
                if (isFileWriteUpdate(update)) {
                    emitWriteUpdate(
                        update = update,
                        phase = phase,
                        debugToolEvents = debugToolEvents,
                        startedAtMs = state.startedAtMs,
                        updatedAtMs = now,
                        updateCount = state.updateCount,
                        emit = emit,
                    )
                    return
                }
                emit(
                    AcpStreamEvent.ToolBlockEvent(
                        ToolBlockPayload(
                            toolCallId = toolCallId,
                            title = update.title ?: update.kind?.toString() ?: "Tool update",
                            details = buildString {
                                append("status: ${update.status ?: "unknown"}\n")
                                append("kind: ${update.kind ?: "unknown"}\n")
                                if (!update.locations.isNullOrEmpty()) append("locations: ${update.locations?.size ?: 0}\n")
                                if (!update.content.isNullOrEmpty()) append("content items: ${update.content?.size ?: 0}\n")
                            },
                            phase = phase,
                            kind = toKind(update.kind?.toString(), update.title, update.rawInput?.toString(), update.rawOutput?.toString()),
                            rawStatus = update.status?.toString(),
                            startedAtMs = state.startedAtMs,
                            updatedAtMs = now,
                            updateCount = state.updateCount,
                        ),
                    ),
                )
                if (debugToolEvents) {
                    val debugTitle = when {
                        isFileWriteUpdate(update) -> "DEBUG TOOL_UPDATE(WRITE): ${update.title ?: update.toolCallId.toString()}"
                        else -> "DEBUG TOOL_UPDATE: ${update.title ?: update.toolCallId.toString()}"
                    }
                    emit(
                        AcpStreamEvent.DebugBlockEvent(
                            DebugBlockPayload(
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
                        ),
                    )
                }
                if (isTerminalStatus(update.status?.toString())) {
                    toolRuntimeByCallId.remove(toolCallId)
                }
            }
            else -> Unit
        }
    }

    private fun emitWriteUpdate(
        update: SessionUpdate.ToolCallUpdate,
        phase: ToolCallPhase,
        debugToolEvents: Boolean,
        startedAtMs: Long,
        updatedAtMs: Long,
        updateCount: Int,
        emit: (AcpStreamEvent) -> Unit,
    ) {
        if (debugToolEvents) {
            emit(
                AcpStreamEvent.DebugBlockEvent(
                    DebugBlockPayload(
                        title = "DEBUG TOOL_UPDATE(WRITE): ${update.title ?: update.toolCallId.toString()}",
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
                ),
            )
        }

        val path = update.locations?.firstOrNull()?.path
        val rawWriteInfo = extractRawWriteInfo(update.rawOutput)
        val diffs = update.content?.filterIsInstance<ToolCallContent.Diff>().orEmpty()

        diffs.forEach { diff ->
            val (addedLines, _) = lineStats(diff.oldText.orEmpty(), diff.newText)
            val actionId = toolActionService.registerWriteDiff(
                path = diff.path,
                before = diff.oldText ?: "",
                after = diff.newText,
            )
            emit(
                AcpStreamEvent.WriteDiffEvent(
                    WriteDiffPayload(
                        actionId = actionId,
                        path = diff.path,
                        toolCallId = update.toolCallId.toString(),
                        addedLines = addedLines,
                    ),
                ),
            )
        }
        if (diffs.isEmpty() && !rawWriteInfo?.fileDiff.isNullOrBlank()) {
            val rawPath = (path ?: rawWriteInfo?.fileName ?: "file").replace("]", "")
            val rawActionId = toolActionService.registerUnifiedWriteDiff(
                path = rawPath,
                unifiedDiff = rawWriteInfo.fileDiff,
            )
            emit(
                AcpStreamEvent.WriteDiffEvent(
                    WriteDiffPayload(
                        actionId = rawActionId,
                        path = rawPath,
                        toolCallId = update.toolCallId.toString(),
                        addedLines = extractAddedLinesFromUnifiedDiff(rawWriteInfo.fileDiff).size,
                    ),
                ),
            )
        }

        val title = buildWriteTitle(path, diffs, rawWriteInfo?.fileName)
        emit(
            AcpStreamEvent.ToolBlockEvent(
                ToolBlockPayload(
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
                            val addedLines = extractAddedLinesFromUnifiedDiff(rawWriteInfo.fileDiff)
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
                    phase = phase,
                    kind = ToolKind.EDIT,
                    rawStatus = update.status?.toString(),
                    startedAtMs = startedAtMs,
                    updatedAtMs = updatedAtMs,
                    updateCount = updateCount,
                ),
            ),
        )

        val status = update.status?.toString()?.lowercase()
        if (status == "completed" || status == "failed" || status == "cancelled" || status == "canceled") {
            writeToolCallIds.remove(update.toolCallId.toString())
            toolRuntimeByCallId.remove(update.toolCallId.toString())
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
        if (update.content?.any { it is ToolCallContent.Diff } == true) return true
        if (extractRawWriteInfo(update.rawOutput) != null) return true
        val title = update.title?.toString()?.lowercase() ?: ""
        if ("write_text_file" in title) return true
        val rawInput = update.rawInput?.toString()?.lowercase() ?: ""
        return "\"fs/write_text_file\"" in rawInput || "write_text_file" in rawInput
    }

    private fun buildWriteTitle(
        fallbackPath: String?,
        diffs: List<ToolCallContent.Diff>,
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

    private fun lineStats(oldText: String, newText: String): Pair<Int, Int> {
        val oldLines = oldText.lines().toSet()
        val newLines = newText.lines().toSet()
        val added = (newLines - oldLines).size
        val removed = (oldLines - newLines).size
        return added to removed
    }

    private fun formatJson(element: JsonElement): String {
        return runCatching { prettyJson.encodeToString(JsonElement.serializer(), element) }.getOrElse { element.toString() }
    }

    private fun toPhase(status: String?): ToolCallPhase {
        return when (status?.lowercase()) {
            "started" -> ToolCallPhase.STARTED
            "running", "in_progress" -> ToolCallPhase.RUNNING
            "completed" -> ToolCallPhase.COMPLETED
            "failed", "error" -> ToolCallPhase.FAILED
            "cancelled", "canceled" -> ToolCallPhase.CANCELLED
            else -> ToolCallPhase.UNKNOWN
        }
    }

    private fun isTerminalStatus(status: String?): Boolean {
        return when (status?.lowercase()) {
            "completed", "failed", "cancelled", "canceled", "error" -> true
            else -> false
        }
    }

    private fun toKind(kind: String?, title: String?, rawInput: String?, rawOutput: String?): ToolKind {
        val kindLc = kind?.lowercase().orEmpty()
        val titleLc = title?.lowercase().orEmpty()
        val inputLc = rawInput?.lowercase().orEmpty()
        val outputLc = rawOutput?.lowercase().orEmpty()
        val haystack = "$kindLc $titleLc $inputLc $outputLc"
        return when {
            "read" in haystack || "fs/read_text_file" in haystack -> ToolKind.READ
            "write" in haystack || "edit" in haystack || "fs/write_text_file" in haystack || "diff" in haystack -> ToolKind.EDIT
            "delete" in haystack || "remove" in haystack -> ToolKind.DELETE
            "move" in haystack || "rename" in haystack -> ToolKind.MOVE
            "search" in haystack || "grep" in haystack || "find" in haystack -> ToolKind.SEARCH
            "terminal" in haystack || "command" in haystack || "execute" in haystack || "bash" in haystack -> ToolKind.EXECUTE
            "think" in haystack || "reason" in haystack -> ToolKind.THINK
            "fetch" in haystack || "http" in haystack || "url" in haystack || "download" in haystack -> ToolKind.FETCH
            else -> ToolKind.OTHER
        }
    }
}
