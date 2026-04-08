package com.example.ideaai.acp.ui

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages consent requests that appear inline in the chat UI.
 *
 * Flow:
 * 1. Executor calls [requestConsent] — a [ConsentRequest] is created and a [CompletableFuture] is returned.
 * 2. UI polls [pendingRequests] and renders inline consent cards.
 * 3. User clicks Allow/Deny — UI calls [resolveConsent] which completes the future.
 * 4. Executor's suspended coroutine resumes with the result.
 */
@Service(Service.Level.PROJECT)
class ConsentManager(
    @Suppress("unused") private val project: Project,
) {
    data class ConsentOption(
        val id: String,
        val label: String,
        val isAllow: Boolean,
    )

    data class ConsentRequest(
        val id: String,
        val title: String,
        val description: String,
        val options: List<ConsentOption>,
        val future: CompletableFuture<String?>,  // resolves with optionId or null (cancelled)
    )

    private val pending = ConcurrentHashMap<String, ConsentRequest>()

    /**
     * Creates a consent request that will appear in the chat UI.
     * Blocks the calling coroutine until user responds.
     */
    fun requestConsent(
        title: String,
        description: String,
        options: List<ConsentOption>,
    ): CompletableFuture<String?> {
        val id = UUID.randomUUID().toString()
        val future = CompletableFuture<String?>()
        val request = ConsentRequest(
            id = id,
            title = title,
            description = description,
            options = options,
            future = future,
        )
        pending[id] = request
        return future
    }

    fun resolveConsent(requestId: String, optionId: String?) {
        val request = pending.remove(requestId) ?: return
        request.future.complete(optionId)
    }

    fun pendingRequests(): List<ConsentRequest> = pending.values.toList()

    fun cancelAll() {
        pending.values.forEach { it.future.complete(null) }
        pending.clear()
    }
}
