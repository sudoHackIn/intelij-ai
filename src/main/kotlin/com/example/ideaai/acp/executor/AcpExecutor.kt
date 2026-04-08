package com.example.ideaai.acp.executor

import com.example.ideaai.acp.model.AcpRunnerProfile
import com.example.ideaai.acp.model.AcpStreamEvent

interface AcpExecutor {
    fun executePrompt(profile: AcpRunnerProfile, prompt: String, onEvent: (AcpStreamEvent) -> Unit): Result<Unit>

    fun respondUserInput(requestId: String, selectedOptionId: String): Result<Unit> = Result.success(Unit)

    fun close() {}
}
