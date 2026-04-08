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
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.RenderingHints
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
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
import javax.swing.Timer
import javax.swing.UIManager
import javax.swing.JViewport
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.border.EmptyBorder
import javax.swing.border.LineBorder
import javax.swing.text.AbstractDocument
import javax.swing.text.BoxView
import javax.swing.text.ComponentView
import javax.swing.text.Element
import javax.swing.text.IconView
import javax.swing.text.LabelView
import javax.swing.text.ParagraphView
import javax.swing.text.StyledEditorKit
import javax.swing.text.Style
import javax.swing.text.StyleConstants
import javax.swing.text.StyleContext
import javax.swing.text.StyledDocument
import javax.swing.text.View
import javax.swing.text.ViewFactory

class AcpChatPanel(
    private val project: Project,
) : JPanel(BorderLayout(0, 10)), Disposable {

    private val session = project.service<AcpChatSessionService>()

    private val panelBackground = JBColor(0x1E1F26, 0x1E1F26)
    private val cardBackground = JBColor(0x242630, 0x242630)
    private val cardBorder = JBColor(0x363947, 0x363947)
    private val mutedText = JBColor(0x8E93A8, 0x8E93A8)
    private val labelFont = UIManager.getFont("Label.font")

    private val activityValueLabel = JLabel("Idle")
    private val taskTitleLabel = JLabel("Task: Workspace task ready")
    private val contextStatLabel = JLabel("Window: 256k")
    private val messagesStatLabel = JLabel("Messages: 0")
    private val spinnerFrames = listOf("|", "/", "-", "\\")
    private var spinnerFrameIndex = 0
    private var pendingAgentResponse: Boolean = false
    private var pendingSinceMs: Long? = null
    private val spinnerTimer = Timer(120) {
        spinnerFrameIndex += 1
        if (pendingAgentResponse) {
            SwingUtilities.invokeLater { render(autoscroll = false) }
        }
    }
    private val thinkingTimer = Timer(1000) {
        if (pendingAgentResponse) {
            SwingUtilities.invokeLater { render(autoscroll = false) }
        }
    }

    private val messagesContainer = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        border = EmptyBorder(JBUI.insets(6, 2, 10, 2))
    }

    private val input = JTextArea(4, 16).apply {
        lineWrap = true
        wrapStyleWord = true
        border = EmptyBorder(JBUI.insets(10, 12, 10, 12))
        background = JBColor(0x20222B, 0x20222B)
        foreground = JBColor(0xE5E9F0, 0xE5E9F0)
        caretColor = foreground
        font = (UIManager.getFont("TextArea.font") ?: labelFont).deriveFont(Font.PLAIN, 14f)
    }

    private val sendButton = JButton(AllIcons.Actions.Execute)
    private val stopButton = JButton(AllIcons.Actions.Suspend)
    private val clearButton = JButton(AllIcons.Actions.GC)
    private val closeSessionButton = JButton(AllIcons.Actions.Close)

    init {
        preferredSize = Dimension(420, 680)
        background = panelBackground
        border = EmptyBorder(JBUI.insets(10))

        add(buildHeaderOnly(), BorderLayout.NORTH)
        add(buildCenterArea(), BorderLayout.CENTER)
        add(buildComposerArea(), BorderLayout.SOUTH)

        sendButton.addActionListener { submit() }
        stopButton.addActionListener {
            session.cancelActiveRequest()
            setPendingResponse(false)
            sendButton.isEnabled = true
            stopButton.isEnabled = false
            activityValueLabel.text = "Stopped"
            refreshStats()
            render()
        }
        clearButton.addActionListener {
            session.clear()
            setPendingResponse(false)
            activityValueLabel.text = "Cleared"
            refreshStats()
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
                SwingUtilities.invokeLater {
                    render(autoscroll = false)
                }
            }
        })

        refreshStats()
        render()
    }

    private fun buildHeaderOnly(): JPanel =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            add(buildHeader(), BorderLayout.CENTER)
        }

    private fun buildHeader(): JPanel {
        val title = JLabel("Agent Console").apply {
            foreground = JBColor(0xF5F7FA, 0xF5F7FA)
            font = labelFont.deriveFont(Font.BOLD, 24f)
        }

        val modeChip = JLabel("LOCAL ACP", SwingConstants.CENTER).apply {
            foreground = JBColor(0xCBD2EA, 0xCBD2EA)
            background = JBColor(0x2D303D, 0x2D303D)
            border = EmptyBorder(JBUI.insets(4, 10, 4, 10))
            isOpaque = true
            font = labelFont.deriveFont(Font.BOLD, 11f)
        }

        val left = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(title, BorderLayout.CENTER)
        }

        closeSessionButton.apply {
            toolTipText = "Close ACP session"
            preferredSize = Dimension(30, 30)
            minimumSize = Dimension(30, 30)
            maximumSize = Dimension(30, 30)
            isFocusPainted = false
            border = BorderFactory.createEmptyBorder()
            background = JBColor(0x2D303D, 0x2D303D)
            foreground = JBColor(0xCBD2EA, 0xCBD2EA)
            addActionListener {
                session.closeSessionFully()
                setPendingResponse(false)
                sendButton.isEnabled = true
                stopButton.isEnabled = false
                activityValueLabel.text = "Session closed"
                refreshStats()
                render()
            }
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            add(left, BorderLayout.WEST)
            add(
                JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
                    isOpaque = false
                    add(modeChip)
                    add(closeSessionButton)
                },
                BorderLayout.EAST,
            )
        }
    }

    private fun buildTaskCard(): JPanel {
        // TODO: hidden from UI for now. Keep implementation for future redesign.
        taskTitleLabel.apply {
            foreground = JBColor(0xEEF2F8, 0xEEF2F8)
            font = labelFont.deriveFont(Font.BOLD, 16f)
        }

        messagesStatLabel.apply {
            foreground = mutedText
            font = labelFont.deriveFont(Font.PLAIN, 12f)
        }

        contextStatLabel.apply {
            foreground = mutedText
            font = labelFont.deriveFont(Font.PLAIN, 12f)
        }

        val progressTrack = RoundedPanel(JBColor(0x3A3D4B, 0x3A3D4B), 6).apply {
            preferredSize = Dimension(200, 8)
            layout = BorderLayout()
            border = EmptyBorder(0, 0, 0, 0)
            add(RoundedPanel(JBColor(0x7983A4, 0x7983A4), 6).apply {
                preferredSize = Dimension(86, 8)
            }, BorderLayout.WEST)
        }

        val topRow = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(taskTitleLabel, BorderLayout.CENTER)
            add(JLabel("...").apply { foreground = mutedText }, BorderLayout.EAST)
        }

        val statRow = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(messagesStatLabel, BorderLayout.WEST)
            add(contextStatLabel, BorderLayout.EAST)
        }

        return RoundedPanel(cardBackground, 12).apply {
            layout = BorderLayout(0, 8)
            border = LineBorder(cardBorder, 1, true)
            add(JPanel(BorderLayout(0, 8)).apply {
                isOpaque = false
                border = EmptyBorder(JBUI.insets(10, 12, 10, 12))
                add(topRow, BorderLayout.NORTH)
                add(progressTrack, BorderLayout.CENTER)
                add(statRow, BorderLayout.SOUTH)
            }, BorderLayout.CENTER)
        }
    }

    private fun buildCenterArea(): JPanel {
        val messagesScroll = JScrollPane(messagesContainer).apply {
            border = BorderFactory.createEmptyBorder()
            isOpaque = false
            viewport.isOpaque = false
            verticalScrollBar.unitIncrement = 18
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        }

        val messagesCard = RoundedPanel(cardBackground, 14).apply {
            layout = BorderLayout()
            border = LineBorder(cardBorder, 1, true)
            add(messagesScroll, BorderLayout.CENTER)
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            // TODO: bring back activity strip once we redesign it.
            add(messagesCard, BorderLayout.CENTER)
        }
    }

    private fun buildActivityCard(): JPanel {
        // TODO: hidden from UI for now. Keep implementation for future redesign.
        val label = JLabel("Timeline").apply {
            foreground = JBColor(0xD3D9E2, 0xD3D9E2)
            font = labelFont.deriveFont(Font.BOLD, 13f)
        }

        activityValueLabel.apply {
            foreground = mutedText
            font = labelFont.deriveFont(Font.PLAIN, 13f)
        }

        return RoundedPanel(cardBackground, 10).apply {
            layout = BorderLayout()
            border = LineBorder(cardBorder, 1, true)
            add(JPanel(BorderLayout()).apply {
                isOpaque = false
                border = EmptyBorder(JBUI.insets(8, 12, 8, 12))
                add(label, BorderLayout.WEST)
                add(activityValueLabel, BorderLayout.EAST)
            }, BorderLayout.CENTER)
        }
    }

    private fun buildComposerArea(): JPanel {
        styleSendButton()
        styleStopButton()
        styleClearButton()

        val modeChip = JLabel("Chat").apply {
            foreground = JBColor(0xE3E9F3, 0xE3E9F3)
            background = JBColor(0x2C2F3B, 0x2C2F3B)
            border = EmptyBorder(JBUI.insets(4, 10, 4, 10))
            isOpaque = true
            font = labelFont.deriveFont(Font.BOLD, 12f)
        }

        val inputWrap = RoundedPanel(JBColor(0x20222B, 0x20222B), 10).apply {
            layout = BorderLayout()
            border = LineBorder(JBColor(0x3C4450, 0x3C4450), 1, true)
            add(input, BorderLayout.CENTER)
        }

        val actions = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
            isOpaque = false
            add(clearButton)
            add(stopButton)
            add(sendButton)
        }

        val topRow = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(modeChip, BorderLayout.WEST)
            add(
                JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
                    isOpaque = false
                    add(JLabel("Runner: ACP").apply {
                        foreground = mutedText
                        font = labelFont.deriveFont(Font.PLAIN, 12f)
                    })
                },
                BorderLayout.EAST,
            )
        }

        val hint = JLabel("@ for context, / for commands, Shift+Enter for newline").apply {
            foreground = mutedText
            font = labelFont.deriveFont(Font.PLAIN, 12f)
        }

        val footer = JPanel(BorderLayout(8, 0)).apply {
            isOpaque = false
            border = EmptyBorder(JBUI.insetsTop(6))
            add(hint, BorderLayout.WEST)
            add(actions, BorderLayout.EAST)
        }

        return RoundedPanel(cardBackground, 12).apply {
            layout = BorderLayout(0, 8)
            border = LineBorder(cardBorder, 1, true)
            add(JPanel(BorderLayout(0, 8)).apply {
                isOpaque = false
                border = EmptyBorder(JBUI.insets(10, 10, 10, 10))
                add(topRow, BorderLayout.NORTH)
                add(inputWrap, BorderLayout.CENTER)
                add(footer, BorderLayout.SOUTH)
            }, BorderLayout.CENTER)
        }
    }

    private fun styleSendButton() {
        sendButton.apply {
            toolTipText = "Send"
            preferredSize = Dimension(34, 34)
            minimumSize = Dimension(34, 34)
            maximumSize = Dimension(34, 34)
            background = JBColor(0x3A455E, 0x3A455E)
            foreground = JBColor(0xF8FBFF, 0xF8FBFF)
            isFocusPainted = false
            border = BorderFactory.createEmptyBorder()
        }
    }

    private fun styleStopButton() {
        stopButton.apply {
            toolTipText = "Stop request"
            preferredSize = Dimension(34, 34)
            minimumSize = Dimension(34, 34)
            maximumSize = Dimension(34, 34)
            background = JBColor(0x5A2A2A, 0x5A2A2A)
            foreground = JBColor(0xFFE6E6, 0xFFE6E6)
            isFocusPainted = false
            border = BorderFactory.createEmptyBorder()
            isEnabled = false
        }
    }

    private fun styleClearButton() {
        clearButton.apply {
            toolTipText = "Clear chat"
            preferredSize = Dimension(34, 34)
            minimumSize = Dimension(34, 34)
            maximumSize = Dimension(34, 34)
            background = JBColor(0x2A2D38, 0x2A2D38)
            foreground = JBColor(0xDBE2EC, 0xDBE2EC)
            isFocusPainted = false
            border = BorderFactory.createEmptyBorder()
        }
    }

    private fun submit() {
        val text = input.text.trim()
        if (text.isBlank()) return

        input.text = ""
        activityValueLabel.text = "Thinking"
        taskTitleLabel.text = "Task: ${text.take(54)}${if (text.length > 54) "..." else ""}"
        sendButton.isEnabled = false
        stopButton.isEnabled = true
        setPendingResponse(true)

        session.submitPromptAsync(
            prompt = text,
            onUpdate = {
                SwingUtilities.invokeLater {
                    if (hasAgentOrToolAfterLastUser()) {
                        setPendingResponse(false)
                    }
                    refreshStats()
                    render()
                }
            },
            onComplete = {
                SwingUtilities.invokeLater {
                    activityValueLabel.text = "Idle"
                    setPendingResponse(false)
                    refreshStats()
                    render()
                    sendButton.isEnabled = true
                    stopButton.isEnabled = false
                }
            },
        )
    }

    private fun refreshStats() {
        val messages = session.getMessages()
        messagesStatLabel.text = "Messages: ${messages.size}"
    }

    private fun setPendingResponse(active: Boolean) {
        if (active) {
            if (pendingSinceMs == null) {
                pendingSinceMs = System.currentTimeMillis()
            }
            pendingAgentResponse = true
            if (!thinkingTimer.isRunning) {
                thinkingTimer.start()
            }
            if (!spinnerTimer.isRunning) {
                spinnerTimer.start()
            }
            messagesContainer.repaint()
        } else {
            thinkingTimer.stop()
            spinnerTimer.stop()
            pendingSinceMs = null
            pendingAgentResponse = false
            messagesContainer.repaint()
        }
    }

    private fun render(autoscroll: Boolean = true) {
        messagesContainer.removeAll()

        session.getMessages().forEach { message ->
            messagesContainer.add(createMessageBlock(message.role, message.text, message.timestampMs))
            messagesContainer.add(Box.createVerticalStrut(8))
        }
        if (pendingAgentResponse) {
            messagesContainer.add(createPendingMessageBlock())
            messagesContainer.add(Box.createVerticalStrut(8))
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

    private fun createMessageBlock(role: ChatRole, text: String, timestampMs: Long): JPanel {
        val toolBlocks = parseToolBlocks(text)
        val parsed = parseWriteDiffMarkers(text)

        val roleLabel = JLabel(
            when (role) {
                ChatRole.USER -> "You"
                ChatRole.ASSISTANT -> "Agent"
                ChatRole.TOOL -> "Tool call"
                ChatRole.DEBUG -> "Debug"
                ChatRole.SYSTEM -> "System"
            }
        ).apply {
            foreground = when (role) {
                ChatRole.USER -> JBColor(0xCFD9FF, 0xCFD9FF)
                ChatRole.ASSISTANT -> JBColor(0xD1E5D8, 0xD1E5D8)
                ChatRole.TOOL -> JBColor(0xFFDFA8, 0xFFDFA8)
                ChatRole.DEBUG -> JBColor(0x8ED8FF, 0x8ED8FF)
                ChatRole.SYSTEM -> JBColor(0xE0D8BE, 0xE0D8BE)
            }
            font = labelFont.deriveFont(Font.BOLD, 12f)
        }

        val timeLabel = JLabel(formatTime(timestampMs)).apply {
            foreground = mutedText
            font = labelFont.deriveFont(Font.PLAIN, 11f)
        }
        if (role == ChatRole.TOOL || role == ChatRole.DEBUG) {
            timeLabel.text = formatPreciseTime(timestampMs)
        }

        val debugBlocks = parseDebugBlocks(text)
        val contentText = stripDebugBlockMarkers(stripToolBlockMarkers(parsed.cleanedText))
        val textArea = JTextArea(contentText).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = false
            font = (UIManager.getFont("TextArea.font") ?: labelFont).deriveFont(Font.PLAIN, if (role == ChatRole.DEBUG) 12f else 14f)
            border = EmptyBorder(JBUI.insets(10, 12, 10, 12))
            foreground = JBColor(0xE8EDF4, 0xE8EDF4)
            background = when (role) {
                ChatRole.USER -> JBColor(0x313B4F, 0x313B4F)
                ChatRole.ASSISTANT -> JBColor(0x2D3733, 0x2D3733)
                ChatRole.TOOL -> JBColor(0x3B3325, 0x3B3325)
                ChatRole.DEBUG -> JBColor(0x1F3142, 0x1F3142)
                ChatRole.SYSTEM -> JBColor(0x3B3831, 0x3B3831)
            }
        }

        val bubbleBody = JPanel(BorderLayout()).apply {
            isOpaque = false
            if (contentText.isNotBlank()) {
                add(textArea, BorderLayout.CENTER)
            }
            if (toolBlocks.isNotEmpty()) {
                val toolPanel = JPanel().apply {
                    layout = BoxLayout(this, BoxLayout.Y_AXIS)
                    isOpaque = false
                    border = EmptyBorder(JBUI.insets(8, 10, 8, 10))
                }
                toolBlocks.forEach { block ->
                    if (block.title.startsWith("Read ") && !isDebugToolEventsEnabled()) {
                        val rawPath = extractPathFromToolDetails(block.details)
                        val displayName = block.title
                        val openButton = JButton(displayName).apply {
                            horizontalAlignment = SwingConstants.LEFT
                            isFocusPainted = false
                            isContentAreaFilled = false
                            border = EmptyBorder(0, 0, 0, 0)
                            foreground = JBColor(0x9EC7FF, 0x9EC7FF)
                            icon = AllIcons.FileTypes.Any_type
                            toolTipText = rawPath ?: "Open file"
                            addActionListener {
                                rawPath?.let { openFileInEditor(it) }
                            }
                        }
                        toolPanel.add(openButton)
                        toolPanel.add(Box.createVerticalStrut(6))
                        return@forEach
                    }

                    val detailsArea = createFormattedDetailsPane(
                        details = block.details,
                        textColor = JBColor(0xD6D8E4, 0xD6D8E4),
                    )
                    val detailsScroll = createDetailsScrollPane(detailsArea).apply {
                        border = EmptyBorder(JBUI.insetsTop(6))
                        isVisible = false
                    }

                    val titleButton = JButton(block.title).apply {
                        icon = AllIcons.General.ArrowRight
                        horizontalAlignment = SwingConstants.LEFT
                        isFocusPainted = false
                        isContentAreaFilled = false
                        border = EmptyBorder(0, 0, 0, 0)
                        foreground = JBColor(0xFFDFA8, 0xFFDFA8)
                        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
                        addActionListener {
                            detailsScroll.isVisible = !detailsScroll.isVisible
                            icon = if (detailsScroll.isVisible) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
                            toolPanel.revalidate()
                            toolPanel.repaint()
                            messagesContainer.revalidate()
                            messagesContainer.repaint()
                        }
                    }

                    toolPanel.add(titleButton)
                    toolPanel.add(detailsScroll)
                    toolPanel.add(Box.createVerticalStrut(6))
                }
                add(toolPanel, BorderLayout.NORTH)
            }
            if (debugBlocks.isNotEmpty()) {
                val debugPanel = JPanel().apply {
                    layout = BoxLayout(this, BoxLayout.Y_AXIS)
                    isOpaque = false
                    border = EmptyBorder(JBUI.insets(8, 10, 8, 10))
                }
                debugBlocks.forEach { block ->
                    val detailsArea = createFormattedDetailsPane(
                        details = block.details,
                        textColor = JBColor(0xCBE8FF, 0xCBE8FF),
                    )
                    val detailsScroll = createDetailsScrollPane(detailsArea).apply {
                        border = EmptyBorder(JBUI.insetsTop(6))
                        isVisible = false
                    }
                    val titleButton = JButton(block.title).apply {
                        icon = AllIcons.General.ArrowRight
                        horizontalAlignment = SwingConstants.LEFT
                        isFocusPainted = false
                        isContentAreaFilled = false
                        border = EmptyBorder(0, 0, 0, 0)
                        foreground = JBColor(0x8ED8FF, 0x8ED8FF)
                        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
                        addActionListener {
                            detailsScroll.isVisible = !detailsScroll.isVisible
                            icon = if (detailsScroll.isVisible) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
                            debugPanel.revalidate()
                            debugPanel.repaint()
                            messagesContainer.revalidate()
                            messagesContainer.repaint()
                        }
                    }
                    debugPanel.add(titleButton)
                    debugPanel.add(detailsScroll)
                    debugPanel.add(Box.createVerticalStrut(6))
                }
                add(debugPanel, BorderLayout.NORTH)
            }
            if (parsed.markers.isNotEmpty()) {
                val actions = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                    isOpaque = false
                    border = EmptyBorder(JBUI.insets(8, 10, 8, 10))
                }
                val actionService = project.service<AcpToolActionService>()
                parsed.markers.forEach { marker ->
                    val button = JButton("Open diff: ${marker.path}").apply {
                        icon = AllIcons.Actions.Diff
                        isFocusPainted = false
                        border = EmptyBorder(JBUI.insets(4, 8, 4, 8))
                        addActionListener {
                            actionService.openWriteDiff(marker.actionId)
                        }
                    }
                    actions.add(button)
                }
                add(actions, BorderLayout.SOUTH)
            }
        }

        val bubble = RoundedPanel(textArea.background, 16).apply {
            layout = BorderLayout()
            border = LineBorder(cardBorder, 1, true)
            add(bubbleBody, BorderLayout.CENTER)
            minimumSize = Dimension(120, 42)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }

        val header = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(roleLabel, BorderLayout.WEST)
            add(timeLabel, BorderLayout.EAST)
            border = EmptyBorder(JBUI.insetsBottom(4))
        }

        val content = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(header, BorderLayout.NORTH)
            add(bubble, BorderLayout.CENTER)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }

        val wrapper = JPanel(BorderLayout()).apply {
            isOpaque = false
            border = EmptyBorder(JBUI.insets(0, 2, 0, 2))
            add(content, BorderLayout.CENTER)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }
        if (role == ChatRole.TOOL || role == ChatRole.DEBUG) {
            wrapper.border = BorderFactory.createCompoundBorder(
                BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(
                        1,
                        0,
                        0,
                        0,
                        if (role == ChatRole.DEBUG) JBColor(0x2E516B, 0x2E516B) else JBColor(0x404456, 0x404456),
                    ),
                    EmptyBorder(JBUI.insetsTop(8)),
                ),
                EmptyBorder(JBUI.insets(0, 2, 0, 2)),
            )
        }
        return wrapper
    }

    private fun createPendingMessageBlock(): JPanel {
        val startedAt = pendingSinceMs ?: System.currentTimeMillis()
        val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
        val minutes = elapsedSec / 60
        val seconds = elapsedSec % 60
        val frame = spinnerFrames[spinnerFrameIndex % spinnerFrames.size]

        val roleLabel = JLabel("Agent").apply {
            foreground = JBColor(0xD1E5D8, 0xD1E5D8)
            font = labelFont.deriveFont(Font.BOLD, 12f)
        }
        val timeLabel = JLabel("Thinking %02d:%02d".format(minutes, seconds)).apply {
            foreground = mutedText
            font = labelFont.deriveFont(Font.PLAIN, 11f)
        }

        val body = JTextArea("$frame Thinking...").apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            font = (UIManager.getFont("TextArea.font") ?: labelFont).deriveFont(Font.PLAIN, 14f)
            border = EmptyBorder(JBUI.insets(10, 12, 10, 12))
            foreground = JBColor(0xE8EDF4, 0xE8EDF4)
            background = JBColor(0x2D3733, 0x2D3733)
        }

        val bubble = RoundedPanel(body.background, 16).apply {
            layout = BorderLayout()
            border = LineBorder(cardBorder, 1, true)
            add(body, BorderLayout.CENTER)
            minimumSize = Dimension(120, 42)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }

        val header = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(roleLabel, BorderLayout.WEST)
            add(timeLabel, BorderLayout.EAST)
            border = EmptyBorder(JBUI.insetsBottom(4))
        }

        val content = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(header, BorderLayout.NORTH)
            add(bubble, BorderLayout.CENTER)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            border = EmptyBorder(JBUI.insets(0, 2, 0, 2))
            add(content, BorderLayout.CENTER)
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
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

    private fun formatTime(timestampMs: Long): String {
        val formatter = DateTimeFormatter.ofPattern("HH:mm")
        return formatter.format(
            Instant.ofEpochMilli(timestampMs)
                .atZone(ZoneId.systemDefault())
                .toLocalTime(),
        )
    }

    private fun formatPreciseTime(timestampMs: Long): String {
        val formatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        return formatter.format(
            Instant.ofEpochMilli(timestampMs)
                .atZone(ZoneId.systemDefault())
                .toLocalTime(),
        )
    }

    private fun stripToolBlockMarkers(text: String): String {
        return Regex("\\[\\[ACP_TOOL_BLOCK\\|[^|]+\\|[^\\]]+]]").replace(text, "").trim()
    }

    private fun stripDebugBlockMarkers(text: String): String {
        return Regex("\\[\\[ACP_DEBUG_BLOCK\\|[^|]+\\|[^\\]]+]]").replace(text, "").trim()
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
            val actionId = match.groupValues[2]
            val path = match.groupValues[3]
            markers += WriteDiffMarker(actionId = actionId, path = path)
            ""
        }
        cleaned = patternLegacy.replace(cleaned) { match ->
            val actionId = match.groupValues[1]
            val path = match.groupValues[2]
            markers += WriteDiffMarker(actionId = actionId, path = path)
            ""
        }.trim()
        return ParsedMarkers(cleanedText = cleaned, markers = markers)
    }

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

    private fun extractPathFromToolDetails(details: String): String? {
        val prefix = "path:"
        return details.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith(prefix) }
            ?.removePrefix(prefix)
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

    private fun createFormattedDetailsPane(details: String, textColor: Color): JTextPane {
        val pane = JTextPane().apply {
            isEditable = false
            isOpaque = false
            foreground = textColor
            font = (UIManager.getFont("TextArea.font") ?: labelFont).deriveFont(Font.PLAIN, 12f)
        }
        val doc = pane.styledDocument
        val styles = createStyles(doc, textColor)

        val normalized = ensureFencedJsonBlocks(details)
        val codeBlock = Regex("```(\\w+)?\\n([\\s\\S]*?)\\n```")
        var index = 0
        codeBlock.findAll(normalized).forEach { match ->
            val plain = normalized.substring(index, match.range.first)
            appendStyled(doc, plain, styles.plain)

            val lang = match.groupValues[1].trim().lowercase()
            val code = match.groupValues[2]
            appendCodeBlock(doc, code, lang, styles)

            index = match.range.last + 1
        }
        appendStyled(doc, normalized.substring(index), styles.plain)
        return pane
    }

    private fun createDetailsScrollPane(content: JTextPane): JScrollPane {
        return JScrollPane(content).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = BorderFactory.createEmptyBorder()
            verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED
            preferredSize = Dimension(10, 180)
            minimumSize = Dimension(10, 120)
            maximumSize = Dimension(Int.MAX_VALUE, 240)
        }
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

    private fun appendCodeBlock(doc: StyledDocument, code: String, lang: String, styles: DetailStyles) {
        val start = doc.length
        appendStyled(doc, code + "\n", styles.code)
        val end = doc.length

        if (lang == "json") {
            applyRegexStyle(doc, code, start, Regex("\"(?:\\\\.|[^\"])*\"\\s*:"), styles.jsonKey)
            applyRegexStyle(doc, code, start, Regex("\"(?:\\\\.|[^\"])*\""), styles.jsonString)
            applyRegexStyle(doc, code, start, Regex("\\b-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b"), styles.jsonNumber)
            applyRegexStyle(doc, code, start, Regex("\\b(?:true|false|null)\\b"), styles.jsonKeyword)
        } else if (lang == "bash" || lang == "sh" || lang == "shell") {
            applyRegexStyle(doc, code, start, Regex("\\b(cd|ls|cat|echo|grep|rg|find|git|gradle|./gradlew|npm|pnpm|yarn|bun)\\b"), styles.bashCommand)
            applyRegexStyle(doc, code, start, Regex("(?m)^\\s*#.*$"), styles.bashComment)
        }

        // Keep monospaced block compact and bounded.
        if (end > start && doc.getText(end - 1, 1) != "\n") {
            appendStyled(doc, "\n", styles.code)
        }
    }

    private fun applyRegexStyle(doc: StyledDocument, source: String, sourceOffset: Int, regex: Regex, style: Style) {
        regex.findAll(source).forEach { match ->
            val start = sourceOffset + match.range.first
            val length = match.value.length
            doc.setCharacterAttributes(start, length, style, false)
        }
    }

    private fun appendStyled(doc: StyledDocument, text: String, style: Style) {
        if (text.isEmpty()) return
        doc.insertString(doc.length, text, style)
    }

    private data class DetailStyles(
        val plain: Style,
        val code: Style,
        val jsonKey: Style,
        val jsonString: Style,
        val jsonNumber: Style,
        val jsonKeyword: Style,
        val bashCommand: Style,
        val bashComment: Style,
    )

    private fun createStyles(doc: StyledDocument, textColor: Color): DetailStyles {
        val context = StyleContext.getDefaultStyleContext()
        val base = doc.addStyle("plain", context.getStyle(StyleContext.DEFAULT_STYLE))
        StyleConstants.setForeground(base, textColor)
        StyleConstants.setFontFamily(base, "JetBrains Mono")
        StyleConstants.setFontSize(base, 12)

        val code = doc.addStyle("code", base)
        StyleConstants.setBackground(code, JBColor(0x1B2230, 0x1B2230))
        StyleConstants.setForeground(code, JBColor(0xD9E6FF, 0xD9E6FF))

        val jsonKey = doc.addStyle("jsonKey", code)
        StyleConstants.setForeground(jsonKey, JBColor(0x8ED8FF, 0x8ED8FF))
        StyleConstants.setBold(jsonKey, true)

        val jsonString = doc.addStyle("jsonString", code)
        StyleConstants.setForeground(jsonString, JBColor(0xA6E3A1, 0xA6E3A1))

        val jsonNumber = doc.addStyle("jsonNumber", code)
        StyleConstants.setForeground(jsonNumber, JBColor(0xF9E2AF, 0xF9E2AF))

        val jsonKeyword = doc.addStyle("jsonKeyword", code)
        StyleConstants.setForeground(jsonKeyword, JBColor(0xF38BA8, 0xF38BA8))
        StyleConstants.setBold(jsonKeyword, true)

        val bashCommand = doc.addStyle("bashCommand", code)
        StyleConstants.setForeground(bashCommand, JBColor(0x89B4FA, 0x89B4FA))
        StyleConstants.setBold(bashCommand, true)

        val bashComment = doc.addStyle("bashComment", code)
        StyleConstants.setForeground(bashComment, JBColor(0x7F849C, 0x7F849C))
        StyleConstants.setItalic(bashComment, true)

        return DetailStyles(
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
}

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
