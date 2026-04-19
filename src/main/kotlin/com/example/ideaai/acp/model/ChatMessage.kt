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
    val kind: ToolKind = ToolKind.OTHER,
    val rawStatus: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val updateCount: Int = 0,
)

data class DebugBlockPayload(
    val title: String,
    val details: String,
)

data class WriteDiffPayload(
    val actionId: String,
    val path: String,
    val toolCallId: String? = null,
    val addedLines: Int? = null,
    val interactionRequestId: String? = null,
    val preview: Boolean = false,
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

enum class ToolKind {
    READ,
    EDIT,
    DELETE,
    MOVE,
    SEARCH,
    EXECUTE,
    THINK,
    FETCH,
    OTHER,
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
