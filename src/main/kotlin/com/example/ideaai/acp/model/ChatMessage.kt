package com.example.ideaai.acp.model

enum class ChatRole {
    USER,
    ASSISTANT,
    TOOL,
    DEBUG,
    SYSTEM,
}

data class ToolBlockPayload(
    val title: String,
    val details: String,
    val toolCallId: String? = null,
    val phase: ToolCallPhase = ToolCallPhase.UNKNOWN,
)

data class DebugBlockPayload(
    val title: String,
    val details: String,
)

data class WriteDiffPayload(
    val actionId: String,
    val path: String,
    val toolCallId: String? = null,
)

data class InteractionOptionPayload(
    val id: String,
    val label: String,
)

data class InteractionRequestPayload(
    val requestId: String,
    val title: String,
    val message: String,
    val options: List<InteractionOptionPayload>,
    val selectedOptionId: String? = null,
)

enum class ToolCallPhase {
    STARTED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
    UNKNOWN,
}

data class ChatMessage(
    val role: ChatRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val toolBlock: ToolBlockPayload? = null,
    val debugBlock: DebugBlockPayload? = null,
    val writeDiffs: List<WriteDiffPayload> = emptyList(),
    val interactionRequest: InteractionRequestPayload? = null,
)
