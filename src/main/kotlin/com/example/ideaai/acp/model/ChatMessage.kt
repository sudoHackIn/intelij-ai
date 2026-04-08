package com.example.ideaai.acp.model

enum class ChatRole {
    USER,
    ASSISTANT,
    TOOL,
    DEBUG,
    SYSTEM,
}

data class ChatMessage(
    val role: ChatRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
)
