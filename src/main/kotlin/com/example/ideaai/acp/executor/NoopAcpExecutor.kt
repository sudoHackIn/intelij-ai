package com.example.ideaai.acp.executor

import com.example.ideaai.acp.model.AcpRunnerProfile
import com.example.ideaai.acp.model.AcpStreamEvent

class NoopAcpExecutor : AcpExecutor {
    override fun executePrompt(profile: AcpRunnerProfile, prompt: String, onEvent: (AcpStreamEvent) -> Unit): Result<Unit> {
        if (profile.command.isBlank()) {
            onEvent(AcpStreamEvent.TextDelta("ACP profile command is empty. Configure it in Settings > Tools > ACP Runners."))
            return Result.failure(IllegalStateException("ACP command is not configured"))
        }

        onEvent(
            AcpStreamEvent.TextDelta(
                "ACP transport is not wired yet. Command='${profile.command}', args='${profile.args}'. " +
                    "Next step: plug in JSON-RPC stdio transport.",
            ),
        )
        return Result.success(Unit)
    }
}
