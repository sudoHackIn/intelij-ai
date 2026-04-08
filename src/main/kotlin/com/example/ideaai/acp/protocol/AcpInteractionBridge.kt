package com.example.ideaai.acp.protocol

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

internal class AcpInteractionBridge {
    private val pending: ConcurrentHashMap<String, CompletableDeferred<String>> = ConcurrentHashMap()

    fun register(requestId: String): CompletableDeferred<String> {
        val deferred = CompletableDeferred<String>()
        pending[requestId] = deferred
        return deferred
    }

    fun resolve(requestId: String, selectedOptionId: String): Boolean {
        val deferred = pending.remove(requestId) ?: return false
        return deferred.complete(selectedOptionId)
    }

    fun clear() {
        val values = pending.values.toList()
        pending.clear()
        values.forEach { it.cancel() }
    }
}
