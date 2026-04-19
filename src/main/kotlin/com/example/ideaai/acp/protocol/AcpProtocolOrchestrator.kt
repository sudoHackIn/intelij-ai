package com.example.ideaai.acp.protocol

import com.example.ideaai.acp.model.AcpStreamEvent
import com.example.ideaai.acp.model.ChatMessage
import com.example.ideaai.acp.model.ChatRole
import com.example.ideaai.acp.model.InteractionRequestPayload
import com.example.ideaai.acp.model.ToolBlockPayload
import com.example.ideaai.acp.model.ToolCallPhase
import com.example.ideaai.acp.model.WriteDiffPayload
import java.io.File

internal class AcpProtocolOrchestrator {
    private data class ToolState(
        val messageIndex: Int,
        val phase: ToolCallPhase,
    )

    private enum class InteractionPhase {
        PENDING,
        RESOLVED,
    }

    private data class InteractionState(
        val messageIndex: Int,
        val phase: InteractionPhase,
        val selectedOptionId: String? = null,
    )

    private val toolStateById: MutableMap<String, ToolState> = mutableMapOf()
    private val interactionStateByRequestId: MutableMap<String, InteractionState> = mutableMapOf()
    private val pendingWriteDiffByToolCallId: MutableMap<String, MutableList<WriteDiffPayload>> = mutableMapOf()
    private val pipelineTrace: ArrayDeque<String> = ArrayDeque()

    fun reset() {
        toolStateById.clear()
        interactionStateByRequestId.clear()
        pendingWriteDiffByToolCallId.clear()
        pipelineTrace.clear()
    }

    fun getTrace(): List<String> = pipelineTrace.toList()

    fun hasPendingInteraction(requestId: String): Boolean {
        return interactionStateByRequestId[requestId]?.phase == InteractionPhase.PENDING
    }

    fun resolveInteraction(
        messages: MutableList<ChatMessage>,
        requestId: String,
        selectedOptionId: String,
    ): Boolean {
        val interactionState = interactionStateByRequestId[requestId] ?: return false
        if (interactionState.phase != InteractionPhase.PENDING) return false
        val current = messages.getOrNull(interactionState.messageIndex) ?: return false
        val request = current.interactionRequest ?: return false

        messages[interactionState.messageIndex] = current.copy(
            interactionRequest = request.copy(selectedOptionId = selectedOptionId),
            timestampMs = System.currentTimeMillis(),
        )
        interactionStateByRequestId[requestId] = interactionState.copy(
            phase = InteractionPhase.RESOLVED,
            selectedOptionId = selectedOptionId,
        )
        trace("STATE interaction[$requestId] -> RESOLVED:$selectedOptionId")
        trace("UI interaction message updated for request[$requestId]")
        return true
    }

    fun applyEvent(messages: MutableList<ChatMessage>, event: AcpStreamEvent) {
        trace("RAW ${summarizeEvent(event)}")
        when (event) {
            is AcpStreamEvent.TextDelta -> appendAssistantChunk(messages, event.text)
            is AcpStreamEvent.DebugBlockEvent -> {
                messages += ChatMessage(
                    role = ChatRole.DEBUG,
                    text = event.payload.details,
                    debugBlock = event.payload,
                )
                trace("UI debug block appended: ${event.payload.title}")
            }
            is AcpStreamEvent.ToolBlockEvent -> applyToolBlock(messages, event.payload)
            is AcpStreamEvent.WriteDiffEvent -> applyWriteDiff(messages, event.payload)
            is AcpStreamEvent.InteractionRequestEvent -> applyInteractionRequest(messages, event.payload)
        }
        trace("UI timeline size=${messages.size}")
    }

    private fun applyToolBlock(messages: MutableList<ChatMessage>, payload: ToolBlockPayload) {
        val toolCallId = payload.toolCallId
        if (toolCallId.isNullOrBlank()) {
            messages += ChatMessage(role = ChatRole.TOOL, text = payload.details, toolBlock = payload)
            trace("UI tool block appended without toolCallId: ${payload.title}")
            return
        }

        val existingState = toolStateById[toolCallId]
        if (existingState != null) {
            val current = messages.getOrNull(existingState.messageIndex)
            if (current != null && current.role == ChatRole.TOOL && current.toolBlock != null) {
                val currentPhase = existingState.phase
                val nextPhase = if (payload.phase == ToolCallPhase.UNKNOWN) currentPhase else payload.phase
                if (!canTransition(currentPhase, nextPhase)) {
                    trace("STATE drop tool[$toolCallId] ${currentPhase.name} -> ${nextPhase.name}")
                    return
                }
                val mergedStartedAt = current.toolBlock.startedAtMs.coerceAtLeast(1L)
                val mergedUpdatedAt = maxOf(payload.updatedAtMs, current.toolBlock.updatedAtMs)
                val mergedUpdateCount = maxOf(payload.updateCount, current.toolBlock.updateCount + 1)
                messages[existingState.messageIndex] = current.copy(
                    text = payload.details,
                    toolBlock = payload.copy(
                        phase = nextPhase,
                        startedAtMs = mergedStartedAt,
                        updatedAtMs = mergedUpdatedAt,
                        updateCount = mergedUpdateCount,
                    ),
                    timestampMs = System.currentTimeMillis(),
                )
                toolStateById[toolCallId] = existingState.copy(phase = nextPhase)
                attachPendingWriteDiff(messages, toolCallId, existingState.messageIndex)
                trace("STATE tool[$toolCallId] ${currentPhase.name} -> ${nextPhase.name} (update #$mergedUpdateCount)")
                trace("UI tool block updated: ${payload.title}")
                return
            }
        }

        val effectivePhase = if (payload.phase == ToolCallPhase.UNKNOWN) ToolCallPhase.STARTED else payload.phase
        messages += ChatMessage(
            role = ChatRole.TOOL,
            text = payload.details,
            toolBlock = payload.copy(phase = effectivePhase),
        )
        val phase = if (payload.phase == ToolCallPhase.UNKNOWN) ToolCallPhase.STARTED else payload.phase
        val newIndex = messages.lastIndex
        toolStateById[toolCallId] = ToolState(messageIndex = newIndex, phase = phase)
        attachPendingWriteDiff(messages, toolCallId, newIndex)
        trace("STATE tool[$toolCallId] CREATED -> ${phase.name}")
        trace("UI tool block appended: ${payload.title}")
    }

    private fun applyWriteDiff(messages: MutableList<ChatMessage>, diff: WriteDiffPayload) {
        val interactionRequestId = diff.interactionRequestId
        if (!interactionRequestId.isNullOrBlank()) {
            val interactionState = interactionStateByRequestId[interactionRequestId]
            val interactionIndex = interactionState?.messageIndex
            if (interactionIndex != null) {
                val current = messages.getOrNull(interactionIndex)
                if (current != null && current.writeDiffs.none { it.actionId == diff.actionId }) {
                    val merged = if (!diff.preview) {
                        val withoutPreviewForPath = current.writeDiffs.filterNot { it.preview && it.path == diff.path }
                        withoutPreviewForPath + diff
                    } else {
                        current.writeDiffs + diff
                    }
                    messages[interactionIndex] = current.copy(
                        writeDiffs = merged,
                        timestampMs = System.currentTimeMillis(),
                    )
                    trace("UI writeDiff attached to interaction[$interactionRequestId]: ${diff.path}")
                    return
                }
            }
        }

        if (attachWriteDiffToExistingInteraction(messages, diff)) {
            return
        }

        val toolCallId = diff.toolCallId
        if (!toolCallId.isNullOrBlank()) {
            val state = toolStateById[toolCallId]
            if (state != null && isTerminal(state.phase)) {
                trace("STATE drop writeDiff for terminal tool[$toolCallId] phase=${state.phase}")
                return
            }
            val index = state?.messageIndex
            if (index != null) {
                val current = messages.getOrNull(index)
                if (current != null && current.writeDiffs.none { it.actionId == diff.actionId }) {
                    messages[index] = current.copy(
                        writeDiffs = current.writeDiffs + diff,
                        timestampMs = System.currentTimeMillis(),
                    )
                    trace("UI writeDiff attached to tool[$toolCallId]: ${diff.path}")
                }
            } else {
                val bucket = pendingWriteDiffByToolCallId.getOrPut(toolCallId) { mutableListOf() }
                if (bucket.none { it.actionId == diff.actionId }) {
                    bucket += diff
                    trace("STATE writeDiff queued for tool[$toolCallId]: ${diff.path}")
                }
            }
            return
        }

        val lastToolIndex = messages.indexOfLast { it.role == ChatRole.TOOL }
        if (lastToolIndex >= 0) {
            val current = messages[lastToolIndex]
            if (current.writeDiffs.none { it.actionId == diff.actionId }) {
                messages[lastToolIndex] = current.copy(
                    writeDiffs = current.writeDiffs + diff,
                    timestampMs = System.currentTimeMillis(),
                )
                trace("UI writeDiff attached to last tool block: ${diff.path}")
            }
        } else {
            messages += ChatMessage(role = ChatRole.TOOL, text = "", writeDiffs = listOf(diff))
            trace("UI writeDiff appended as standalone block: ${diff.path}")
        }
    }

    private fun attachWriteDiffToExistingInteraction(messages: MutableList<ChatMessage>, diff: WriteDiffPayload): Boolean {
        val normalizedDiffPath = normalizePath(diff.path)
        val diffFileName = File(diff.path).name.ifBlank { diff.path }
        val targetIndex = messages.indexOfLast { msg ->
            val req = msg.interactionRequest ?: return@indexOfLast false
            val hasPreviewMatch = msg.writeDiffs.any { existing ->
                samePath(existing.path, diff.path)
            }
            if (hasPreviewMatch) return@indexOfLast true
            val msgPath = extractPathLikeToken(req.message)
            if (!msgPath.isNullOrBlank() && samePath(msgPath, diff.path)) return@indexOfLast true
            req.message.contains(diffFileName)
        }
        if (targetIndex < 0) return false
        val current = messages[targetIndex]
        if (current.writeDiffs.any { it.actionId == diff.actionId }) return true
        val merged = if (!diff.preview) {
            val withoutPreviewForPath = current.writeDiffs.filterNot { it.preview && samePath(it.path, diff.path) }
            withoutPreviewForPath + diff
        } else {
            current.writeDiffs + diff
        }
        messages[targetIndex] = current.copy(
            writeDiffs = merged,
            timestampMs = System.currentTimeMillis(),
        )
        trace("UI writeDiff attached to matching interaction by path[$normalizedDiffPath]: ${diff.path}")
        return true
    }

    private fun applyInteractionRequest(messages: MutableList<ChatMessage>, payload: InteractionRequestPayload) {
        val existing = interactionStateByRequestId[payload.requestId]
        if (existing != null) {
            val current = messages.getOrNull(existing.messageIndex)
            if (current != null) {
                messages[existing.messageIndex] = current.copy(
                    role = ChatRole.TOOL,
                    text = payload.message,
                    interactionRequest = payload,
                    timestampMs = System.currentTimeMillis(),
                )
                interactionStateByRequestId[payload.requestId] = existing.copy(phase = InteractionPhase.PENDING)
                trace("STATE interaction[${payload.requestId}] refreshed -> PENDING")
                trace("UI interaction block updated: ${payload.title}")
                return
            }
        }

        messages += ChatMessage(
            role = ChatRole.TOOL,
            text = payload.message,
            interactionRequest = payload,
        )
        interactionStateByRequestId[payload.requestId] = InteractionState(
            messageIndex = messages.lastIndex,
            phase = InteractionPhase.PENDING,
        )
        trace("STATE interaction[${payload.requestId}] CREATED -> PENDING")
        trace("UI interaction block appended: ${payload.title}")
    }

    private fun appendAssistantChunk(messages: MutableList<ChatMessage>, chunk: String) {
        if (chunk.isBlank()) return
        val last = messages.lastOrNull()
        if (last?.role == ChatRole.ASSISTANT) {
            messages[messages.lastIndex] = last.copy(text = last.text + chunk)
            trace("UI assistant chunk merged len=${chunk.length}")
        } else {
            messages += ChatMessage(ChatRole.ASSISTANT, chunk)
            trace("UI assistant block appended len=${chunk.length}")
        }
    }

    private fun attachPendingWriteDiff(messages: MutableList<ChatMessage>, toolCallId: String, messageIndex: Int) {
        val pending = pendingWriteDiffByToolCallId.remove(toolCallId) ?: return
        val current = messages.getOrNull(messageIndex) ?: return
        val combined = (current.writeDiffs + pending).distinctBy { it.actionId }
        messages[messageIndex] = current.copy(writeDiffs = combined, timestampMs = System.currentTimeMillis())
        trace("STATE attached ${pending.size} queued writeDiff item(s) to tool[$toolCallId]")
    }

    private fun canTransition(from: ToolCallPhase, to: ToolCallPhase): Boolean {
        val rank = mapOf(
            ToolCallPhase.UNKNOWN to 0,
            ToolCallPhase.STARTED to 1,
            ToolCallPhase.RUNNING to 2,
            ToolCallPhase.COMPLETED to 3,
            ToolCallPhase.FAILED to 3,
            ToolCallPhase.CANCELLED to 3,
        )
        if (from == ToolCallPhase.COMPLETED || from == ToolCallPhase.FAILED || from == ToolCallPhase.CANCELLED) {
            return false
        }
        return (rank[to] ?: 0) >= (rank[from] ?: 0)
    }

    private fun isTerminal(phase: ToolCallPhase): Boolean {
        return phase == ToolCallPhase.COMPLETED || phase == ToolCallPhase.FAILED || phase == ToolCallPhase.CANCELLED
    }

    private fun trace(line: String) {
        pipelineTrace.addLast("[${System.currentTimeMillis()}] $line")
        while (pipelineTrace.size > 300) pipelineTrace.removeFirst()
    }

    private fun summarizeEvent(event: AcpStreamEvent): String {
        return when (event) {
            is AcpStreamEvent.TextDelta -> "text(len=${event.text.length})"
            is AcpStreamEvent.ToolBlockEvent -> "tool(id=${event.payload.toolCallId ?: "-"}, phase=${event.payload.phase})"
            is AcpStreamEvent.DebugBlockEvent -> "debug(title=${event.payload.title})"
            is AcpStreamEvent.WriteDiffEvent -> "writeDiff(id=${event.payload.actionId}, tool=${event.payload.toolCallId ?: "-"})"
            is AcpStreamEvent.InteractionRequestEvent ->
                "interaction(requestId=${event.payload.requestId}, options=${event.payload.options.size})"
        }
    }

    private fun extractPathLikeToken(text: String): String? {
        val pathRegex = Regex("""([A-Za-z0-9._/\-\\]+(?:\.[A-Za-z0-9._-]+))""")
        return pathRegex.findAll(text).map { it.value }.firstOrNull()
    }

    private fun samePath(left: String, right: String): Boolean {
        val l = normalizePath(left)
        val r = normalizePath(right)
        if (l == r) return true
        val ln = File(l).name
        val rn = File(r).name
        return ln.isNotBlank() && ln == rn
    }

    private fun normalizePath(path: String): String {
        return path.trim().replace('\\', '/')
    }
}
