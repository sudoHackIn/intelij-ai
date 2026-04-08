package com.example.ideaai.acp.executor

import com.example.ideaai.acp.model.AcpRunnerProfile

class NoopAcpExecutor : AcpExecutor {
    override fun executePrompt(profile: AcpRunnerProfile, prompt: String, onDelta: (String) -> Unit): Result<Unit> {
        if (profile.command.isBlank()) {
            onDelta("ACP profile command is empty. Configure it in Settings > Tools > ACP Runners.")
            return Result.failure(IllegalStateException("ACP command is not configured"))
        }

        onDelta(
            "ACP transport is not wired yet. Command='${profile.command}', args='${profile.args}'. " +
                "Next step: plug in JSON-RPC stdio transport."
        )
        return Result.success(Unit)
    }
}
