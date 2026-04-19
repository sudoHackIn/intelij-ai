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
import kotlinx.coroutines.TimeoutCancellationException
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong

@Service(Service.Level.PROJECT)
class AcpChatSessionService(
    private val project: Project,
) : Disposable {
    private val log = Logger.getInstance(AcpChatSessionService::class.java)
    private val executor: AcpExecutor = CliAcpExecutor(project)
    private val protocolOrchestrator = AcpProtocolOrchestrator()
    private val lock = Any()
    private val messages: MutableList<ChatMessage> = mutableListOf()
    @Volatile private var activeRequest: Future<*>? = null
    @Volatile private var requestRunning: Boolean = false
    @Volatile private var cancelRequested: Boolean = false
    private val runCounter = AtomicLong(0L)
    @Volatile private var activeRunId: Long = 0L

    fun getMessages(): List<ChatMessage> = synchronized(lock) { messages.toList() }
    fun isRequestRunning(): Boolean = requestRunning
    fun getPipelineTrace(): List<String> = synchronized(lock) { protocolOrchestrator.getTrace() }

    fun clear() {
        synchronized(lock) {
            messages.clear()
            protocolOrchestrator.reset()
            if (isDebugToolEventsEnabled()) {
                messages += ChatMessage(ChatRole.SYSTEM, "Chat cleared.")
            }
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
                if (isDebugToolEventsEnabled()) {
                    messages += ChatMessage(ChatRole.SYSTEM, "Request is already running. Stop it first.")
                }
                val snapshot = messages.toList()
                onUpdate(snapshot)
                onComplete(snapshot)
                return
            }
            messages += ChatMessage(ChatRole.USER, cleaned)
            requestRunning = true
            cancelRequested = false
            activeRunId = runCounter.incrementAndGet()
        }
        val runId = activeRunId
        onUpdate(getMessages())

        val submitted = AppExecutorUtil.getAppExecutorService().submit {
            val profile = AcpSettingsState.getInstance().getActiveProfile()
            val result = executor.executePrompt(profile, cleaned) { event ->
                synchronized(lock) {
                    if (runId != activeRunId || !requestRunning) {
                        log.debug("Ignoring late ACP event for stale runId=$runId activeRunId=$activeRunId")
                        return@executePrompt
                    }
                    appendEvent(event)
                }
                onUpdate(getMessages())
            }

            synchronized(lock) {
                if (runId != activeRunId) {
                    log.debug("Ignoring completion for stale runId=$runId activeRunId=$activeRunId")
                    return@synchronized
                }
                if (cancelRequested) {
                    if (isDebugToolEventsEnabled()) {
                        messages += ChatMessage(ChatRole.SYSTEM, "Request cancelled.")
                    }
                } else if (result.isFailure) {
                    val errorText = if (isTimeoutFailure(result.exceptionOrNull())) {
                        "Execution timed out. ACP connection was reset, you can retry the request."
                    } else {
                        "Execution failed: ${result.exceptionOrNull()?.message ?: "unknown error"}"
                    }
                    messages += ChatMessage(
                        ChatRole.SYSTEM,
                        errorText,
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
                activeRunId = runCounter.incrementAndGet()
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
                if (isDebugToolEventsEnabled()) {
                    messages += ChatMessage(ChatRole.SYSTEM, "Interaction is not pending: $requestId")
                }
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
            activeRunId = runCounter.incrementAndGet()
            activeRequest = null
            protocolOrchestrator.reset()
            messages.clear()
            if (isDebugToolEventsEnabled()) {
                messages += ChatMessage(ChatRole.SYSTEM, "ACP session closed.")
            }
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

    private fun isTimeoutFailure(error: Throwable?): Boolean {
        if (error == null) return false
        if (error is TimeoutCancellationException) return true
        var current: Throwable? = error
        while (current != null) {
            if (current is TimeoutCancellationException) return true
            val msg = current.message?.lowercase().orEmpty()
            if ("timed out" in msg || "timeout" in msg) return true
            current = current.cause
        }
        return false
    }

    private fun isDebugToolEventsEnabled(): Boolean = AcpSettingsState.getInstance().getActiveProfile().debugToolEvents
}
