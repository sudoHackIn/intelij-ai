package com.example.ideaai.acp.executor

import com.example.ideaai.acp.model.AcpRunnerProfile
import com.example.ideaai.acp.model.AcpStreamEvent
import com.example.ideaai.acp.protocol.AcpSessionLifecycleManager
import com.example.ideaai.acp.tooling.AcpToolActionService
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project

class CliAcpExecutor(
    private val project: Project,
) : AcpExecutor {
    private val log = Logger.getInstance(CliAcpExecutor::class.java)
    private val lifecycleManager by lazy {
        AcpSessionLifecycleManager(
            project = project,
            toolActionService = project.service<AcpToolActionService>(),
            log = log,
        )
    }

    @Synchronized
    override fun executePrompt(profile: AcpRunnerProfile, prompt: String, onEvent: (AcpStreamEvent) -> Unit): Result<Unit> {
        if (!profile.enabled) {
            return Result.failure(IllegalStateException("ACP profile is disabled"))
        }
        if (profile.command.isBlank()) {
            return Result.failure(
                IllegalStateException("ACP profile command is empty. Configure it in Settings > Tools > ACP Runners."),
            )
        }
        return lifecycleManager.executePrompt(profile, prompt, onEvent)
    }

    override fun respondUserInput(requestId: String, selectedOptionId: String): Result<Unit> {
        return lifecycleManager.respondUserInput(requestId, selectedOptionId)
    }

    override fun close() {
        lifecycleManager.close()
    }
}
