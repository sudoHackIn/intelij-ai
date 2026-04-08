package com.example.ideaai.acp.model

sealed interface AcpStreamEvent {
    data class TextDelta(val text: String) : AcpStreamEvent
    data class ToolBlockEvent(val payload: ToolBlockPayload) : AcpStreamEvent
    data class DebugBlockEvent(val payload: DebugBlockPayload) : AcpStreamEvent
    data class WriteDiffEvent(val payload: WriteDiffPayload) : AcpStreamEvent
    data class InteractionRequestEvent(val payload: InteractionRequestPayload) : AcpStreamEvent
}
