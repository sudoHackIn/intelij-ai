package com.example.ideaai.acp.session

import com.example.ideaai.acp.executor.AcpExecutor
import com.example.ideaai.acp.executor.CliAcpExecutor
import com.example.ideaai.acp.model.ChatMessage
import com.example.ideaai.acp.model.ChatRole
import com.example.ideaai.acp.settings.AcpSettingsState
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.Future

@Service(Service.Level.PROJECT)
class AcpChatSessionService(
    private val project: Project,
) : Disposable {
    private val executor: AcpExecutor = CliAcpExecutor(project)
    private val lock = Any()
    private val markerRegex = Regex("\\[\\[(ACP_TOOL_BLOCK\\|[^\\]]+|ACP_WRITE_DIFF\\|[^\\]]+|ACP_DEBUG_BLOCK\\|[^\\]]+)]]")
    private val messages: MutableList<ChatMessage> = mutableListOf(
        ChatMessage(ChatRole.SYSTEM, "ACP-only chat initialized.")
    )
    private val pendingWriteDiffMarkersByToolCallId: MutableMap<String, MutableList<String>> = mutableMapOf()
    @Volatile private var activeRequest: Future<*>? = null
    @Volatile private var requestRunning: Boolean = false
    @Volatile private var cancelRequested: Boolean = false

    fun getMessages(): List<ChatMessage> = synchronized(lock) { messages.toList() }
    fun isRequestRunning(): Boolean = requestRunning

    fun clear() {
        synchronized(lock) {
            messages.clear()
            pendingWriteDiffMarkersByToolCallId.clear()
            messages += ChatMessage(ChatRole.SYSTEM, "Chat cleared.")
        }
    }

    fun submitPrompt(prompt: String): List<ChatMessage> {
        val cleaned = prompt.trim()
        if (cleaned.isBlank()) return getMessages()

        synchronized(lock) {
            messages += ChatMessage(ChatRole.USER, cleaned)
        }

        val profile = AcpSettingsState.getInstance().getActiveProfile()
        val chunks = mutableListOf<String>()

        val result = executor.executePrompt(profile, cleaned) { delta ->
            chunks += delta
        }

        synchronized(lock) {
            if (chunks.isNotEmpty()) {
                messages += ChatMessage(ChatRole.ASSISTANT, chunks.joinToString(separator = ""))
            }

            if (result.isFailure) {
                messages += ChatMessage(
                    ChatRole.SYSTEM,
                    "Execution failed: ${result.exceptionOrNull()?.message ?: "unknown error"}",
                )
            }
        }

        return getMessages()
    }

    fun submitPromptAsync(prompt: String, onDone: (List<ChatMessage>) -> Unit) {
        submitPromptAsync(prompt, onUpdate = onDone, onComplete = onDone)
    }

    fun submitPromptAsync(
        prompt: String,
        onUpdate: (List<ChatMessage>) -> Unit,
        onComplete: (List<ChatMessage>) -> Unit,
    ) {
        val cleaned = prompt.trim()
        if (cleaned.isBlank()) {
            val snapshot = getMessages()
            onUpdate(snapshot)
            onComplete(snapshot)
            return
        }

        synchronized(lock) {
            if (requestRunning) {
                messages += ChatMessage(ChatRole.SYSTEM, "Request is already running. Stop it first.")
                val snapshot = messages.toList()
                onUpdate(snapshot)
                onComplete(snapshot)
                return
            }
            messages += ChatMessage(ChatRole.USER, cleaned)
            requestRunning = true
            cancelRequested = false
        }
        onUpdate(getMessages())

        val submitted = AppExecutorUtil.getAppExecutorService().submit {
            val profile = AcpSettingsState.getInstance().getActiveProfile()
            val result = executor.executePrompt(profile, cleaned) { delta ->
                synchronized(lock) {
                    appendDeltaInOrder(delta)
                }
                onUpdate(getMessages())
            }

            synchronized(lock) {
                if (cancelRequested) {
                    messages += ChatMessage(ChatRole.SYSTEM, "Request cancelled.")
                } else if (result.isFailure) {
                    messages += ChatMessage(
                        ChatRole.SYSTEM,
                        "Execution failed: ${result.exceptionOrNull()?.message ?: "unknown error"}",
                    )
                }
                requestRunning = false
                cancelRequested = false
                activeRequest = null
            }

            val snapshot = getMessages()
            onUpdate(snapshot)
            onComplete(snapshot)
        }
        activeRequest = submitted
    }

    fun invalidateConnection() {
        executor.close()
    }

    fun cancelActiveRequest() {
        val shouldCancel = synchronized(lock) {
            if (!requestRunning) {
                false
            } else {
                cancelRequested = true
                true
            }
        }
        if (!shouldCancel) return
        runCatching { activeRequest?.cancel(true) }
        executor.close()
    }

    fun closeSessionFully() {
        cancelActiveRequest()
        executor.close()
        synchronized(lock) {
            requestRunning = false
            cancelRequested = false
            activeRequest = null
            pendingWriteDiffMarkersByToolCallId.clear()
            messages.clear()
            messages += ChatMessage(ChatRole.SYSTEM, "ACP session closed.")
        }
    }

    private fun appendDeltaInOrder(delta: String) {
        if (delta.isEmpty()) return

        var cursor = 0
        markerRegex.findAll(delta).forEach { match ->
            val textBefore = delta.substring(cursor, match.range.first)
            appendAssistantChunk(textBefore)
            appendMarker(match.value)
            cursor = match.range.last + 1
        }

        val tail = delta.substring(cursor)
        appendAssistantChunk(tail)
    }

    private fun appendMarker(marker: String) {
        if (marker.startsWith("[[ACP_DEBUG_BLOCK|")) {
            messages += ChatMessage(ChatRole.DEBUG, marker)
            return
        }
        if (marker.startsWith("[[ACP_WRITE_DIFF|")) {
            val parsed = parseWriteDiffMarker(marker)
            val markerToolCallId = parsed?.toolCallId
            if (!markerToolCallId.isNullOrBlank()) {
                val index = messages.indexOfLast { msg ->
                    msg.role == ChatRole.TOOL && parseToolCallIdFromMarker(msg.text) == markerToolCallId
                }
                if (index >= 0) {
                    val current = messages[index]
                    messages[index] = current.copy(
                        text = mergeMarkerText(current.text, marker),
                        timestampMs = System.currentTimeMillis(),
                    )
                } else {
                    val bucket = pendingWriteDiffMarkersByToolCallId.getOrPut(markerToolCallId) { mutableListOf() }
                    bucket += marker
                }
                return
            }
            val last = messages.lastOrNull()
            if (last?.role == ChatRole.TOOL) {
                messages[messages.lastIndex] = last.copy(
                    text = mergeMarkerText(last.text, marker),
                    timestampMs = System.currentTimeMillis(),
                )
            } else {
                messages += ChatMessage(ChatRole.TOOL, marker)
            }
            return
        }
        appendToolMarker(marker)
    }

    private fun appendToolMarker(marker: String) {
        if (!marker.startsWith("[[ACP_TOOL_BLOCK|")) {
            messages += ChatMessage(ChatRole.TOOL, marker)
            return
        }

        val toolCallId = parseToolCallIdFromMarker(marker)
        if (toolCallId == null) {
            messages += ChatMessage(ChatRole.TOOL, marker)
            return
        }

        val existingIndex = messages.indexOfLast { msg ->
            msg.role == ChatRole.TOOL && parseToolCallIdFromMarker(msg.text) == toolCallId
        }
        if (existingIndex >= 0) {
            val updated = messages[existingIndex].copy(
                text = marker,
                timestampMs = System.currentTimeMillis(),
            )
            messages[existingIndex] = updated
            attachPendingWriteDiff(toolCallId = toolCallId, messageIndex = existingIndex)
        } else {
            messages += ChatMessage(ChatRole.TOOL, marker)
            attachPendingWriteDiff(toolCallId = toolCallId, messageIndex = messages.lastIndex)
        }
    }

    private fun parseToolCallIdFromMarker(marker: String): String? {
        val match = Regex("\\[\\[ACP_TOOL_BLOCK\\|([^|]+)\\|([^|]+)\\|([^\\]]+)]]").matchEntire(marker) ?: return null
        val encodedToolCallId = match.groupValues[1]
        return runCatching {
            String(Base64.getDecoder().decode(encodedToolCallId), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun appendAssistantChunk(chunk: String) {
        if (chunk.isBlank()) return

        val last = messages.lastOrNull()
        if (last?.role == ChatRole.ASSISTANT) {
            messages[messages.lastIndex] = last.copy(text = last.text + chunk)
        } else {
            messages += ChatMessage(ChatRole.ASSISTANT, chunk)
        }
    }

    private fun parseWriteDiffMarker(marker: String): ParsedWriteDiffMarker? {
        val withToolCall = Regex("\\[\\[ACP_WRITE_DIFF\\|([^|]+)\\|([^|]+)\\|([^\\]]+)]]").matchEntire(marker)
        if (withToolCall != null) {
            return ParsedWriteDiffMarker(
                toolCallId = withToolCall.groupValues[1],
                actionId = withToolCall.groupValues[2],
                path = withToolCall.groupValues[3],
            )
        }
        val legacy = Regex("\\[\\[ACP_WRITE_DIFF\\|([^|]+)\\|([^\\]]+)]]").matchEntire(marker)
        if (legacy != null) {
            return ParsedWriteDiffMarker(
                toolCallId = null,
                actionId = legacy.groupValues[1],
                path = legacy.groupValues[2],
            )
        }
        return null
    }

    private fun attachPendingWriteDiff(toolCallId: String, messageIndex: Int) {
        val pending = pendingWriteDiffMarkersByToolCallId.remove(toolCallId) ?: return
        val current = messages.getOrNull(messageIndex) ?: return
        var updatedText = current.text
        pending.forEach { marker ->
            updatedText = mergeMarkerText(updatedText, marker)
        }
        messages[messageIndex] = current.copy(text = updatedText, timestampMs = System.currentTimeMillis())
    }

    private fun mergeMarkerText(base: String, marker: String): String {
        if (base.contains(marker)) return base
        return if (base.isBlank()) marker else base + "\n" + marker
    }

    private data class ParsedWriteDiffMarker(
        val toolCallId: String?,
        val actionId: String,
        val path: String,
    )

    override fun dispose() {
        cancelActiveRequest()
        executor.close()
    }
}
