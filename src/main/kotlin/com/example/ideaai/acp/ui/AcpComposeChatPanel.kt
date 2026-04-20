package com.example.ideaai.acp.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ideaai.acp.model.ChatMessage
import com.example.ideaai.acp.model.ChatRole
import com.example.ideaai.acp.model.ToolBlockPayload
import com.example.ideaai.acp.model.ToolCallPhase
import com.example.ideaai.acp.model.ToolKind
import com.example.ideaai.acp.model.WriteDiffPayload
import com.example.ideaai.acp.mcp.AcpMcpAvailability
import com.example.ideaai.acp.session.AcpChatSessionService
import com.example.ideaai.acp.settings.AcpSettingsState
import com.example.ideaai.acp.tooling.AcpToolActionService
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.ide.projectView.ProjectView
import java.awt.BorderLayout
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlinx.coroutines.delay
import androidx.compose.ui.awt.ComposePanel

class AcpComposeChatPanel(
    private val project: Project,
) : JPanel(BorderLayout()), Disposable {

    private val log = Logger.getInstance(AcpComposeChatPanel::class.java)
    private val session = project.service<AcpChatSessionService>()
    private val toolActionService = project.service<AcpToolActionService>()

    init {
        try {
            val composeComponent = createComposeComponent()
            if (composeComponent != null) {
                add(composeComponent, BorderLayout.CENTER)
            } else {
                add(createComposeUnavailableLabel(), BorderLayout.CENTER)
            }
        } catch (t: Throwable) {
            log.warn("Failed to initialize Compose UI panel", t)
            add(createComposeUnavailableLabel(), BorderLayout.CENTER)
        }
    }

    override fun dispose() {
        session.closeSessionFully()
    }

    private fun openFileInEditor(path: String) {
        val cleanPath = path.trimEnd('/')
        val file = File(cleanPath).let { candidate ->
            if (candidate.isAbsolute) candidate else {
                val base = project.basePath
                if (base.isNullOrBlank()) candidate else File(base, cleanPath)
            }
        }
        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)
            ?: run {
                val name = cleanPath.substringAfterLast('/')
                FilenameIndex.getVirtualFilesByName(name, GlobalSearchScope.projectScope(project))
                    .firstOrNull()
            }
            ?: return
        if (virtualFile.isDirectory) {
            ProjectView.getInstance(project).select(null, virtualFile, true)
        } else {
            FileEditorManager.getInstance(project).openFile(virtualFile, true)
        }
    }

    private fun createComposeComponent(): JComponent? {
        return runCatching {
            ComposePanel().apply {
                setContent(createComposeContent())
            }
        }.getOrElse { error ->
            log.warn("Compose runtime failed, falling back to non-Compose UI", error)
            null
        }
    }

    private fun createComposeUnavailableLabel(): JLabel {
        return JLabel(
            "<html><body style='padding:10px'>" +
                "<b>Chat UI is unavailable in this IDE runtime.</b><br/>" +
                "Compose runtime module is missing or failed to load.<br/>" +
                "Check IDE logs and plugin compatibility (build 251+)." +
                "</body></html>",
        )
    }

    private fun createComposeContent(): @Composable () -> Unit = {
        AcpComposeScreen(
            session = session,
            mcpAvailable = AcpMcpAvailability.isMcpAvailable(),
            mcpStatusText = AcpMcpAvailability.statusText(),
            openFile = ::openFileInEditor,
            openDiff = { toolActionService.openWriteDiff(it) },
        )
    }
}

@Composable
private fun AcpComposeScreen(
    session: AcpChatSessionService,
    mcpAvailable: Boolean,
    mcpStatusText: String,
    openFile: (String) -> Unit,
    openDiff: (String) -> Unit,
) {
    val colors = remember { resolveChatColors() }
    var messages by remember { mutableStateOf(session.getMessages()) }
    var inputValue by remember { mutableStateOf(TextFieldValue("")) }
    var pending by remember { mutableStateOf(session.isRequestRunning()) }
    var showPipeline by remember { mutableStateOf(true) }
    var inputFocused by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val debugEnabled = AcpSettingsState.getInstance().getActiveProfile().debugToolEvents
    val pipelineTrace = session.getPipelineTrace()
    val visibleMessages = remember(messages, debugEnabled) { collapseNoisyToolMessages(messages, debugEnabled) }

    fun refreshSnapshot(snapshot: List<ChatMessage>) {
        messages = snapshot
        pending = session.isRequestRunning()
    }

    fun submit() {
        val text = inputValue.text.trim()
        if (text.isBlank()) return
        inputValue = TextFieldValue("")
        pending = true
        session.submitPromptAsync(
            prompt = text,
            onUpdate = { snapshot ->
                SwingUtilities.invokeLater {
                    refreshSnapshot(snapshot)
                }
            },
            onComplete = { snapshot ->
                SwingUtilities.invokeLater {
                    refreshSnapshot(snapshot)
                }
            },
        )
    }

    fun stop() {
        session.cancelActiveRequest()
        pending = false
        messages = session.getMessages()
    }

    fun newChat() {
        session.closeSessionFully()
        pending = false
        messages = session.getMessages()
    }

    LaunchedEffect(visibleMessages.size) {
        val target = visibleMessages.lastIndex + if (pending) 1 else 0
        if (target >= 0) {
            listState.animateScrollToItem(target)
        }
    }

    DisposableEffect(Unit) {
        onDispose { }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.panelBg)
            .padding(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText(
                text = "AI Chat",
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.weight(1f))
            AppText(
                text = "+ New Chat",
                color = colors.link,
                fontSize = 12.sp,
                modifier = Modifier.clickable { newChat() },
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (!mcpAvailable) {
            AppText(
                text = mcpStatusText,
                color = colors.warningText,
                fontSize = 12.sp,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (debugEnabled && pipelineTrace.isNotEmpty()) {
            PipelinePanel(
                trace = pipelineTrace.takeLast(160),
                expanded = showPipeline,
                onToggle = { showPipeline = !showPipeline },
                colors = colors,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (visibleMessages.isNotEmpty() || pending) {
            SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(vertical = 2.dp)
                            .padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(visibleMessages) { idx, entry ->
                            val message = entry.second
                            ChatMessageItem(
                                message = message,
                                isLast = idx == visibleMessages.lastIndex,
                                pending = pending,
                                colors = colors,
                                debugEnabled = debugEnabled,
                                openFile = openFile,
                                openDiff = openDiff,
                                onRespondInteraction = { requestId, optionId ->
                                    session.respondUserInput(requestId, optionId)
                                    messages = session.getMessages()
                                },
                            )
                        }
                        if (pending) {
                            item {
                                ThinkingRow(colors)
                            }
                        }
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            BasicTextField(
                value = inputValue,
                onValueChange = { inputValue = it },
                cursorBrush = SolidColor(colors.textPrimary),
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .background(colors.surface, RoundedCornerShape(10.dp))
                    .border(1.dp, if (inputFocused) colors.info else colors.border, RoundedCornerShape(10.dp))
                    .padding(8.dp)
                    .onFocusChanged { inputFocused = it.isFocused }
                    .onPreviewKeyEvent { evt ->
                        if (evt.type == KeyEventType.KeyDown && evt.key == Key.Enter && !evt.isShiftPressed) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                decorationBox = { inner ->
                    if (inputValue.text.isBlank()) {
                        AppText("Type a message...", color = colors.textMuted, fontSize = 13.sp)
                    }
                    inner()
                },
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FlatActionButton("Stop", enabled = pending, danger = true, colors = colors) { stop() }
                Spacer(modifier = Modifier.size(8.dp))
                FlatActionButton("Send", enabled = inputValue.text.isNotBlank() && !pending, colors = colors) { submit() }
            }
        }
    }
}

@Composable
private fun PipelinePanel(trace: List<String>, expanded: Boolean, onToggle: () -> Unit, colors: ChatColors) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(8.dp))
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .padding(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppText("Pipeline Trace", color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            AppText("${trace.size}", color = colors.textMuted, fontSize = 11.sp)
            Spacer(Modifier.size(8.dp))
            AppText(if (expanded) "Hide" else "Show", color = colors.link, fontSize = 11.sp, modifier = Modifier.clickable { onToggle() })
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            val scroll = rememberScrollState()
            val formatted = remember(trace) {
                trace.joinToString("\n") { line ->
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("[") || !trimmed.contains("]")) return@joinToString trimmed
                    val close = trimmed.indexOf(']')
                    val ms = trimmed.substring(1, close).toLongOrNull()
                    if (ms == null) return@joinToString trimmed
                    val ts = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(ms))
                    "[$ts] ${trimmed.substring(close + 1).trim()}"
                }
            }
            SelectionContainer {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .background(colors.inputBg, RoundedCornerShape(8.dp)),
                ) {
                    val density = LocalDensity.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scroll)
                            .padding(8.dp)
                            .padding(end = 8.dp),
                    ) {
                        AppText(
                            text = formatted,
                            color = colors.textSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = with(density) { 14.dp.toSp() },
                        )
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(scroll),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatMessageItem(
    message: ChatMessage,
    isLast: Boolean,
    pending: Boolean,
    colors: ChatColors,
    debugEnabled: Boolean,
    openFile: (String) -> Unit,
    openDiff: (String) -> Unit,
    onRespondInteraction: (String, String) -> Unit,
) {
    val shouldRenderSystemMessage = debugEnabled || shouldShowSystemMessageInNormalMode(message.text)
    val shouldRenderToolMessage = debugEnabled ||
        message.interactionRequest != null ||
        message.writeDiffs.isNotEmpty() ||
        message.toolBlock?.phase == ToolCallPhase.FAILED ||
        message.toolBlock?.phase == ToolCallPhase.CANCELLED
    val readPath = message.toolBlock
        ?.takeIf { it.kind == ToolKind.READ }
        ?.let(::extractReadPath)
        ?.takeIf {
            debugEnabled &&
                message.interactionRequest == null &&
                message.writeDiffs.isEmpty()
        }

    when (message.role) {
        ChatRole.USER -> PlainMessageBlock {
            AppText(text = message.text, color = colors.textPrimary, fontSize = 13.sp)
        }
        ChatRole.ASSISTANT -> PlainMessageBlock {
            MarkdownMessage(text = normalizeAssistantText(message.text), colors = colors, onLinkClick = openFile)
            if (pending && isLast) {
                Spacer(Modifier.height(4.dp))
                AppText(text = "▍", color = colors.info, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }
        ChatRole.SYSTEM -> if (shouldRenderSystemMessage) {
            PlainMessageBlock {
                AppText(text = message.text, color = colors.textMuted, fontSize = 13.sp)
            }
        } else {
            Unit
        }
        ChatRole.DEBUG -> PlainMessageBlock {
            AppText(
                text = message.debugBlock?.details ?: message.text,
                color = colors.textSecondary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        ChatRole.TOOL -> if (!shouldRenderToolMessage) {
            Unit
        } else if (readPath != null) {
            ReadToolInlineChip(path = readPath, colors = colors, openFile = openFile, nested = false)
        } else {
            ToolMessageCard(message, colors, debugEnabled, openFile, openDiff, onRespondInteraction)
        }
    }
}

@Composable
private fun ToolMessageCard(
    message: ChatMessage,
    colors: ChatColors,
    debugEnabled: Boolean,
    openFile: (String) -> Unit,
    openDiff: (String) -> Unit,
    onRespondInteraction: (String, String) -> Unit,
) {
    val mergedWriteInteraction = !debugEnabled &&
        message.interactionRequest != null &&
        message.writeDiffs.isNotEmpty()
    val interactionRequest = message.interactionRequest
    val compactReadInteraction = !debugEnabled &&
        interactionRequest != null &&
        !mergedWriteInteraction &&
        isReadInteraction(interactionRequest)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .background(colors.toolCard, RoundedCornerShape(10.dp))
            .border(1.dp, colors.border, RoundedCornerShape(10.dp))
            .padding(8.dp),
    ) {
        interactionRequest?.let { req ->
            if (compactReadInteraction) {
                SectionHeader(
                    title = "Read file",
                    status = if (req.selectedOptionId == null) "Pending" else "Done",
                    statusTone = if (req.selectedOptionId == null) colors.info else colors.good,
                    colors = colors,
                )
                Spacer(Modifier.height(8.dp))
                val readPath = extractPathFromInteractionMessage(req.message)
                if (!readPath.isNullOrBlank()) {
                    ReadToolInlineChip(path = readPath, colors = colors, openFile = openFile, nested = false)
                } else {
                    AppText(req.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
                if (req.selectedOptionId == null) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        req.options.forEach { option ->
                            ConsentOptionButton(
                                text = option.label,
                                tone = detectConsentTone(option.label, option.id),
                                enabled = true,
                                colors = colors,
                            ) { onRespondInteraction(req.requestId, option.id) }
                        }
                    }
                }
            } else if (mergedWriteInteraction) {
                val primaryDiff = message.writeDiffs.first()
                val fileName = File(primaryDiff.path).name.ifBlank { primaryDiff.path }
                SectionHeader(
                    title = "Write $fileName",
                    status = if (req.selectedOptionId == null) "Permission" else "Approved",
                    statusTone = if (req.selectedOptionId == null) colors.info else colors.good,
                    colors = colors,
                )
                if (req.selectedOptionId == null) {
                    Spacer(Modifier.height(4.dp))
                    AppText(
                        text = "Agent requests permission to apply this file change.",
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        req.options.forEach { option ->
                            ConsentOptionButton(
                                text = option.label,
                                tone = detectConsentTone(option.label, option.id),
                                enabled = true,
                                colors = colors,
                            ) { onRespondInteraction(req.requestId, option.id) }
                        }
                    }
                } else {
                    Spacer(Modifier.height(6.dp))
                    InteractionDecisionLabel(req = req, colors = colors)
                }
            } else {
                SectionHeader(
                    title = req.title,
                    status = if (req.selectedOptionId == null) "Pending" else "Resolved",
                    statusTone = if (req.selectedOptionId == null) colors.info else colors.good,
                    colors = colors,
                )
                Spacer(Modifier.height(4.dp))
                AppText(req.message, color = colors.textSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                if (req.selectedOptionId == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        req.options.forEach { option ->
                            ConsentOptionButton(
                                text = option.label,
                                tone = detectConsentTone(option.label, option.id),
                                enabled = true,
                                colors = colors,
                            ) { onRespondInteraction(req.requestId, option.id) }
                        }
                    }
                } else {
                    InteractionDecisionLabel(req = req, colors = colors)
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        if (debugEnabled) {
            message.toolBlock?.let { tb ->
            var detailsExpanded by remember(tb.toolCallId ?: tb.title) { mutableStateOf(false) }
            val canToggleDetails = debugEnabled && tb.details.isNotBlank()
            ToolHeader(
                tb = tb,
                colors = colors,
                debugEnabled = debugEnabled,
                detailsExpanded = detailsExpanded,
                canToggleDetails = canToggleDetails,
                onToggleDetails = {
                    if (canToggleDetails) {
                        detailsExpanded = !detailsExpanded
                    }
                },
            )
            if (tb.details.isNotBlank() && detailsExpanded) {
                Spacer(Modifier.height(6.dp))
                AppText(
                    text = tb.details.trim(),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.inputBg, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                )
                Spacer(Modifier.height(6.dp))
            }
        }
        }

        message.writeDiffs.forEach { diff ->
            WriteDiffCard(diff = diff, colors = colors, openFile = openFile, openDiff = openDiff, nested = false)
            Spacer(Modifier.height(4.dp))
        }

        if ((debugEnabled || message.toolBlock == null) && interactionRequest == null && message.text.isNotBlank()) {
            AppText(message.text, color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun InteractionDecisionLabel(
    req: com.example.ideaai.acp.model.InteractionRequestPayload,
    colors: ChatColors,
) {
    val selected = req.options.firstOrNull { it.id == req.selectedOptionId }
    val tone = detectConsentTone(selected?.label.orEmpty(), selected?.id.orEmpty())
    val icon = if (tone == ConsentTone.DENY) "✗" else "✓"
    val color = if (tone == ConsentTone.DENY) colors.bad else colors.good
    AppText(
        text = "$icon ${selected?.label ?: "Selected"}",
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .background(
                if (tone == ConsentTone.DENY) colors.bad.copy(alpha = 0.12f) else colors.good.copy(alpha = 0.12f),
                RoundedCornerShape(8.dp),
            )
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun ToolHeader(
    tb: ToolBlockPayload,
    colors: ChatColors,
    debugEnabled: Boolean,
    detailsExpanded: Boolean,
    canToggleDetails: Boolean,
    onToggleDetails: () -> Unit,
) {
    val status = when (tb.phase) {
        ToolCallPhase.STARTED -> "Started"
        ToolCallPhase.RUNNING -> "Running"
        ToolCallPhase.COMPLETED -> "Done"
        ToolCallPhase.FAILED -> "Failed"
        ToolCallPhase.CANCELLED -> "Cancelled"
        ToolCallPhase.UNKNOWN -> tb.rawStatus ?: "Unknown"
    }
    val statusColor = when (tb.phase) {
        ToolCallPhase.COMPLETED -> colors.good
        ToolCallPhase.FAILED, ToolCallPhase.CANCELLED -> colors.bad
        ToolCallPhase.RUNNING, ToolCallPhase.STARTED -> colors.info
        ToolCallPhase.UNKNOWN -> colors.textMuted
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (canToggleDetails) {
            AppText(
                text = if (detailsExpanded) "▼" else "▶",
                color = colors.textMuted,
                fontSize = 10.sp,
                modifier = Modifier.clickable { onToggleDetails() },
            )
            Spacer(Modifier.size(6.dp))
        }
        AppText(tb.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        if (debugEnabled) {
            val kind = when (tb.kind) {
                ToolKind.READ -> "read"
                ToolKind.EDIT -> "edit"
                ToolKind.DELETE -> "delete"
                ToolKind.MOVE -> "move"
                ToolKind.SEARCH -> "search"
                ToolKind.EXECUTE -> "execute"
                ToolKind.THINK -> "think"
                ToolKind.FETCH -> "fetch"
                ToolKind.OTHER -> "other"
            }
            val elapsedSec = ((tb.updatedAtMs - tb.startedAtMs) / 1000L).coerceAtLeast(0L)
            AppText(kind, color = colors.textMuted, fontSize = 10.sp)
            Spacer(Modifier.size(8.dp))
            AppText("u:${tb.updateCount}", color = colors.textMuted, fontSize = 10.sp)
            Spacer(Modifier.size(8.dp))
            AppText("${elapsedSec}s", color = colors.textMuted, fontSize = 10.sp)
            Spacer(Modifier.size(8.dp))
        }
        AppText(status, color = statusColor, fontSize = 11.sp)
    }
}

@Composable
private fun ThinkingRow(colors: ChatColors) {
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(420)
            tick++
        }
    }
    val dots = ".".repeat((tick % 3) + 1)
    val cursor = if (tick % 2 == 0) "▍" else " "
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppText("Thinking$dots $cursor", color = colors.textSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun PlainMessageBlock(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
    ) {
        content()
    }
}

@Composable
private fun ReadToolInlineChip(
    path: String,
    colors: ChatColors,
    openFile: (String) -> Unit,
    nested: Boolean = true,
) {
    val fileName = File(path).name.ifBlank { path }
    val rowModifier = if (nested) {
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceSoft, RoundedCornerShape(8.dp))
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp)
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppText(text = "▦", color = colors.textMuted, fontSize = 12.sp)
        AppText(text = "Reading", color = colors.textMuted, fontSize = 12.sp)
        Box(
            modifier = Modifier
                .background(colors.chipBg, RoundedCornerShape(8.dp))
                .border(1.dp, colors.chipBorder, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            SelectionContainer {
                AppText(text = fileName, color = colors.textPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
        Spacer(Modifier.weight(1f))
        FlatActionButton("Open", enabled = true, colors = colors, compact = true) { openFile(path) }
    }
}

@Composable
private fun WriteDiffCard(
    diff: WriteDiffPayload,
    colors: ChatColors,
    openFile: (String) -> Unit,
    openDiff: (String) -> Unit,
    nested: Boolean = true,
) {
    val fileName = File(diff.path).name.ifBlank { diff.path }
    val rowModifier = if (nested) {
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceSoft, RoundedCornerShape(8.dp))
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp)
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .background(colors.info.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            AppText(text = "⋯", color = colors.info, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        SelectionContainer {
            AppText(
                text = fileName,
                color = colors.link,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        diff.addedLines?.let { added ->
            Box(
                modifier = Modifier
                    .background(colors.good.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                    .border(1.dp, colors.good.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                AppText(text = "+$added lines", color = colors.good, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.weight(1f))
        FlatActionButton("Open", enabled = true, colors = colors, compact = true) { openFile(diff.path) }
        Spacer(Modifier.size(6.dp))
        FlatActionButton("Diff", enabled = true, colors = colors, compact = true) { openDiff(diff.actionId) }
    }
}

@Composable
private fun MarkdownMessage(text: String, colors: ChatColors, onLinkClick: (String) -> Unit) {
    val blocks = remember(text) { AcpMarkdownParser.parse(text) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        blocks.forEach { block ->
            when (block) {
                is AcpMarkdownParser.Block.Paragraph -> {
                    MarkdownText(
                        text = renderInlines(block.inlines, colors),
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        onLinkClick = onLinkClick,
                    )
                }

                is AcpMarkdownParser.Block.Heading -> {
                    val headingSize = when (block.level) {
                        1 -> 18.sp
                        2 -> 16.sp
                        3 -> 15.sp
                        4 -> 14.sp
                        else -> 13.sp
                    }
                    MarkdownText(
                        text = renderInlines(block.inlines, colors),
                        color = colors.textPrimary,
                        fontSize = headingSize,
                        fontWeight = FontWeight.Bold,
                        lineHeight = (headingSize.value + 2f).sp,
                        onLinkClick = onLinkClick,
                    )
                }

                is AcpMarkdownParser.Block.BlockQuote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceSoft, RoundedCornerShape(8.dp))
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .padding(8.dp),
                    ) {
                        AppText("│", color = colors.textMuted, fontSize = 13.sp)
                        Spacer(Modifier.size(6.dp))
                        MarkdownText(
                            text = renderInlines(block.inlines, colors),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            onLinkClick = onLinkClick,
                        )
                    }
                }

                is AcpMarkdownParser.Block.UnorderedList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        block.items.forEach { item ->
                            Row(verticalAlignment = Alignment.Top) {
                                AppText("•", color = colors.textPrimary, fontSize = 13.sp)
                                Spacer(Modifier.size(6.dp))
                                MarkdownText(
                                    text = renderInlines(item, colors),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    onLinkClick = onLinkClick,
                                )
                            }
                        }
                    }
                }

                is AcpMarkdownParser.Block.OrderedList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        block.items.forEachIndexed { idx, item ->
                            Row(verticalAlignment = Alignment.Top) {
                                AppText("${idx + 1}.", color = colors.textPrimary, fontSize = 13.sp)
                                Spacer(Modifier.size(6.dp))
                                MarkdownText(
                                    text = renderInlines(item, colors),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    onLinkClick = onLinkClick,
                                )
                            }
                        }
                    }
                }

                is AcpMarkdownParser.Block.CodeFence -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.inputBg, RoundedCornerShape(8.dp))
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .padding(8.dp),
                    ) {
                        if (!block.language.isNullOrBlank()) {
                            AppText(
                                text = block.language,
                                color = colors.textMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        AppText(
                            text = block.code.trimEnd(),
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 17.sp,
                        )
                    }
                }

                AcpMarkdownParser.Block.HorizontalRule -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.border),
                    )
                }
            }
        }
    }
}

private fun normalizeAssistantText(text: String): String {
    if (text.isBlank()) return text
    return text
        .replace("\r\n", "\n")
        .replace(Regex("\n{3,}"), "\n\n")
}

private val pathRegex = Regex("""\.?[a-zA-Z0-9_\-]+(?:\.[a-zA-Z0-9]{1,10})?(?:/\.?[a-zA-Z0-9_.\-]+)*/?""")
private val codeExtensions = setOf(
    "kt", "java", "py", "js", "ts", "tsx", "jsx", "go", "rs", "rb", "php", "cs", "cpp", "c", "h",
    "md", "txt", "json", "yaml", "yml", "toml", "xml", "html", "css", "sh", "gradle", "properties",
    "sql", "proto", "swift", "dart", "gradle.kts", "lock", "env", "gitignore",
)

private fun isLikelyPath(s: String): Boolean {
    if ('/' in s) return true
    val ext = s.substringAfterLast('.', "").lowercase()
    return ext in codeExtensions
}

private fun appendTextWithPaths(builder: AnnotatedString.Builder, text: String, colors: ChatColors) {
    var last = 0
    pathRegex.findAll(text).forEach { match ->
        val path = match.value
        if (!isLikelyPath(path)) return@forEach
        if (match.range.first > last) builder.append(text.substring(last, match.range.first))
        val start = builder.length
        builder.withStyle(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline)) {
            append(path)
        }
        builder.addStringAnnotation(tag = "URL", annotation = path, start = start, end = builder.length)
        last = match.range.last + 1
    }
    if (last < text.length) builder.append(text.substring(last))
}

private fun renderInlines(inlines: List<AcpMarkdownParser.Inline>, colors: ChatColors): AnnotatedString {
    val builder = AnnotatedString.Builder()
    fun appendInline(inline: AcpMarkdownParser.Inline) {
        when (inline) {
            is AcpMarkdownParser.Inline.Text -> appendTextWithPaths(builder, inline.text, colors)
            is AcpMarkdownParser.Inline.Code -> {
                builder.withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        color = colors.info,
                    ),
                ) {
                    append(inline.code)
                }
            }
            is AcpMarkdownParser.Inline.Bold -> {
                builder.withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    inline.children.forEach(::appendInline)
                }
            }
            is AcpMarkdownParser.Inline.Italic -> {
                builder.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    inline.children.forEach(::appendInline)
                }
            }
            is AcpMarkdownParser.Inline.Link -> {
                val linkStart = builder.length
                builder.withStyle(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline)) {
                    inline.label.forEach(::appendInline)
                }
                builder.addStringAnnotation(tag = "URL", annotation = inline.url, start = linkStart, end = builder.length)
            }
        }
    }
    inlines.forEach(::appendInline)
    return builder.toAnnotatedString()
}

private enum class ConsentTone {
    ALLOW,
    DENY,
    NEUTRAL,
}

private fun detectConsentTone(label: String, id: String): ConsentTone {
    val haystack = "$label $id".lowercase(Locale.ROOT)
    return when {
        listOf("allow", "yes", "approve", "accept", "continue", "ok").any { it in haystack } -> ConsentTone.ALLOW
        listOf("deny", "no", "reject", "decline", "cancel").any { it in haystack } -> ConsentTone.DENY
        else -> ConsentTone.NEUTRAL
    }
}

@Composable
private fun ConsentOptionButton(
    text: String,
    tone: ConsentTone,
    enabled: Boolean,
    colors: ChatColors,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val bg = when (tone) {
        ConsentTone.ALLOW -> if (enabled) colors.good.copy(alpha = 0.9f) else colors.disabled
        ConsentTone.DENY -> if (enabled) colors.bad.copy(alpha = 0.10f) else colors.surface
        ConsentTone.NEUTRAL -> if (enabled) colors.info.copy(alpha = 0.14f) else colors.disabled
    }
    val textColor = when (tone) {
        ConsentTone.ALLOW -> Color.White
        ConsentTone.DENY -> colors.bad
        ConsentTone.NEUTRAL -> colors.info
    }
    val borderColor = when (tone) {
        ConsentTone.ALLOW -> Color.Transparent
        ConsentTone.DENY -> colors.bad.copy(alpha = 0.7f)
        ConsentTone.NEUTRAL -> colors.info.copy(alpha = 0.4f)
    }
    Box(
        modifier = Modifier
            .background(bg, shape)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        AppText(text = text, color = textColor, fontSize = 11.sp)
    }
}

@Composable
private fun FlatActionButton(
    text: String,
    enabled: Boolean,
    colors: ChatColors,
    danger: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> colors.disabled
        danger -> colors.bad
        else -> colors.info
    }
    val paddingV = if (compact) 4.dp else 6.dp
    val paddingH = if (compact) 8.dp else 12.dp
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onClick() }
            .border(1.dp, if (danger && enabled) colors.bad.copy(alpha = 0.55f) else Color.Transparent, RoundedCornerShape(8.dp))
            .padding(horizontal = paddingH, vertical = paddingV),
    ) {
        AppText(text = text, color = Color.White, fontSize = if (compact) 11.sp else 12.sp)
    }
}

@Composable
private fun SectionHeader(
    title: String,
    status: String,
    statusTone: Color,
    colors: ChatColors,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppText(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        AppText(
            text = status,
            color = statusTone,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .background(statusTone.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                .border(1.dp, statusTone.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun AppText(
    text: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            lineHeight = lineHeight,
        ),
    )
}

@Composable
private fun AppText(
    text: AnnotatedString,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            lineHeight = lineHeight,
        ),
    )
}

@Composable
private fun MarkdownText(
    text: AnnotatedString,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    onLinkClick: (String) -> Unit,
) {
    val hasLinks = remember(text) { text.getStringAnnotations("URL", 0, text.length).isNotEmpty() }
    val layoutResult = remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    BasicText(
        text = text,
        modifier = modifier
            .then(if (hasLinks) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .pointerInput(text) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Release) {
                            val pos = event.changes.firstOrNull()?.position ?: continue
                            layoutResult.value?.let { layout ->
                                val offset = layout.getOffsetForPosition(pos)
                                text.getStringAnnotations("URL", offset, offset)
                                    .firstOrNull()?.let { onLinkClick(it.item) }
                            }
                        }
                    }
                }
            },
        style = TextStyle(
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            lineHeight = lineHeight,
        ),
        onTextLayout = { layoutResult.value = it },
    )
}

private data class ChatColors(
    val panelBg: Color,
    val surface: Color,
    val surfaceSoft: Color,
    val userBubble: Color,
    val toolCard: Color,
    val inputBg: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val link: Color,
    val good: Color,
    val bad: Color,
    val info: Color,
    val progressTrack: Color,
    val debugBg: Color,
    val disabled: Color,
    val inlineCodeBg: Color,
    val chipBg: Color,
    val chipBorder: Color,
    val warningBg: Color,
    val warningBorder: Color,
    val warningText: Color,
)

private fun resolveChatColors(): ChatColors {
    val panelBg = uiColor("Panel.background", Color(0xFF2B2D30))
    val surface = uiColor("EditorPane.background", panelBg.mix(Color.White, 0.04f))
    val inputBg = uiColor("TextField.background", surface.mix(Color.Black, 0.06f))
    val border = uiColor("Component.borderColor", surface.mix(Color.White, 0.12f))
    val textPrimary = uiColor("Label.foreground", Color(0xFFE6EAF0))
    val textSecondary = textPrimary.mix(panelBg, 0.36f)
    val textMuted = textPrimary.mix(panelBg, 0.52f)
    val link = uiColor("Component.linkColor", Color(0xFF4A88F7))
    val isDark = panelBg.isDark()
    val good = if (isDark) Color(0xFF4DBA7A) else Color(0xFF1B7F46)
    val bad = if (isDark) Color(0xFFE06C75) else Color(0xFFBA2A36)
    val info = link
    val warningText = if (isDark) Color(0xFFFFCC66) else Color(0xFF8A4B00)

    return ChatColors(
        panelBg = panelBg,
        surface = surface,
        surfaceSoft = surface.mix(panelBg, 0.18f),
        userBubble = surface.mix(link, if (isDark) 0.08f else 0.06f),
        toolCard = surface.mix(panelBg, 0.14f),
        inputBg = inputBg,
        border = border,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        textMuted = textMuted,
        link = link,
        good = good,
        bad = bad,
        info = info,
        progressTrack = surface.mix(panelBg, 0.28f),
        debugBg = surface.mix(link, if (isDark) 0.10f else 0.08f),
        disabled = textMuted.mix(panelBg, 0.4f),
        inlineCodeBg = inputBg.mix(panelBg, 0.12f),
        chipBg = surface.mix(panelBg, 0.22f),
        chipBorder = border.mix(panelBg, 0.15f),
        warningBg = surface.mix(Color(0xFFFFB74D), if (isDark) 0.12f else 0.18f),
        warningBorder = border.mix(Color(0xFFFFB74D), if (isDark) 0.45f else 0.35f),
        warningText = warningText,
    )
}

private fun uiColor(key: String, fallback: Color): Color {
    val awt = UIManager.getColor(key) ?: return fallback
    return Color(awt.red, awt.green, awt.blue, awt.alpha)
}

private fun Color.mix(other: Color, ratio: Float): Color {
    val r = ratio.coerceIn(0f, 1f)
    return Color(
        red = red * (1f - r) + other.red * r,
        green = green * (1f - r) + other.green * r,
        blue = blue * (1f - r) + other.blue * r,
        alpha = alpha * (1f - r) + other.alpha * r,
    )
}

private fun Color.isDark(): Boolean {
    val luminance = (0.2126f * red) + (0.7152f * green) + (0.0722f * blue)
    return luminance < 0.5f
}

private fun extractReadPath(tb: ToolBlockPayload): String? {
    val fromDetails = Regex("(?m)^path:\\s*(.+)$").find(tb.details)?.groupValues?.get(1)?.trim()
    if (!fromDetails.isNullOrBlank()) return fromDetails
    val fromRawJson = Regex("\"path\"\\s*:\\s*\"([^\"]+)\"").find(tb.details)?.groupValues?.get(1)?.trim()
    if (!fromRawJson.isNullOrBlank()) return fromRawJson
    val fromTitle = Regex("(?i)^read\\s+(.+)$").find(tb.title)?.groupValues?.get(1)?.trim()
    return fromTitle?.takeIf { it.isNotBlank() }
}

private fun isReadInteraction(req: com.example.ideaai.acp.model.InteractionRequestPayload): Boolean {
    val haystack = "${req.title} ${req.message}".lowercase(Locale.ROOT)
    return "file read" in haystack || "read file" in haystack || "wants to read file" in haystack
}

private fun extractPathFromInteractionMessage(message: String): String? {
    val line = message.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("/") || it.contains(":\\") }
    return line?.takeIf { it.isNotBlank() }
}

private fun shouldShowSystemMessageInNormalMode(text: String): Boolean {
    if (text.isBlank()) return false
    val normalized = text.lowercase()
    return normalized.startsWith("execution failed") ||
        normalized.startsWith("execution timed out") ||
        normalized.startsWith("interaction response failed")
}

private fun collapseNoisyToolMessages(messages: List<ChatMessage>, debugEnabled: Boolean): List<Pair<Int, ChatMessage>> {
    if (debugEnabled) return messages.mapIndexed { idx, msg -> idx to msg }

    val interactionPaths = messages.mapNotNull { msg ->
        val req = msg.interactionRequest ?: return@mapNotNull null
        if (isReadInteraction(req)) return@mapNotNull null
        extractPathFromInteractionMessage(req.message)
            ?.let(::normalizeUiPath)
            ?.takeIf { it.isNotBlank() }
    }.toSet()
    val interactionFileNames = interactionPaths.map { File(it).name.lowercase(Locale.ROOT) }.toSet()

    return messages.mapIndexedNotNull { idx, msg ->
        val standaloneWrite = msg.role == ChatRole.TOOL &&
            msg.interactionRequest == null &&
            msg.writeDiffs.isNotEmpty()
        if (!standaloneWrite) return@mapIndexedNotNull idx to msg

        val matched = msg.writeDiffs.any { diff ->
            val path = normalizeUiPath(diff.path)
            val fileName = File(path).name.lowercase(Locale.ROOT)
            interactionPaths.contains(path) || interactionFileNames.contains(fileName)
        }
        if (matched) null else idx to msg
    }
}

private fun normalizeUiPath(path: String): String = path.trim().replace('\\', '/').lowercase(Locale.ROOT)
