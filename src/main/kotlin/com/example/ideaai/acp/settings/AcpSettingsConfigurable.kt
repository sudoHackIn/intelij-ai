package com.example.ideaai.acp.settings

import com.example.ideaai.acp.mcp.AcpMcpAvailability
import com.example.ideaai.acp.session.AcpChatSessionService
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.ProjectManager
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField

class AcpSettingsConfigurable : Configurable {
    private val nameField = JTextField()
    private val commandField = JTextField()
    private val argsField = JTextField()
    private val timeoutField = JTextField()
    private val enabledBox = JCheckBox("Enabled")
    private val debugToolEventsBox = JCheckBox("Debug tool events (show detailed tool_call/tool_update)")
    private val mcpStatusLabel = JLabel()

    override fun getDisplayName(): String = "ACP Runners"

    override fun createComponent(): JComponent {
        val panel = JPanel(GridBagLayout())
        val c = GridBagConstraints().apply {
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(4, 4, 4, 4)
            weightx = 1.0
            gridx = 0
            gridy = 0
        }

        panel.add(JLabel("Profile name:"), c.withCol(0, 0.0))
        panel.add(nameField, c.withCol(1, 1.0))

        panel.add(JLabel("Command:"), c.withRowCol(1, 0, 0.0))
        panel.add(commandField, c.withRowCol(1, 1, 1.0))

        panel.add(JLabel("Args:"), c.withRowCol(2, 0, 0.0))
        panel.add(argsField, c.withRowCol(2, 1, 1.0))
        panel.add(
            JLabel("Use {prompt} in args to pass prompt as CLI argument; otherwise prompt is sent to stdin."),
            c.withRowCol(3, 1, 1.0),
        )

        panel.add(JLabel("Timeout (sec):"), c.withRowCol(4, 0, 0.0))
        panel.add(timeoutField, c.withRowCol(4, 1, 1.0))

        panel.add(enabledBox, c.withRowCol(5, 1, 1.0))
        panel.add(debugToolEventsBox, c.withRowCol(6, 1, 1.0))
        panel.add(mcpStatusLabel, c.withRowCol(7, 1, 1.0))

        panel.add(JPanel(), c.withRowCol(8, 1, 1.0).apply { weighty = 1.0 })

        reset()
        return panel
    }

    override fun isModified(): Boolean {
        val state = AcpSettingsState.getInstance()
        val profile = state.getActiveProfile()

        return nameField.text != profile.name ||
            commandField.text != profile.command ||
            argsField.text != profile.args ||
            timeoutField.text != profile.timeoutSeconds.toString() ||
            enabledBox.isSelected != profile.enabled ||
            debugToolEventsBox.isSelected != profile.debugToolEvents
    }

    override fun apply() {
        val state = AcpSettingsState.getInstance()
        val profile = state.getActiveProfile()

        profile.name = nameField.text.trim().ifBlank { "Default" }
        profile.command = commandField.text.trim()
        profile.args = argsField.text.trim()
        profile.timeoutSeconds = timeoutField.text.toIntOrNull()?.coerceAtLeast(5) ?: 120
        profile.enabled = enabledBox.isSelected
        profile.debugToolEvents = debugToolEventsBox.isSelected

        state.activeProfileName = profile.name

        ProjectManager.getInstance().openProjects.forEach { project ->
            project.serviceIfCreated<AcpChatSessionService>()?.invalidateConnection()
        }
    }

    override fun reset() {
        val profile = AcpSettingsState.getInstance().getActiveProfile()
        nameField.text = profile.name
        commandField.text = profile.command
        argsField.text = profile.args
        timeoutField.text = profile.timeoutSeconds.toString()
        enabledBox.isSelected = profile.enabled
        debugToolEventsBox.isSelected = profile.debugToolEvents
        mcpStatusLabel.text = AcpMcpAvailability.statusText()
    }

    private fun GridBagConstraints.withCol(col: Int, wx: Double): GridBagConstraints =
        cloneConstraints().apply {
            gridx = col
            weightx = wx
        }

    private fun GridBagConstraints.withRowCol(row: Int, col: Int, wx: Double): GridBagConstraints =
        cloneConstraints().apply {
            gridy = row
            gridx = col
            weightx = wx
        }

    private fun GridBagConstraints.cloneConstraints(): GridBagConstraints = GridBagConstraints().also {
        it.fill = fill
        it.insets = insets
        it.anchor = anchor
        it.weightx = weightx
        it.weighty = weighty
        it.gridx = gridx
        it.gridy = gridy
        it.gridwidth = gridwidth
        it.gridheight = gridheight
        it.ipadx = ipadx
        it.ipady = ipady
    }
}
