package com.example.ideaai.acp.executor

import com.example.ideaai.acp.model.AcpRunnerProfile

interface AcpExecutor {
    fun executePrompt(profile: AcpRunnerProfile, prompt: String, onDelta: (String) -> Unit): Result<Unit>

    fun close() {}
}
