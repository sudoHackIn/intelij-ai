package com.example.ideaai.acp.protocol

import com.example.ideaai.acp.model.AcpStreamEvent
import com.example.ideaai.acp.model.ChatMessage
import com.example.ideaai.acp.model.ChatRole
import com.example.ideaai.acp.model.InteractionRequestPayload
import com.example.ideaai.acp.model.ToolBlockPayload
import com.example.ideaai.acp.model.ToolCallPhase
import com.example.ideaai.acp.model.WriteDiffPayload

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
        trace("interaction[$requestId] -> resolved:$selectedOptionId")
        return true
    }

    fun applyEvent(messages: MutableList<ChatMessage>, event: AcpStreamEvent) {
        trace("in  ${summarizeEvent(event)}")
        when (event) {
            is AcpStreamEvent.TextDelta -> appendAssistantChunk(messages, event.text)
            is AcpStreamEvent.DebugBlockEvent -> {
                messages += ChatMessage(
                    role = ChatRole.DEBUG,
                    text = event.payload.details,
                    debugBlock = event.payload,
                )
            }
            is AcpStreamEvent.ToolBlockEvent -> applyToolBlock(messages, event.payload)
            is AcpStreamEvent.WriteDiffEvent -> applyWriteDiff(messages, event.payload)
            is AcpStreamEvent.InteractionRequestEvent -> applyInteractionRequest(messages, event.payload)
        }
        trace("out messages=${messages.size}")
    }

    private fun applyToolBlock(messages: MutableList<ChatMessage>, payload: ToolBlockPayload) {
        val toolCallId = payload.toolCallId
        if (toolCallId.isNullOrBlank()) {
            messages += ChatMessage(role = ChatRole.TOOL, text = payload.details, toolBlock = payload)
            return
        }

        val existingState = toolStateById[toolCallId]
        if (existingState != null) {
            val current = messages.getOrNull(existingState.messageIndex)
            if (current != null && current.role == ChatRole.TOOL && current.toolBlock != null) {
                val currentPhase = existingState.phase
                val nextPhase = if (payload.phase == ToolCallPhase.UNKNOWN) currentPhase else payload.phase
                if (!canTransition(currentPhase, nextPhase)) {
                    trace("drop tool[$toolCallId] ${currentPhase.name} -> ${nextPhase.name}")
                    return
                }
                messages[existingState.messageIndex] = current.copy(
                    text = payload.details,
                    toolBlock = payload.copy(phase = nextPhase),
                    timestampMs = System.currentTimeMillis(),
                )
                toolStateById[toolCallId] = existingState.copy(phase = nextPhase)
                attachPendingWriteDiff(messages, toolCallId, existingState.messageIndex)
                return
            }
        }

        messages += ChatMessage(role = ChatRole.TOOL, text = payload.details, toolBlock = payload)
        val phase = if (payload.phase == ToolCallPhase.UNKNOWN) ToolCallPhase.STARTED else payload.phase
        val newIndex = messages.lastIndex
        toolStateById[toolCallId] = ToolState(messageIndex = newIndex, phase = phase)
        attachPendingWriteDiff(messages, toolCallId, newIndex)
    }

    private fun applyWriteDiff(messages: MutableList<ChatMessage>, diff: WriteDiffPayload) {
        val toolCallId = diff.toolCallId
        if (!toolCallId.isNullOrBlank()) {
            val index = toolStateById[toolCallId]?.messageIndex
            if (index != null) {
                val current = messages.getOrNull(index)
                if (current != null && current.writeDiffs.none { it.actionId == diff.actionId }) {
                    messages[index] = current.copy(
                        writeDiffs = current.writeDiffs + diff,
                        timestampMs = System.currentTimeMillis(),
                    )
                }
            } else {
                val bucket = pendingWriteDiffByToolCallId.getOrPut(toolCallId) { mutableListOf() }
                if (bucket.none { it.actionId == diff.actionId }) {
                    bucket += diff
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
            }
        } else {
            messages += ChatMessage(role = ChatRole.TOOL, text = "", writeDiffs = listOf(diff))
        }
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
    }

    private fun appendAssistantChunk(messages: MutableList<ChatMessage>, chunk: String) {
        if (chunk.isBlank()) return
        val last = messages.lastOrNull()
        if (last?.role == ChatRole.ASSISTANT) {
            messages[messages.lastIndex] = last.copy(text = last.text + chunk)
        } else {
            messages += ChatMessage(ChatRole.ASSISTANT, chunk)
        }
    }

    private fun attachPendingWriteDiff(messages: MutableList<ChatMessage>, toolCallId: String, messageIndex: Int) {
        val pending = pendingWriteDiffByToolCallId.remove(toolCallId) ?: return
        val current = messages.getOrNull(messageIndex) ?: return
        val combined = (current.writeDiffs + pending).distinctBy { it.actionId }
        messages[messageIndex] = current.copy(writeDiffs = combined, timestampMs = System.currentTimeMillis())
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
}

