package com.example.ideaai.acp.ui

import com.example.ideaai.acp.model.ChatRole
import com.example.ideaai.acp.session.AcpChatSessionService
import com.example.ideaai.acp.settings.AcpSettingsState
import com.example.ideaai.acp.tooling.AcpToolActionService
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.RenderingHints
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextPane
import javax.swing.JViewport
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.UIManager
import javax.swing.border.EmptyBorder
import javax.swing.text.Style
import javax.swing.text.StyleConstants
import javax.swing.text.StyleContext
import javax.swing.text.StyledDocument

class AcpChatPanel(
    private val project: Project,
) : JPanel(BorderLayout()), Disposable {

    private val session = project.service<AcpChatSessionService>()

    // ── Theme-aware colors ─────────────────────────────────────────────
    private val panelBg get() = UIUtil.getPanelBackground()
    private val editorBg get() = JBColor(0x1E1F28, 0x1E1F28)
    private val borderColor get() = JBColor(0x393B44, 0x393B44)
    private val textPrimary get() = JBColor(0xDCDCDC, 0xDCDCDC)
    private val textSecondary get() = JBColor(0x808080, 0x808080)
    private val textMuted get() = JBColor(0x6B6B6B, 0x6B6B6B)
    private val linkColor get() = JBColor(0x7C9FD4, 0x7C9FD4)
    private val chipBg get() = JBColor(0x2D3139, 0x2D3139)
    private val chipBorder get() = JBColor(0x454B54, 0x454B54)
    private val toolCardBg get() = JBColor(0x252526, 0x252526)
    private val toolCardBorder get() = JBColor(0x3C3C3C, 0x3C3C3C)
    private val userBubbleBg get() = JBColor(0x2A2D32, 0x2A2D32)
    private val codeBg get() = JBColor(0x1A1B26, 0x1A1B26)
    private val inputBg get() = JBColor(0x1E1F28, 0x1E1F28)
    private val inputBorder get() = JBColor(0x3C3C3C, 0x3C3C3C)
    private val accentGreen get() = JBColor(0x4EC994, 0x4EC994)
    private val accentOrange get() = JBColor(0xE8A855, 0xE8A855)
    private val stopRed get() = JBColor(0xE06C75, 0xE06C75)
    private val writeIconColor get() = JBColor(0xE8A855, 0xE8A855)

    private val baseFont: Font get() = UIManager.getFont("Label.font") ?: Font("Inter", Font.PLAIN, 13)

    // ── State ──────────────────────────────────────────────────────────
    private var pendingAgentResponse = false
    private var pendingSinceMs: Long? = null
    private var spinnerFrameIndex = 0
    private val spinnerDots = listOf("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

    private val spinnerTimer = Timer(80) {
        spinnerFrameIndex++
        if (pendingAgentResponse) SwingUtilities.invokeLater { render(autoscroll = false) }
    }
    private val thinkingTimer = Timer(1000) {
        if (pendingAgentResponse) SwingUtilities.invokeLater { render(autoscroll = false) }
    }

    // ── UI components ──────────────────────────────────────────────────
    private val messagesContainer = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        border = EmptyBorder(JBUI.insets(12, 16, 20, 16))
    }

    private val input = JTextArea(3, 20).apply {
        lineWrap = true
        wrapStyleWord = true
        border = EmptyBorder(JBUI.insets(10, 14, 10, 14))
        font = baseFont.deriveFont(Font.PLAIN, 13f)
    }

    private val sendButton = JButton(AllIcons.Actions.Execute)
    private val stopButton = JButton(AllIcons.Actions.Suspend)

    init {
        background = panelBg
        border = EmptyBorder(0, 0, 0, 0)

        add(buildHeader(), BorderLayout.NORTH)
        add(buildCenterArea(), BorderLayout.CENTER)
        add(buildInputArea(), BorderLayout.SOUTH)

        sendButton.addActionListener { submit() }
        stopButton.addActionListener {
            session.cancelActiveRequest()
            setPendingResponse(false)
            sendButton.isEnabled = true
            stopButton.isEnabled = false
            render()
        }
        input.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER && !e.isShiftDown) {
                    e.consume()
                    submit()
                }
            }
        })
        addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent?) {
                SwingUtilities.invokeLater { render(autoscroll = false) }
            }
        })

        render()
    }

    // ══════════════════════════════════════════════════════════════════
    //  HEADER
    // ══════════════════════════════════════════════════════════════════

    private fun buildHeader(): JPanel {
        val title = JLabel("AI Chat").apply {
            font = baseFont.deriveFont(Font.BOLD, 14f)
            foreground = textPrimary
        }

        val newChatBtn = createTextButton("+ New Chat") {
            session.closeSessionFully()
            setPendingResponse(false)
            sendButton.isEnabled = true
            stopButton.isEnabled = false
            render()
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = true
            background = panelBg
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, borderColor),
                EmptyBorder(JBUI.insets(8, 16, 8, 16)),
            )
            add(title, BorderLayout.WEST)
            add(newChatBtn, BorderLayout.EAST)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  MESSAGE AREA
    // ══════════════════════════════════════════════════════════════════

    private fun buildCenterArea(): JScrollPane {
        return JScrollPane(messagesContainer).apply {
            border = BorderFactory.createEmptyBorder()
            isOpaque = true
            viewport.isOpaque = true
            background = panelBg
            viewport.background = panelBg
            verticalScrollBar.unitIncrement = 18
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  INPUT AREA
    // ══════════════════════════════════════════════════════════════════

    private fun buildInputArea(): JPanel {
        input.apply {
            background = inputBg
            foreground = textPrimary
            caretColor = textPrimary
        }

        sendButton.apply {
            toolTipText = "Send"
            preferredSize = Dimension(30, 30)
            isFocusPainted = false
            isContentAreaFilled = false
            border = EmptyBorder(0, 0, 0, 0)
            foreground = accentGreen
        }
        stopButton.apply {
            toolTipText = "Stop"
            preferredSize = Dimension(30, 30)
            isFocusPainted = false
            isContentAreaFilled = false
            border = EmptyBorder(0, 0, 0, 0)
            foreground = stopRed
            isEnabled = false
        }

        val inputWrap = JPanel(BorderLayout()).apply {
            isOpaque = true
            background = inputBg
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(inputBorder, 1, true),
                EmptyBorder(0, 0, 0, 0),
            )
            add(input, BorderLayout.CENTER)
        }

        val hint = JLabel("Shift+Enter for newline").apply {
            foreground = textMuted
            font = baseFont.deriveFont(Font.PLAIN, 11f)
        }

        val bottomBar = JPanel(BorderLayout()).apply {
            isOpaque = false
            border = EmptyBorder(JBUI.insets(6, 2, 0, 2))
            add(hint, BorderLayout.WEST)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
                isOpaque = false
                add(stopButton)
                add(sendButton)
            }, BorderLayout.EAST)
        }

        return JPanel(BorderLayout(0, 0)).apply {
            isOpaque = true
            background = panelBg
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, borderColor),
                EmptyBorder(JBUI.insets(12, 16, 12, 16)),
            )
            add(inputWrap, BorderLayout.CENTER)
            add(bottomBar, BorderLayout.SOUTH)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  RENDER
    // ══════════════════════════════════════════════════════════════════

    private fun render(autoscroll: Boolean = true) {
        messagesContainer.removeAll()

        val messages = session.getMessages()
        messages.forEach { message ->
            val block = when (message.role) {
                ChatRole.USER -> createUserBlock(message.text)
                ChatRole.ASSISTANT -> createAssistantBlock(message.text, message.timestampMs)
                ChatRole.TOOL -> createToolBlock(message.text)
                ChatRole.DEBUG -> createDebugBlock(message.text)
                ChatRole.SYSTEM -> createSystemBlock(message.text)
            }
            messagesContainer.add(block)
            messagesContainer.add(Box.createVerticalStrut(4))
        }
        if (pendingAgentResponse) {
            messagesContainer.add(createThinkingIndicator())
            messagesContainer.add(Box.createVerticalStrut(4))
        }

        messagesContainer.revalidate()
        messagesContainer.repaint()

        if (autoscroll) {
            SwingUtilities.invokeLater {
                val viewport = messagesContainer.parent as? JViewport ?: return@invokeLater
                viewport.viewPosition = Point(0, messagesContainer.height)
            }
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  USER MESSAGE — simple indented block
    // ══════════════════════════════════════════════════════════════════

    private fun createUserBlock(text: String): JPanel {
        val contentText = stripAllMarkers(text)
        val body = JTextArea(contentText).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            font = baseFont.deriveFont(Font.PLAIN, 13f)
            foreground = textPrimary
            background = userBubbleBg
            border = EmptyBorder(JBUI.insets(10, 14, 10, 14))
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            add(RoundedPanel(userBubbleBg, 10).apply {
                layout = BorderLayout()
                add(body, BorderLayout.CENTER)
            }, BorderLayout.CENTER)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  ASSISTANT MESSAGE — plain text with code blocks
    // ══════════════════════════════════════════════════════════════════

    private fun createAssistantBlock(text: String, timestampMs: Long): JPanel {
        val contentText = stripAllMarkers(text)
        val container = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
        }

        // Parse and render markdown-like content with code blocks
        val codeBlockPattern = Regex("```(\\w+)?\\n([\\s\\S]*?)\\n```")
        var cursor = 0
        codeBlockPattern.findAll(contentText).forEach { match ->
            val before = contentText.substring(cursor, match.range.first).trim()
            if (before.isNotBlank()) {
                container.add(createTextLabel(before))
                container.add(Box.createVerticalStrut(6))
            }
            val lang = match.groupValues[1].ifBlank { "" }
            val code = match.groupValues[2]
            container.add(createCodeBlock(code, lang))
            container.add(Box.createVerticalStrut(6))
            cursor = match.range.last + 1
        }
        val tail = contentText.substring(cursor).trim()
        if (tail.isNotBlank()) {
            container.add(createTextLabel(tail))
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            border = EmptyBorder(JBUI.insets(4, 0, 4, 0))
            add(container, BorderLayout.CENTER)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  TOOL BLOCK — compact card with icon + status
    // ══════════════════════════════════════════════════════════════════

    private fun createToolBlock(text: String): JPanel {
        val toolBlocks = parseToolBlocks(text)
        val parsed = parseWriteDiffMarkers(text)
        val debugBlocks = parseDebugBlocks(text)

        val container = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
        }

        // Collect diff markers by path for Write blocks
        val actionService = project.service<AcpToolActionService>()
        val diffsByPath = parsed.markers.groupBy { File(it.path).name.ifBlank { it.path } }
        val usedDiffPaths = mutableSetOf<String>()

        toolBlocks.forEach { block ->
            if (block.title.startsWith("Read ") && !isDebugToolEventsEnabled()) {
                // ── READ: icon + "Reading" + file badge ──
                container.add(createReadChip(block))
                container.add(Box.createVerticalStrut(3))
            } else if (block.title.startsWith("Write ") && !isDebugToolEventsEnabled()) {
                // ── WRITE: file badge with expand + diff ──
                val fileName = block.title.removePrefix("Write ").trim()
                val diffs = diffsByPath[fileName].orEmpty()
                usedDiffPaths += fileName
                container.add(createWriteChip(block, fileName, diffs, actionService))
                container.add(Box.createVerticalStrut(3))
            } else if (isTerminalOrSearchBlock(block) && !isDebugToolEventsEnabled()) {
                // ── TERMINAL/SEARCH: inline text with icon ──
                container.add(createCommandChip(block))
                container.add(Box.createVerticalStrut(3))
            } else {
                container.add(createToolCard(block))
                container.add(Box.createVerticalStrut(6))
            }
        }

        debugBlocks.forEach { block ->
            container.add(createDebugCard(block))
            container.add(Box.createVerticalStrut(6))
        }

        // Remaining diff markers not attached to a Write block
        parsed.markers
            .filter { File(it.path).name.ifBlank { it.path } !in usedDiffPaths }
            .forEach { marker ->
                container.add(createDiffButton(marker, actionService))
                container.add(Box.createVerticalStrut(3))
            }

        val cleanedText = stripAllMarkers(parsed.cleanedText)
        if (cleanedText.isNotBlank()) {
            container.add(createTextLabel(cleanedText))
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            add(container, BorderLayout.CENTER)
        }
    }

    private fun isTerminalOrSearchBlock(block: ToolBlock): Boolean {
        val t = block.title.lowercase()
        return t.startsWith("terminal/") || t.contains("search") || t.contains("run command") ||
            t.startsWith("execute") || t.startsWith("bash")
    }

    /**
     * Compact tool card: bordered box with icon, title, expandable details.
     */
    private fun createToolCard(block: ToolBlock): JPanel {
        val icon = when {
            block.title.startsWith("Write ") -> AllIcons.Actions.Edit
            block.title.startsWith("terminal/") -> AllIcons.Debugger.Console
            else -> AllIcons.General.InspectionsEye
        }

        val titleLabel = JLabel(block.title).apply {
            this.icon = icon
            font = baseFont.deriveFont(Font.BOLD, 12f)
            foreground = textPrimary
            iconTextGap = 8
        }

        val statusText = extractStatusFromDetails(block.details)
        val statusLabel = JLabel(statusText).apply {
            font = baseFont.deriveFont(Font.PLAIN, 11f)
            foreground = textMuted
        }

        val detailsPane = createFormattedDetailsPane(block.details)
        val detailsScroll = JScrollPane(detailsPane).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = BorderFactory.createEmptyBorder()
            verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED
            preferredSize = Dimension(10, 160)
            maximumSize = Dimension(Int.MAX_VALUE, 200)
            isVisible = false
        }

        val header = JPanel(BorderLayout(8, 0)).apply {
            isOpaque = false
            add(titleLabel, BorderLayout.WEST)
            add(statusLabel, BorderLayout.EAST)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    detailsScroll.isVisible = !detailsScroll.isVisible
                    (detailsScroll.parent as? JPanel)?.revalidate()
                    (detailsScroll.parent as? JPanel)?.repaint()
                    messagesContainer.revalidate()
                    messagesContainer.repaint()
                }
            })
        }

        return RoundedPanel(toolCardBg, 8).apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(toolCardBorder, 1, true),
                EmptyBorder(JBUI.insets(8, 12, 8, 12)),
            )
            add(header)
            add(detailsScroll)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }
    }

    /**
     * Read chip — matches reference style:
     * 👁 Reading  [FileName.java]
     * The file badge is clickable and opens the file in editor.
     */
    private fun createReadChip(block: ToolBlock): JPanel {
        val rawPath = extractPathFromToolDetails(block.details)
        val fileName = block.title.removePrefix("Read ").trim().ifBlank {
            rawPath?.let { File(it).name } ?: "file"
        }

        val iconLabel = JLabel(AllIcons.Actions.Preview).apply {
            border = EmptyBorder(0, 0, 0, 4)
        }
        val actionLabel = JLabel("Reading").apply {
            font = baseFont.deriveFont(Font.PLAIN, 13f)
            foreground = textSecondary
        }
        val badge = createFileBadge(fileName) {
            rawPath?.let { openFileInEditor(it) }
        }

        return JPanel(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, 30)
            add(iconLabel)
            add(actionLabel)
            add(badge)
        }
    }

    /**
     * Write block — matches reference style:
     *
     *   Add Spring Security dependencies to pom.xml     (title from details)
     *   ┌──────────────────────────────────────────────┐
     *   │ </> pom.xml    +1                          × │
     *   └──────────────────────────────────────────────┘
     *
     * File card is clickable → opens diff. × dismisses/collapses.
     */
    private fun createWriteChip(
        block: ToolBlock,
        fileName: String,
        diffs: List<WriteDiffMarker>,
        actionService: AcpToolActionService,
    ): JPanel {
        // ── Extract line stats from details ──
        val addedLines = extractAddedLineCount(block.details)
        val lineStatText = if (addedLines > 0) "+$addedLines" else ""

        // ── Title label (description of what was written) ──
        val writeDescription = extractWriteDescription(block)
        val titleLabel = if (writeDescription.isNotBlank()) {
            JLabel(writeDescription).apply {
                font = baseFont.deriveFont(Font.PLAIN, 13f)
                foreground = textPrimary
                border = EmptyBorder(JBUI.insets(0, 0, 4, 0))
                alignmentX = LEFT_ALIGNMENT
            }
        } else null

        // ── File card ──
        val fileIcon = JLabel(AllIcons.FileTypes.Any_type).apply {
            border = EmptyBorder(0, 0, 0, 6)
        }
        val fileNameLabel = JLabel(fileName).apply {
            font = Font("JetBrains Mono", Font.PLAIN, 12)
            foreground = textPrimary
        }
        val lineStatLabel = JLabel(lineStatText).apply {
            font = baseFont.deriveFont(Font.PLAIN, 11f)
            foreground = accentGreen
            border = EmptyBorder(0, 8, 0, 0)
        }

        // Details pane (hidden by default)
        val detailsPane = createFormattedDetailsPane(block.details)
        val detailsScroll = JScrollPane(detailsPane).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = BorderFactory.createEmptyBorder()
            verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED
            preferredSize = Dimension(10, 140)
            maximumSize = Dimension(Int.MAX_VALUE, 180)
            isVisible = false
            alignmentX = LEFT_ALIGNMENT
        }

        val collapseLabel = JLabel(AllIcons.Actions.Close).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = "Toggle details"
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    detailsScroll.isVisible = !detailsScroll.isVisible
                    icon = if (detailsScroll.isVisible) AllIcons.General.ArrowDown else AllIcons.Actions.Close
                    (detailsScroll.parent as? JPanel)?.revalidate()
                    (detailsScroll.parent as? JPanel)?.repaint()
                    messagesContainer.revalidate()
                    messagesContainer.repaint()
                }
            })
        }

        val fileCardContent = JPanel(BorderLayout(4, 0)).apply {
            isOpaque = false
            border = EmptyBorder(JBUI.insets(8, 12, 8, 12))
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                isOpaque = false
                add(fileIcon)
                add(fileNameLabel)
                add(lineStatLabel)
            }, BorderLayout.WEST)
            add(collapseLabel, BorderLayout.EAST)

            // Clicking the card opens diff
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    // If click is not on the collapse button, open diff
                    if (e.component !== collapseLabel) {
                        val diff = diffs.firstOrNull()
                        if (diff != null) {
                            actionService.openWriteDiff(diff.actionId)
                        }
                    }
                }
            })
        }

        val writeCardBg = JBColor(0x1E1F28, 0x1E1F28)
        val fileCard = RoundedPanel(writeCardBg, 8).apply {
            layout = BorderLayout()
            border = BorderFactory.createLineBorder(toolCardBorder, 1, true)
            add(fileCardContent, BorderLayout.CENTER)
            maximumSize = Dimension(Int.MAX_VALUE, 40)
            alignmentX = LEFT_ALIGNMENT
        }

        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            border = EmptyBorder(JBUI.insets(2, 0, 2, 0))
            if (titleLabel != null) add(titleLabel)
            add(fileCard)
            add(detailsScroll)
        }
    }

    /**
     * Extracts the number of added lines from tool details.
     * Looks for patterns like "added lines: 52" or "changed: file.kt (+5/-2)".
     */
    private fun extractAddedLineCount(details: String): Int {
        // Try "added lines: N"
        val addedMatch = Regex("added lines:\\s*(\\d+)").find(details)
        if (addedMatch != null) return addedMatch.groupValues[1].toIntOrNull() ?: 0

        // Try "changed: ... (+N/-M)"
        val changedMatch = Regex("\\(\\+(\\d+)/").find(details)
        if (changedMatch != null) return changedMatch.groupValues[1].toIntOrNull() ?: 0

        return 0
    }

    /**
     * Extracts a description for the write action from the tool block title/details.
     * Returns the block title if it's descriptive, or extracts path info.
     */
    private fun extractWriteDescription(block: ToolBlock): String {
        // The title is typically "Write FileName.kt" — not very descriptive on its own.
        // Use it as-is since the agent context usually provides description above.
        return block.title
    }

    /**
     * Command/terminal/search chip — inline text with icon:
     * ▶ Running command  or  🔍 Searching project files for '...'
     */
    private fun createCommandChip(block: ToolBlock): JPanel {
        val icon = when {
            block.title.lowercase().contains("search") -> AllIcons.Actions.Find
            else -> AllIcons.Debugger.Console
        }

        val statusText = extractStatusFromDetails(block.details)
        val displayStatus = when (statusText.lowercase()) {
            "completed", "done" -> "Done"
            "running", "running...", "in_progress" -> "Running..."
            "failed" -> "Failed"
            else -> statusText.ifBlank { "Running..." }
        }

        val detailsPane = createFormattedDetailsPane(block.details)
        val detailsScroll = JScrollPane(detailsPane).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = BorderFactory.createEmptyBorder()
            verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED
            preferredSize = Dimension(10, 140)
            maximumSize = Dimension(Int.MAX_VALUE, 180)
            isVisible = false
        }

        val toggleLabel = JLabel(AllIcons.General.ArrowRight).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    detailsScroll.isVisible = !detailsScroll.isVisible
                    this@apply.icon = if (detailsScroll.isVisible) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
                    (detailsScroll.parent as? JPanel)?.revalidate()
                    (detailsScroll.parent as? JPanel)?.repaint()
                    messagesContainer.revalidate()
                    messagesContainer.repaint()
                }
            })
        }

        val header = JPanel(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, 30)
            add(JLabel(icon))
            add(JLabel(block.title).apply {
                font = baseFont.deriveFont(Font.PLAIN, 13f)
                foreground = textSecondary
            })
            add(Box.createHorizontalStrut(4))
            add(JLabel(displayStatus).apply {
                font = baseFont.deriveFont(Font.ITALIC, 11f)
                foreground = textMuted
            })
            add(Box.createHorizontalStrut(2))
            add(toggleLabel)
        }

        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            add(header)
            add(detailsScroll)
        }
    }

    /**
     * Creates a file-name badge with rounded background — matches the reference chip style.
     */
    private fun createFileBadge(fileName: String, onClick: (() -> Unit)? = null): JLabel {
        return object : JLabel(fileName) {
            init {
                font = Font("JetBrains Mono", Font.PLAIN, 12)
                foreground = linkColor
                isOpaque = false
                border = EmptyBorder(JBUI.insets(2, 8, 2, 8))
                if (onClick != null) {
                    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                    addMouseListener(object : MouseAdapter() {
                        override fun mouseClicked(e: MouseEvent) { onClick() }
                    })
                }
            }

            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = chipBg
                g2.fillRoundRect(0, 0, width, height, 6, 6)
                g2.dispose()
                super.paintComponent(g)
            }
        }
    }

    /**
     * Inline "Diff" link for write actions.
     */
    private fun createInlineDiffLink(marker: WriteDiffMarker, actionService: AcpToolActionService): JLabel {
        return JLabel("Diff").apply {
            icon = AllIcons.Actions.Diff
            font = baseFont.deriveFont(Font.PLAIN, 11f)
            foreground = linkColor
            iconTextGap = 3
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    actionService.openWriteDiff(marker.actionId)
                }
            })
        }
    }

    /**
     * Standalone diff button (for markers not attached to a Write chip).
     */
    private fun createDiffButton(marker: WriteDiffMarker, actionService: AcpToolActionService): JPanel {
        val fileName = File(marker.path).name.ifBlank { marker.path }
        return JPanel(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, 28)
            add(JLabel(AllIcons.Actions.Diff))
            add(JLabel("Show changes:").apply {
                font = baseFont.deriveFont(Font.PLAIN, 12f)
                foreground = textSecondary
            })
            add(createFileBadge(fileName) {
                actionService.openWriteDiff(marker.actionId)
            })
        }
    }

    /**
     * Debug card — similar to tool card but dimmer styling.
     */
    private fun createDebugCard(block: ToolBlock): JPanel {
        val titleLabel = JLabel(block.title).apply {
            icon = AllIcons.General.Information
            font = baseFont.deriveFont(Font.PLAIN, 11f)
            foreground = textMuted
            iconTextGap = 6
        }

        val detailsPane = createFormattedDetailsPane(block.details)
        val detailsScroll = JScrollPane(detailsPane).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = BorderFactory.createEmptyBorder()
            verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED
            preferredSize = Dimension(10, 120)
            maximumSize = Dimension(Int.MAX_VALUE, 160)
            isVisible = false
        }

        val header = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(titleLabel, BorderLayout.WEST)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    detailsScroll.isVisible = !detailsScroll.isVisible
                    (detailsScroll.parent as? JPanel)?.revalidate()
                    (detailsScroll.parent as? JPanel)?.repaint()
                    messagesContainer.revalidate()
                    messagesContainer.repaint()
                }
            })
        }

        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = EmptyBorder(JBUI.insets(2, 12, 2, 12))
            add(header)
            add(detailsScroll)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  DEBUG BLOCK (top-level ChatRole.DEBUG)
    // ══════════════════════════════════════════════════════════════════

    private fun createDebugBlock(text: String): JPanel {
        val debugBlocks = parseDebugBlocks(text)
        val container = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
        }
        debugBlocks.forEach { block ->
            container.add(createDebugCard(block))
            container.add(Box.createVerticalStrut(4))
        }
        val cleaned = stripAllMarkers(text)
        if (cleaned.isNotBlank()) {
            container.add(createTextLabel(cleaned))
        }
        return JPanel(BorderLayout()).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            add(container, BorderLayout.CENTER)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  SYSTEM MESSAGE — subtle, italic
    // ══════════════════════════════════════════════════════════════════

    private fun createSystemBlock(text: String): JPanel {
        val label = JLabel(text).apply {
            font = baseFont.deriveFont(Font.ITALIC, 12f)
            foreground = textMuted
            border = EmptyBorder(JBUI.insets(4, 0, 4, 0))
        }
        return JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, 30)
            add(label)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  THINKING INDICATOR
    // ══════════════════════════════════════════════════════════════════

    private fun createThinkingIndicator(): JPanel {
        val startedAt = pendingSinceMs ?: System.currentTimeMillis()
        val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
        val frame = spinnerDots[spinnerFrameIndex % spinnerDots.size]
        val timeStr = if (elapsedSec > 0) " ${elapsedSec}s" else ""

        val label = JLabel("$frame Thinking...$timeStr").apply {
            font = baseFont.deriveFont(Font.PLAIN, 12f)
            foreground = textSecondary
        }

        return JPanel(FlowLayout(FlowLayout.LEFT, 0, 4)).apply {
            isOpaque = false
            maximumSize = Dimension(Int.MAX_VALUE, 30)
            add(label)
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  SHARED COMPONENTS
    // ══════════════════════════════════════════════════════════════════

    private fun createTextLabel(text: String): JTextArea {
        return JTextArea(text).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            font = baseFont.deriveFont(Font.PLAIN, 13f)
            foreground = textPrimary
            isOpaque = false
            border = EmptyBorder(JBUI.insets(2, 0, 2, 0))
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }
    }

    private fun createCodeBlock(code: String, lang: String): JPanel {
        val langLabel = if (lang.isNotBlank()) {
            JLabel(lang).apply {
                font = baseFont.deriveFont(Font.PLAIN, 10f)
                foreground = textMuted
                border = EmptyBorder(JBUI.insets(4, 10, 0, 10))
            }
        } else null

        val textPane = JTextPane().apply {
            isEditable = false
            background = codeBg
            foreground = JBColor(0xD4D4D4, 0xD4D4D4)
            font = Font("JetBrains Mono", Font.PLAIN, 12)
            border = EmptyBorder(JBUI.insets(8, 12, 8, 12))
        }
        val doc = textPane.styledDocument
        val styles = createCodeStyles(doc)
        appendStyled(doc, code, styles.code)
        if (lang == "json") applyJsonHighlighting(doc, code, 0, styles)
        else if (lang in listOf("bash", "sh", "shell")) applyBashHighlighting(doc, code, 0, styles)

        return RoundedPanel(codeBg, 8).apply {
            layout = BorderLayout()
            border = BorderFactory.createLineBorder(toolCardBorder, 1, true)
            if (langLabel != null) add(langLabel, BorderLayout.NORTH)
            add(textPane, BorderLayout.CENTER)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }
    }

    private fun createTextButton(text: String, action: () -> Unit): JLabel {
        return JLabel(text).apply {
            font = baseFont.deriveFont(Font.PLAIN, 12f)
            foreground = textSecondary
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) { action() }
                override fun mouseEntered(e: MouseEvent) { foreground = textPrimary }
                override fun mouseExited(e: MouseEvent) { foreground = textSecondary }
            })
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  ACTIONS
    // ══════════════════════════════════════════════════════════════════

    private fun submit() {
        val text = input.text.trim()
        if (text.isBlank()) return
        input.text = ""
        sendButton.isEnabled = false
        stopButton.isEnabled = true
        setPendingResponse(true)

        session.submitPromptAsync(
            prompt = text,
            onUpdate = {
                SwingUtilities.invokeLater {
                    if (hasAgentOrToolAfterLastUser()) setPendingResponse(false)
                    render()
                }
            },
            onComplete = {
                SwingUtilities.invokeLater {
                    setPendingResponse(false)
                    render()
                    sendButton.isEnabled = true
                    stopButton.isEnabled = false
                }
            },
        )
    }

    private fun setPendingResponse(active: Boolean) {
        if (active) {
            if (pendingSinceMs == null) pendingSinceMs = System.currentTimeMillis()
            pendingAgentResponse = true
            if (!thinkingTimer.isRunning) thinkingTimer.start()
            if (!spinnerTimer.isRunning) spinnerTimer.start()
        } else {
            thinkingTimer.stop()
            spinnerTimer.stop()
            pendingSinceMs = null
            pendingAgentResponse = false
        }
    }

    private fun hasAgentOrToolAfterLastUser(): Boolean {
        val all = session.getMessages()
        val lastUserIndex = all.indexOfLast { it.role == ChatRole.USER }
        if (lastUserIndex < 0) return false
        return all.drop(lastUserIndex + 1).any { it.role == ChatRole.ASSISTANT || it.role == ChatRole.TOOL }
    }

    override fun dispose() {
        spinnerTimer.stop()
        thinkingTimer.stop()
        session.closeSessionFully()
    }

    // ══════════════════════════════════════════════════════════════════
    //  PARSING helpers (markers, tool blocks, diffs, etc.)
    // ══════════════════════════════════════════════════════════════════

    private fun stripAllMarkers(text: String): String {
        var result = text
        result = Regex("\\[\\[ACP_TOOL_BLOCK\\|[^\\]]+]]").replace(result, "")
        result = Regex("\\[\\[ACP_WRITE_DIFF\\|[^\\]]+]]").replace(result, "")
        result = Regex("\\[\\[ACP_DEBUG_BLOCK\\|[^\\]]+]]").replace(result, "")
        return result.trim()
    }

    private fun parseToolBlocks(text: String): List<ToolBlock> {
        val patternWithId = Regex("\\[\\[ACP_TOOL_BLOCK\\|([^|]+)\\|([^|]+)\\|([^\\]]+)]]")
        val patternLegacy = Regex("\\[\\[ACP_TOOL_BLOCK\\|([^|]+)\\|([^\\]]+)]]")

        val withId = patternWithId.findAll(text).mapNotNull { match ->
            runCatching {
                val title = String(Base64.getDecoder().decode(match.groupValues[2]), Charsets.UTF_8)
                val details = String(Base64.getDecoder().decode(match.groupValues[3]), Charsets.UTF_8)
                ToolBlock(title = title, details = details)
            }.getOrNull()
        }.toList()
        if (withId.isNotEmpty()) return withId

        return patternLegacy.findAll(text).mapNotNull { match ->
            runCatching {
                val title = String(Base64.getDecoder().decode(match.groupValues[1]), Charsets.UTF_8)
                val details = String(Base64.getDecoder().decode(match.groupValues[2]), Charsets.UTF_8)
                ToolBlock(title = title, details = details)
            }.getOrNull()
        }.toList()
    }

    private fun parseWriteDiffMarkers(text: String): ParsedMarkers {
        val patternWithToolCall = Regex("\\[\\[ACP_WRITE_DIFF\\|([^|]+)\\|([^|]+)\\|([^\\]]+)]]")
        val patternLegacy = Regex("\\[\\[ACP_WRITE_DIFF\\|([^|]+)\\|([^\\]]+)]]")
        val markers = mutableListOf<WriteDiffMarker>()
        var cleaned = patternWithToolCall.replace(text) { match ->
            markers += WriteDiffMarker(actionId = match.groupValues[2], path = match.groupValues[3])
            ""
        }
        cleaned = patternLegacy.replace(cleaned) { match ->
            markers += WriteDiffMarker(actionId = match.groupValues[1], path = match.groupValues[2])
            ""
        }.trim()
        return ParsedMarkers(cleanedText = cleaned, markers = markers)
    }

    private fun parseDebugBlocks(text: String): List<ToolBlock> {
        val pattern = Regex("\\[\\[ACP_DEBUG_BLOCK\\|([^|]+)\\|([^\\]]+)]]")
        return pattern.findAll(text).mapNotNull { match ->
            runCatching {
                val title = String(Base64.getDecoder().decode(match.groupValues[1]), Charsets.UTF_8)
                val details = String(Base64.getDecoder().decode(match.groupValues[2]), Charsets.UTF_8)
                ToolBlock(title = title, details = details)
            }.getOrNull()
        }.toList()
    }

    private fun extractStatusFromDetails(details: String): String {
        val statusLine = details.lineSequence().firstOrNull { it.trim().startsWith("status:") }
        val status = statusLine?.substringAfter(":")?.trim() ?: ""
        return when (status.lowercase()) {
            "completed" -> "Done"
            "running", "in_progress" -> "Running..."
            "failed" -> "Failed"
            else -> status.ifBlank { "" }
        }
    }

    private fun extractPathFromToolDetails(details: String): String? {
        return details.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("path:") }
            ?.removePrefix("path:")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun openFileInEditor(path: String) {
        val file = File(path).let { candidate ->
            if (candidate.isAbsolute) candidate else {
                val base = project.basePath
                if (base.isNullOrBlank()) candidate else File(base, path)
            }
        }
        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file) ?: return
        FileEditorManager.getInstance(project).openFile(virtualFile, true)
    }

    private fun isDebugToolEventsEnabled(): Boolean {
        return AcpSettingsState.getInstance().getActiveProfile().debugToolEvents
    }

    // ══════════════════════════════════════════════════════════════════
    //  DETAILS PANE (syntax-highlighted)
    // ══════════════════════════════════════════════════════════════════

    private fun createFormattedDetailsPane(details: String): JTextPane {
        val pane = JTextPane().apply {
            isEditable = false
            isOpaque = false
            foreground = textSecondary
            font = Font("JetBrains Mono", Font.PLAIN, 11)
        }
        val doc = pane.styledDocument
        val styles = createCodeStyles(doc)

        val normalized = ensureFencedJsonBlocks(details)
        val codeBlock = Regex("```(\\w+)?\\n([\\s\\S]*?)\\n```")
        var index = 0
        codeBlock.findAll(normalized).forEach { match ->
            val plain = normalized.substring(index, match.range.first)
            appendStyled(doc, plain, styles.plain)
            val lang = match.groupValues[1].trim().lowercase()
            val code = match.groupValues[2]
            val codeStart = doc.length
            appendStyled(doc, code + "\n", styles.code)
            if (lang == "json") applyJsonHighlighting(doc, code, codeStart, styles)
            else if (lang in listOf("bash", "sh", "shell")) applyBashHighlighting(doc, code, codeStart, styles)
            index = match.range.last + 1
        }
        appendStyled(doc, normalized.substring(index), styles.plain)
        return pane
    }

    private fun ensureFencedJsonBlocks(details: String): String {
        var result = details
        listOf("rawInput", "rawOutput").forEach { key ->
            val marker = "$key:\n"
            val start = result.indexOf(marker)
            if (start < 0) return@forEach
            val jsonStart = start + marker.length
            if (result.substring(jsonStart).startsWith("```")) return@forEach
            val tail = result.substring(jsonStart).trimStart()
            if (!(tail.startsWith("{") || tail.startsWith("["))) return@forEach
            val fenced = buildString {
                append("$key:\n```json\n")
                append(result.substring(jsonStart).trim())
                append("\n```")
            }
            result = result.substring(0, start) + fenced
        }
        return result
    }

    // ══════════════════════════════════════════════════════════════════
    //  CODE STYLES & HIGHLIGHTING
    // ══════════════════════════════════════════════════════════════════

    private data class CodeStyles(
        val plain: Style,
        val code: Style,
        val jsonKey: Style,
        val jsonString: Style,
        val jsonNumber: Style,
        val jsonKeyword: Style,
        val bashCommand: Style,
        val bashComment: Style,
    )

    private fun createCodeStyles(doc: StyledDocument): CodeStyles {
        val ctx = StyleContext.getDefaultStyleContext()
        val base = doc.addStyle("plain", ctx.getStyle(StyleContext.DEFAULT_STYLE))
        StyleConstants.setForeground(base, textSecondary)
        StyleConstants.setFontFamily(base, "JetBrains Mono")
        StyleConstants.setFontSize(base, 11)

        val code = doc.addStyle("code", base)
        StyleConstants.setBackground(code, codeBg)
        StyleConstants.setForeground(code, JBColor(0xD4D4D4, 0xD4D4D4))

        val jsonKey = doc.addStyle("jsonKey", code)
        StyleConstants.setForeground(jsonKey, JBColor(0x9CDCFE, 0x9CDCFE))

        val jsonString = doc.addStyle("jsonString", code)
        StyleConstants.setForeground(jsonString, JBColor(0xCE9178, 0xCE9178))

        val jsonNumber = doc.addStyle("jsonNumber", code)
        StyleConstants.setForeground(jsonNumber, JBColor(0xB5CEA8, 0xB5CEA8))

        val jsonKeyword = doc.addStyle("jsonKeyword", code)
        StyleConstants.setForeground(jsonKeyword, JBColor(0x569CD6, 0x569CD6))
        StyleConstants.setBold(jsonKeyword, true)

        val bashCommand = doc.addStyle("bashCommand", code)
        StyleConstants.setForeground(bashCommand, JBColor(0x569CD6, 0x569CD6))
        StyleConstants.setBold(bashCommand, true)

        val bashComment = doc.addStyle("bashComment", code)
        StyleConstants.setForeground(bashComment, JBColor(0x6A9955, 0x6A9955))
        StyleConstants.setItalic(bashComment, true)

        return CodeStyles(
            plain = base,
            code = code,
            jsonKey = jsonKey,
            jsonString = jsonString,
            jsonNumber = jsonNumber,
            jsonKeyword = jsonKeyword,
            bashCommand = bashCommand,
            bashComment = bashComment,
        )
    }

    private fun applyJsonHighlighting(doc: StyledDocument, code: String, offset: Int, styles: CodeStyles) {
        applyRegexStyle(doc, code, offset, Regex("\"(?:\\\\.|[^\"])*\"\\s*:"), styles.jsonKey)
        applyRegexStyle(doc, code, offset, Regex(":\\s*\"(?:\\\\.|[^\"])*\""), styles.jsonString)
        applyRegexStyle(doc, code, offset, Regex("\\b-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b"), styles.jsonNumber)
        applyRegexStyle(doc, code, offset, Regex("\\b(?:true|false|null)\\b"), styles.jsonKeyword)
    }

    private fun applyBashHighlighting(doc: StyledDocument, code: String, offset: Int, styles: CodeStyles) {
        applyRegexStyle(doc, code, offset, Regex("\\b(cd|ls|cat|echo|grep|rg|find|git|gradle|npm|pnpm|yarn|bun|./gradlew)\\b"), styles.bashCommand)
        applyRegexStyle(doc, code, offset, Regex("(?m)^\\s*#.*$"), styles.bashComment)
    }

    private fun applyRegexStyle(doc: StyledDocument, source: String, sourceOffset: Int, regex: Regex, style: Style) {
        regex.findAll(source).forEach { match ->
            doc.setCharacterAttributes(sourceOffset + match.range.first, match.value.length, style, false)
        }
    }

    private fun appendStyled(doc: StyledDocument, text: String, style: Style) {
        if (text.isEmpty()) return
        doc.insertString(doc.length, text, style)
    }

    // ══════════════════════════════════════════════════════════════════
    //  DATA CLASSES
    // ══════════════════════════════════════════════════════════════════

    private data class ParsedMarkers(
        val cleanedText: String,
        val markers: List<WriteDiffMarker>,
    )

    private data class WriteDiffMarker(
        val actionId: String,
        val path: String,
    )

    private data class ToolBlock(
        val title: String,
        val details: String,
    )
}

// ══════════════════════════════════════════════════════════════════════
//  ROUNDED PANEL utility
// ══════════════════════════════════════════════════════════════════════

private class RoundedPanel(
    private val fill: Color,
    private val arc: Int,
) : JPanel() {

    init {
        isOpaque = false
    }

    override fun paintComponent(graphics: Graphics) {
        val g2 = graphics.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = fill
        g2.fillRoundRect(0, 0, width, height, arc, arc)
        g2.dispose()
        super.paintComponent(graphics)
    }
}
