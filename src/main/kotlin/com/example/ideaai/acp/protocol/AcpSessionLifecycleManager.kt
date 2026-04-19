package com.example.ideaai.acp.protocol

import com.agentclientprotocol.client.Client
import com.agentclientprotocol.client.ClientInfo
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.common.Event
import com.agentclientprotocol.common.SessionCreationParameters
import com.agentclientprotocol.model.ClientCapabilities
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.FileSystemCapability
import com.agentclientprotocol.model.Implementation
import com.agentclientprotocol.protocol.Protocol
import com.agentclientprotocol.transport.StdioTransport
import com.example.ideaai.acp.model.AcpRunnerProfile
import com.example.ideaai.acp.model.AcpStreamEvent
import com.example.ideaai.acp.tooling.AcpToolActionService
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.File

internal class AcpSessionLifecycleManager(
    private val project: Project,
    private val toolActionService: AcpToolActionService,
    private val log: Logger,
) {
    private val eventConverter = AcpEventConverter(toolActionService)
    private val interactionBridge = AcpInteractionBridge()

    @Volatile private var process: Process? = null
    @Volatile private var scope: CoroutineScope? = null
    @Volatile private var protocol: Protocol? = null
    @Volatile private var client: Client? = null
    @Volatile private var session: ClientSession? = null
    @Volatile private var initialized: Boolean = false
    @Volatile private var currentDeltaConsumer: ((AcpStreamEvent) -> Unit)? = null
    @Volatile private var connectionKey: String? = null
    @Volatile private var debugToolEvents: Boolean = false

    @Synchronized
    fun executePrompt(
        profile: AcpRunnerProfile,
        prompt: String,
        onEvent: (AcpStreamEvent) -> Unit,
    ): Result<Unit> {
        log.info("ACP executePrompt started: profile='${profile.name}', promptLength=${prompt.length}")
        val attempts = 2
        var lastError: Throwable? = null

        repeat(attempts) { idx ->
            val attemptNo = idx + 1
            val result = runCatching {
                executePromptAttempt(profile, prompt, onEvent)
            }
            if (result.isSuccess) {
                log.info("ACP executePrompt completed successfully: profile='${profile.name}', attempt=$attemptNo")
                return Result.success(Unit)
            }

            val error = result.exceptionOrNull()
            if (error != null) {
                lastError = error
                val recoverable = isRecoverableConnectionFailure(error)
                val timeout = isTimeoutFailure(error)
                log.warn(
                    "ACP executePrompt failed: attempt=$attemptNo/$attempts recoverable=$recoverable timeout=$timeout, error=${error.message}",
                    error,
                )
                resetConnection()
                if (timeout) {
                    return Result.failure(
                        IllegalStateException(
                            "ACP request timed out after ${profile.timeoutSeconds}s. Connection was reset.",
                            error,
                        ),
                    )
                }
                if (!recoverable || attemptNo >= attempts) {
                    return Result.failure(error)
                }
                log.info("ACP retrying prompt after recoverable transport failure")
            }
        }

        return Result.failure(lastError ?: IllegalStateException("ACP prompt failed with unknown error"))
    }

    fun close() {
        resetConnection()
    }

    fun respondUserInput(requestId: String, selectedOptionId: String): Result<Unit> {
        val resolved = interactionBridge.resolve(requestId, selectedOptionId)
        return if (resolved) Result.success(Unit) else Result.failure(IllegalStateException("Interaction request not found: $requestId"))
    }

    private fun ensureConnected(profile: AcpRunnerProfile) {
        val expectedKey = buildConnectionKey(profile)
        if (
            process?.isAlive == true &&
            protocol != null &&
            client != null &&
            scope != null &&
            connectionKey == expectedKey
        ) {
            return
        }

        resetConnection()

        val args = splitCommandLine(profile.args)
        val command = mutableListOf(profile.command).apply { addAll(args) }
        val workingDir = project.basePath?.let(::File)

        val started = ProcessBuilder(command)
            .directory(workingDir)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        log.info("ACP process started: pid=${started.pid()}, command='${command.joinToString(" ")}'")

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val transport = StdioTransport(
            parentScope = newScope,
            ioDispatcher = Dispatchers.IO,
            input = started.inputStream.asSource().buffered(),
            output = started.outputStream.asSink().buffered(),
        )
        val newProtocol = Protocol(newScope, transport)
        newProtocol.start()

        process = started
        scope = newScope
        protocol = newProtocol
        client = Client(newProtocol)
        connectionKey = expectedKey
    }

    private fun executePromptAttempt(
        profile: AcpRunnerProfile,
        prompt: String,
        onEvent: (AcpStreamEvent) -> Unit,
    ) {
        debugToolEvents = profile.debugToolEvents
        ensureConnected(profile)
        ensureInitialized()
        ensureSession(profile)

        val activeSession = session ?: error("ACP session is not initialized")
        try {
            runBlocking {
                withTimeout(profile.timeoutSeconds * 1000L) {
                    currentDeltaConsumer = onEvent
                    eventConverter.onPromptStart(
                        debugToolEvents = profile.debugToolEvents,
                        profileName = profile.name,
                        promptLength = prompt.length,
                        emit = onEvent,
                    )
                    activeSession.prompt(listOf(ContentBlock.Text(prompt.trim()))).collect { event ->
                        eventConverter.onEnvelopeEvent(
                            debugToolEvents = profile.debugToolEvents,
                            eventKind = when (event) {
                                is Event.SessionUpdateEvent -> "SessionUpdateEvent"
                                is Event.PromptResponseEvent -> "PromptResponseEvent"
                            },
                            emit = onEvent,
                        )
                        when (event) {
                            is Event.SessionUpdateEvent -> eventConverter.onSessionUpdate(
                                update = event.update,
                                debugToolEvents = profile.debugToolEvents,
                                emit = onEvent,
                            )
                            is Event.PromptResponseEvent -> Unit
                        }
                    }
                }
            }
        } finally {
            currentDeltaConsumer = null
        }
    }

    private fun ensureInitialized() {
        if (initialized) return

        runBlocking {
            val activeClient = client ?: error("ACP client is not initialized")
            activeClient.initialize(
                ClientInfo(
                    capabilities = ClientCapabilities(
                        fs = FileSystemCapability(readTextFile = true),
                        terminal = true,
                    ),
                    implementation = Implementation(
                        name = "idea-ai-helper",
                        version = "0.1.2",
                    ),
                ),
            )
        }

        initialized = true
    }

    private fun ensureSession(profile: AcpRunnerProfile) {
        if (session != null) return

        val cwd = project.basePath ?: System.getProperty("user.dir")
        runBlocking {
            val activeClient = client ?: error("ACP client is not initialized")
            session = activeClient.newSession(
                SessionCreationParameters(cwd = cwd, mcpServers = emptyList()),
            ) { _, _ ->
                IdeAcpClientSessionOperations(
                    project = project,
                    toolActionService = toolActionService,
                    debugToolEvents = debugToolEvents,
                    interactionBridge = interactionBridge,
                ) { uiEvent ->
                    currentDeltaConsumer?.invoke(uiEvent)
                }
            }
            log.info("ACP session created: cwd='$cwd', profile='${profile.name}'")
        }
    }

    private fun resetConnection() {
        log.info("ACP resetConnection invoked")
        runCatching { protocol?.close() }
        runCatching { scope?.cancel("ACP reset") }
        runCatching {
            process?.toHandle()?.descendants()?.forEach { child ->
                runCatching { child.destroyForcibly() }
            }
        }
        runCatching { process?.destroyForcibly() }
        interactionBridge.clear()

        process = null
        scope = null
        protocol = null
        client = null
        session = null
        initialized = false
        connectionKey = null
    }

    private fun isTimeoutFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is TimeoutCancellationException) return true
            val msg = current.message?.lowercase().orEmpty()
            if ("timeout" in msg || "timed out" in msg) return true
            current = current.cause
        }
        return false
    }

    private fun isRecoverableConnectionFailure(error: Throwable): Boolean {
        if (isTimeoutFailure(error)) return false
        var current: Throwable? = error
        while (current != null) {
            val msg = current.message?.lowercase().orEmpty()
            if (
                "broken pipe" in msg ||
                "connection reset" in msg ||
                "connection closed" in msg ||
                "stream closed" in msg ||
                "eof" in msg ||
                "closed channel" in msg ||
                "transport" in msg
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun buildConnectionKey(profile: AcpRunnerProfile): String {
        val cwd = project.basePath ?: System.getProperty("user.dir")
        return "${profile.command}\u0000${profile.args}\u0000$cwd"
    }

    private fun splitCommandLine(raw: String): List<String> {
        val result = mutableListOf<String>()
        if (raw.isBlank()) return result

        val current = StringBuilder()
        var quote: Char? = null
        var escaping = false

        for (char in raw) {
            if (escaping) {
                current.append(char)
                escaping = false
                continue
            }

            when {
                char == '\\' -> escaping = true
                quote != null && char == quote -> quote = null
                quote == null && (char == '"' || char == '\'') -> quote = char
                quote == null && char.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        result += current.toString()
                        current.setLength(0)
                    }
                }
                else -> current.append(char)
            }
        }

        if (current.isNotEmpty()) {
            result += current.toString()
        }
        return result
    }
}
