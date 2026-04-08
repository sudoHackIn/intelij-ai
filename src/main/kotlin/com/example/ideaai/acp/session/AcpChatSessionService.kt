package com.example.ideaai.acp.session

import com.example.ideaai.acp.executor.AcpExecutor
import com.example.ideaai.acp.executor.CliAcpExecutor
import com.example.ideaai.acp.model.AcpStreamEvent
import com.example.ideaai.acp.model.ChatMessage
import com.example.ideaai.acp.model.ChatRole
import com.example.ideaai.acp.protocol.AcpProtocolOrchestrator
import com.example.ideaai.acp.settings.AcpSettingsState
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.Future

@Service(Service.Level.PROJECT)
class AcpChatSessionService(
    private val project: Project,
) : Disposable {
    private val log = Logger.getInstance(AcpChatSessionService::class.java)
    private val executor: AcpExecutor = CliAcpExecutor(project)
    private val protocolOrchestrator = AcpProtocolOrchestrator()
    private val lock = Any()
    private val messages: MutableList<ChatMessage> = mutableListOf(
        ChatMessage(ChatRole.SYSTEM, "ACP-only chat initialized."),
    )
    @Volatile private var activeRequest: Future<*>? = null
    @Volatile private var requestRunning: Boolean = false
    @Volatile private var cancelRequested: Boolean = false

    fun getMessages(): List<ChatMessage> = synchronized(lock) { messages.toList() }
    fun isRequestRunning(): Boolean = requestRunning
    fun getPipelineTrace(): List<String> = synchronized(lock) { protocolOrchestrator.getTrace() }

    fun clear() {
        synchronized(lock) {
            messages.clear()
            protocolOrchestrator.reset()
            messages += ChatMessage(ChatRole.SYSTEM, "Chat cleared.")
        }
    }

    fun submitPromptAsync(prompt: String, onDone: (List<ChatMessage>) -> Unit) {
        submitPromptAsync(prompt, onUpdate = onDone, onComplete = onDone)
    }

    fun submitPromptAsync(
        prompt: String,
        onUpdate: (List<ChatMessage>) -> Unit,
        onComplete: (List<ChatMessage>) -> Unit,
    ) {
        val cleaned = prompt.trim()
        if (cleaned.isBlank()) {
            val snapshot = getMessages()
            onUpdate(snapshot)
            onComplete(snapshot)
            return
        }

        synchronized(lock) {
            if (requestRunning) {
                messages += ChatMessage(ChatRole.SYSTEM, "Request is already running. Stop it first.")
                val snapshot = messages.toList()
                onUpdate(snapshot)
                onComplete(snapshot)
                return
            }
            messages += ChatMessage(ChatRole.USER, cleaned)
            requestRunning = true
            cancelRequested = false
        }
        onUpdate(getMessages())

        val submitted = AppExecutorUtil.getAppExecutorService().submit {
            val profile = AcpSettingsState.getInstance().getActiveProfile()
            val result = executor.executePrompt(profile, cleaned) { event ->
                synchronized(lock) {
                    appendEvent(event)
                }
                onUpdate(getMessages())
            }

            synchronized(lock) {
                if (cancelRequested) {
                    messages += ChatMessage(ChatRole.SYSTEM, "Request cancelled.")
                } else if (result.isFailure) {
                    messages += ChatMessage(
                        ChatRole.SYSTEM,
                        "Execution failed: ${result.exceptionOrNull()?.message ?: "unknown error"}",
                    )
                }
                requestRunning = false
                cancelRequested = false
                activeRequest = null
            }

            val snapshot = getMessages()
            onUpdate(snapshot)
            onComplete(snapshot)
        }
        activeRequest = submitted
    }

    fun invalidateConnection() {
        executor.close()
    }

    fun cancelActiveRequest() {
        val shouldCancel = synchronized(lock) {
            if (!requestRunning) {
                false
            } else {
                cancelRequested = true
                true
            }
        }
        if (!shouldCancel) return
        runCatching { activeRequest?.cancel(true) }
        executor.close()
    }

    fun respondUserInput(requestId: String, selectedOptionId: String) {
        val hasPending = synchronized(lock) {
            protocolOrchestrator.hasPendingInteraction(requestId)
        }
        if (!hasPending) {
            synchronized(lock) {
                messages += ChatMessage(ChatRole.SYSTEM, "Interaction is not pending: $requestId")
            }
            return
        }

        val result = executor.respondUserInput(requestId, selectedOptionId)
        synchronized(lock) {
            if (result.isSuccess) {
                protocolOrchestrator.resolveInteraction(messages, requestId, selectedOptionId)
            } else {
                messages += ChatMessage(
                    ChatRole.SYSTEM,
                    "Interaction response failed: ${result.exceptionOrNull()?.message ?: "unknown error"}",
                )
            }
        }
        log.info("ACP pipeline userInput: requestId=$requestId selected=$selectedOptionId success=${result.isSuccess}")
    }

    fun closeSessionFully() {
        cancelActiveRequest()
        executor.close()
        synchronized(lock) {
            requestRunning = false
            cancelRequested = false
            activeRequest = null
            protocolOrchestrator.reset()
            messages.clear()
            messages += ChatMessage(ChatRole.SYSTEM, "ACP session closed.")
        }
    }

    private fun appendEvent(event: AcpStreamEvent) {
        protocolOrchestrator.applyEvent(messages, event)
        log.debug("ACP pipeline out: messages=${messages.size}")
    }

    override fun dispose() {
        cancelActiveRequest()
        executor.close()
    }
}
