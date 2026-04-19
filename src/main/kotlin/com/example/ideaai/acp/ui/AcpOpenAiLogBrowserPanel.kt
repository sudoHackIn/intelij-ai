package com.example.ideaai.acp.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.text.DecimalFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JTree
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

class AcpOpenAiLogBrowserPanel(
    private val project: Project,
) : JPanel(BorderLayout()), Disposable {

    private val pathField = JTextField(defaultPath())
    private val scanButton = JButton("Scan")
    private val refreshButton = JButton("Refresh")
    private val tailSpinner = JSpinner(SpinnerNumberModel(800, 100, 20000, 100))
    private val filterField = JTextField()
    private val autoRefresh = JCheckBox("Auto refresh (2s)")
    private val onlyModelEvents = JCheckBox("Model events")
    private val onlyContextEvents = JCheckBox("Context/skills")
    private val bucketBox = JComboBox(arrayOf("Hour", "Day"))
    private val periodHoursSpinner = JSpinner(SpinnerNumberModel(24, 1, 24 * 30, 1))
    private val statusLabel = JLabel("Ready")

    private val filesModel = DefaultListModel<LogFileEntry>()
    private val filesList = JList(filesModel)
    private val contentArea = JTextArea()
    private val insightsArea = JTextArea()
    private val jsonEventsModel = DefaultListModel<JsonLineEntry>()
    private val jsonEventsList = JList(jsonEventsModel)
    private val jsonTree = JTree(DefaultMutableTreeNode("Select JSON entry"))
    private val jsonPrettyArea = JTextArea()
    private val periodArea = JTextArea()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
    }
    private var discoveredFiles: List<Path> = emptyList()

    private val refreshTimer = Timer(2000) { refreshSelectedFile() }

    init {
        add(createToolbar(), BorderLayout.NORTH)
        add(createMainContent(), BorderLayout.CENTER)
        add(statusLabel, BorderLayout.SOUTH)
        wireActions()
        scanFiles()
    }

    override fun dispose() {
        refreshTimer.stop()
    }

    private fun createToolbar(): JComponent {
        val panel = JPanel(GridBagLayout())
        val c = GridBagConstraints().apply {
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(4, 4, 4, 4)
            gridy = 0
        }

        panel.add(JLabel("Path:"), c.withPos(0, 0.0))
        panel.add(pathField, c.withPos(1, 1.0))
        panel.add(scanButton, c.withPos(2, 0.0))
        panel.add(refreshButton, c.withPos(3, 0.0))
        panel.add(JLabel("Last lines:"), c.withPos(4, 0.0))
        panel.add(tailSpinner, c.withPos(5, 0.0))

        c.gridy = 1
        panel.add(JLabel("Filter:"), c.withPos(0, 0.0))
        panel.add(filterField, c.withPos(1, 1.0).apply { gridwidth = 3 })
        panel.add(onlyModelEvents, c.withPos(4, 0.0))
        panel.add(onlyContextEvents, c.withPos(5, 0.0))

        c.gridy = 2
        panel.add(autoRefresh, c.withPos(0, 0.0).apply { gridwidth = 2 })
        panel.add(JLabel("Bucket:"), c.withPos(2, 0.0))
        panel.add(bucketBox, c.withPos(3, 0.0))
        panel.add(JLabel("Window (hours):"), c.withPos(4, 0.0))
        panel.add(periodHoursSpinner, c.withPos(5, 0.0))

        panel.border = BorderFactory.createEmptyBorder(6, 6, 4, 6)
        return panel
    }

    private fun createMainContent(): JComponent {
        filesList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        filesList.visibleRowCount = 14
        filesList.fixedCellHeight = 22

        contentArea.isEditable = false
        contentArea.font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        contentArea.lineWrap = false
        contentArea.tabSize = 2

        insightsArea.isEditable = false
        insightsArea.font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        insightsArea.lineWrap = false
        insightsArea.tabSize = 2

        jsonEventsList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        jsonPrettyArea.isEditable = false
        jsonPrettyArea.font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        jsonPrettyArea.lineWrap = false
        jsonPrettyArea.tabSize = 2

        periodArea.isEditable = false
        periodArea.font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        periodArea.lineWrap = false
        periodArea.tabSize = 2

        val left = JScrollPane(filesList).apply {
            preferredSize = Dimension(300, 600)
            border = BorderFactory.createTitledBorder("Log files")
        }
        val tabs = JTabbedPane().apply {
            addTab(
                "Raw",
                JScrollPane(contentArea).apply { border = BorderFactory.createTitledBorder("Raw lines") },
            )
            addTab(
                "Insights",
                JScrollPane(insightsArea).apply { border = BorderFactory.createTitledBorder("Model + Context summary") },
            )
            addTab("JSON", createJsonTab())
            addTab("Periods", JScrollPane(periodArea).apply { border = BorderFactory.createTitledBorder("Grouped by period") })
        }
        return JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, tabs).apply {
            resizeWeight = 0.30
            dividerLocation = 330
        }
    }

    private fun wireActions() {
        scanButton.addActionListener { scanFiles() }
        refreshButton.addActionListener { refreshSelectedFile() }
        pathField.addActionListener { scanFiles() }

        filesList.addListSelectionListener {
            if (!it.valueIsAdjusting) {
                refreshSelectedFile()
            }
        }

        tailSpinner.addChangeListener { refreshSelectedFile() }
        onlyModelEvents.addActionListener { refreshSelectedFile() }
        onlyContextEvents.addActionListener { refreshSelectedFile() }
        filterField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = refreshSelectedFile()
            override fun removeUpdate(e: DocumentEvent?) = refreshSelectedFile()
            override fun changedUpdate(e: DocumentEvent?) = refreshSelectedFile()
        })
        autoRefresh.addActionListener {
            if (autoRefresh.isSelected) refreshTimer.start() else refreshTimer.stop()
        }
        bucketBox.addActionListener { refreshPeriodSummary() }
        periodHoursSpinner.addChangeListener { refreshPeriodSummary() }
        jsonEventsList.addListSelectionListener {
            if (!it.valueIsAdjusting) {
                renderSelectedJson()
            }
        }
    }

    private fun createJsonTab(): JComponent {
        val eventPane = JScrollPane(jsonEventsList).apply {
            preferredSize = Dimension(900, 180)
            border = BorderFactory.createTitledBorder("Parsed JSON events")
        }
        val treePane = JScrollPane(jsonTree).apply {
            border = BorderFactory.createTitledBorder("JSON tree (collapsible)")
        }
        val prettyPane = JScrollPane(jsonPrettyArea).apply {
            border = BorderFactory.createTitledBorder("Formatted JSON")
        }
        val bottom = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treePane, prettyPane).apply {
            resizeWeight = 0.48
            dividerLocation = 500
        }
        return JSplitPane(JSplitPane.VERTICAL_SPLIT, eventPane, bottom).apply {
            resizeWeight = 0.28
            dividerLocation = 210
        }
    }

    private fun scanFiles() {
        val target = pathField.text.trim().ifBlank { defaultPath() }
        val resolved = resolvePath(target)
        if (resolved == null) {
            filesModel.clear()
            statusLabel.text = "Invalid path: $target"
            return
        }

        val discovered = when {
            Files.isRegularFile(resolved) -> listOf(resolved)
            Files.isDirectory(resolved) -> discoverLogFiles(resolved)
            else -> emptyList()
        }
        discoveredFiles = discovered

        val previous = filesList.selectedValue?.path?.toString()
        filesModel.clear()
        discovered.forEach { filesModel.addElement(toEntry(it)) }

        if (filesModel.isEmpty) {
            contentArea.text = ""
            insightsArea.text = ""
            jsonEventsModel.clear()
            jsonPrettyArea.text = ""
            jsonTree.model = DefaultTreeModel(DefaultMutableTreeNode("No JSON entries"))
            periodArea.text = "No files to aggregate."
            statusLabel.text = "No log files found in: $resolved"
            return
        }

        val restoreIndex = (0 until filesModel.size()).firstOrNull { filesModel.getElementAt(it).path.toString() == previous } ?: 0
        filesList.selectedIndex = restoreIndex
        refreshPeriodSummary()
        statusLabel.text = "Found ${filesModel.size()} file(s) in: $resolved"
    }

    private fun refreshSelectedFile() {
        val entry = filesList.selectedValue ?: return
        val tailLines = (tailSpinner.value as? Int) ?: 800
        val filter = filterField.text.trim()
        val onlyModel = onlyModelEvents.isSelected
        val onlyContext = onlyContextEvents.isSelected

        if (!Files.exists(entry.path)) {
            contentArea.text = ""
            insightsArea.text = ""
            jsonEventsModel.clear()
            jsonPrettyArea.text = ""
            jsonTree.model = DefaultTreeModel(DefaultMutableTreeNode("File disappeared"))
            statusLabel.text = "File disappeared: ${entry.path}"
            return
        }

        val lines = readTailLines(entry.path, tailLines)
        val filtered = lines.filter { (_, text) ->
            if (filter.isNotBlank() && !text.contains(filter, ignoreCase = true)) return@filter false
            val lowered = text.lowercase()
            if (onlyModel && !looksLikeModelLine(lowered)) return@filter false
            if (onlyContext && !looksLikeContextLine(lowered)) return@filter false
            true
        }

        val rendered = buildString {
            filtered.forEach { (lineNo, text) ->
                append(lineNo.toString().padStart(7, ' '))
                append(" | ")
                append(text)
                append('\n')
            }
        }
        contentArea.text = rendered
        insightsArea.text = buildInsights(filtered)
        refreshJsonEvents(filtered)
        SwingUtilities.invokeLater { contentArea.caretPosition = contentArea.document.length }

        val filters = buildList {
            if (filter.isNotBlank()) add("text=\"$filter\"")
            if (onlyModel) add("model")
            if (onlyContext) add("context")
        }
        val filteredSuffix = if (filters.isEmpty()) "" else ", filters: ${filters.joinToString(", ")}"
        statusLabel.text = "Showing ${filtered.size} line(s) from ${entry.path.fileName}$filteredSuffix"
    }

    private fun refreshPeriodSummary() {
        if (discoveredFiles.isEmpty()) {
            periodArea.text = "No files loaded."
            return
        }
        val hours = (periodHoursSpinner.value as? Int) ?: 24
        val bucket = bucketBox.selectedItem?.toString() ?: "Hour"
        val cutoff = Instant.now().minusSeconds(hours.toLong() * 3600L)
        val zone = ZoneId.systemDefault()
        val formatter = if (bucket == "Day") {
            DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(zone)
        } else {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:00").withZone(zone)
        }

        val stats = linkedMapOf<String, PeriodStats>()
        var scannedLines = 0L
        var parsedLines = 0L

        discoveredFiles.forEach { file ->
            runCatching {
                Files.newBufferedReader(file).use { reader ->
                    while (true) {
                        val raw = reader.readLine() ?: break
                        scannedLines++
                        val parsed = parseJsonEvent(raw) ?: continue
                        val root = parsed as? JsonObject ?: continue
                        val ts = parseTimestamp(root) ?: continue
                        if (ts.isBefore(cutoff)) continue
                        parsedLines++

                        val key = formatter.format(ts)
                        val row = stats.getOrPut(key) { PeriodStats() }
                        row.events++
                        row.files.add(file.fileName.toString())
                        if (looksLikeModelLine(raw.lowercase())) row.modelEvents++
                        if (looksLikeContextLine(raw.lowercase())) row.contextEvents++

                        val uiEvent = (root["systemPayload"] as? JsonObject)?.get("uiEvent") as? JsonObject
                        if (uiEvent != null) {
                            row.inputTokens += getNumber(uiEvent, "input_token_count").toLongOrNull() ?: 0L
                            row.outputTokens += getNumber(uiEvent, "output_token_count").toLongOrNull() ?: 0L
                        }
                    }
                }
            }
        }

        if (stats.isEmpty()) {
            periodArea.text = "No events found in last $hours hour(s)."
            return
        }

        periodArea.text = buildString {
            appendLine("Bucket: $bucket | Window: last $hours hour(s)")
            appendLine("Files: ${discoveredFiles.size} | Lines scanned: $scannedLines | JSON lines in window: $parsedLines")
            appendLine()
            appendLine("period | events | model | context | input_tok | output_tok | files")
            appendLine("----------------------------------------------------------------------")
            stats.entries.sortedBy { it.key }.forEach { (k, row) ->
                appendLine(
                    "$k | ${row.events} | ${row.modelEvents} | ${row.contextEvents} | ${row.inputTokens} | ${row.outputTokens} | ${row.files.size}",
                )
            }
        }
    }

    private fun discoverLogFiles(root: Path): List<Path> {
        val result = mutableListOf<Path>()
        runCatching {
            Files.walk(root).use { stream ->
                stream
                    .filter { Files.isRegularFile(it) }
                    .filter { isCandidateLogFile(it) }
                    .forEach { result.add(it) }
            }
        }
        return result.sortedByDescending { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }
    }

    private fun readTailLines(file: Path, tailLines: Int): List<Pair<Long, String>> {
        val deque = ArrayDeque<Pair<Long, String>>(tailLines)
        var lineNo = 0L
        runCatching {
            Files.newBufferedReader(file).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    lineNo += 1
                    if (deque.size >= tailLines) {
                        deque.removeFirst()
                    }
                    deque.addLast(lineNo to line)
                }
            }
        }.onFailure {
            contentArea.text = "Failed to read file:\n${it.message ?: "unknown error"}"
        }
        return deque.toList()
    }

    private fun buildInsights(lines: List<Pair<Long, String>>): String {
        if (lines.isEmpty()) return "No lines to analyze."

        val summary = mutableListOf<String>()
        val contextHits = mutableListOf<String>()
        val modelHits = mutableListOf<String>()
        val unknown = mutableListOf<String>()

        lines.forEach { (lineNo, raw) ->
            val parsed = parseJsonEvent(raw)
            if (parsed == null) {
                if (looksLikeContextLine(raw.lowercase())) {
                    contextHits += "line $lineNo | ${clip(raw)}"
                } else {
                    unknown += "line $lineNo | ${clip(raw)}"
                }
                return@forEach
            }

            val root = parsed as? JsonObject ?: return@forEach
            val timestamp = getString(root, "timestamp").ifBlank { "n/a" }
            val type = getString(root, "type").ifBlank { "n/a" }
            val subtype = getString(root, "subtype").ifBlank { "-" }

            val uiEvent = (root["systemPayload"] as? JsonObject)?.get("uiEvent") as? JsonObject
            val eventName = uiEvent?.let { getString(it, "event.name") }.orEmpty()
            if (type == "system" && subtype == "ui_telemetry" && eventName.isNotBlank()) {
                val model = uiEvent?.let { getString(it, "model") }.orEmpty()
                val inTok = uiEvent?.let { getNumber(it, "input_token_count") }.orEmpty()
                val outTok = uiEvent?.let { getNumber(it, "output_token_count") }.orEmpty()
                val status = uiEvent?.let { getNumber(it, "status_code") }.orEmpty()
                modelHits += "line $lineNo | $timestamp | $eventName | model=$model status=$status in=$inTok out=$outTok"
            }

            val textParts = extractMessageTexts(parsed)
            textParts.forEach { text ->
                if (looksLikeContextLine(text.lowercase())) {
                    contextHits += "line $lineNo | $timestamp | ${clip(text)}"
                }
            }

            if (type in setOf("user", "assistant", "model")) {
                val preview = textParts.firstOrNull()?.let(::clip).orEmpty()
                if (preview.isNotBlank()) {
                    summary += "line $lineNo | $timestamp | $type | $preview"
                }
            } else if (type == "system" && subtype == "slash_command") {
                val payload = root["systemPayload"] as? JsonObject
                val cmd = payload?.let { getString(it, "rawCommand") }.orEmpty()
                if (cmd.isNotBlank()) {
                    summary += "line $lineNo | $timestamp | slash_command | $cmd"
                }
            } else if (type != "system" && type != "n/a") {
                unknown += "line $lineNo | $timestamp | $type | ${clip(raw)}"
            } else if (looksLikeContextLine(raw.lowercase())) {
                contextHits += "line $lineNo | $timestamp | ${clip(raw)}"
            }
        }

        return buildString {
            appendLine("== Conversation timeline ==")
            if (summary.isEmpty()) appendLine("No user/assistant/slash events found.")
            else summary.takeLast(80).forEach(::appendLine)

            appendLine()
            appendLine("== Model telemetry (API) ==")
            if (modelHits.isEmpty()) appendLine("No model telemetry events found in selected lines.")
            else modelHits.takeLast(80).forEach(::appendLine)

            appendLine()
            appendLine("== Context / Skills evidence ==")
            appendLine("Hint: look for 'Context from:' and paths like 'QWEN.md', '.qwen', 'AGENTS.md'.")
            if (contextHits.isEmpty()) appendLine("No explicit context/skills markers found.")
            else contextHits.takeLast(120).forEach(::appendLine)

            if (unknown.isNotEmpty()) {
                appendLine()
                appendLine("== Other events ==")
                unknown.takeLast(40).forEach(::appendLine)
            }
        }
    }

    private fun refreshJsonEvents(lines: List<Pair<Long, String>>) {
        val previous = jsonEventsList.selectedValue?.lineNo
        jsonEventsModel.clear()
        lines.forEach { (lineNo, raw) ->
            val parsed = parseJsonEvent(raw) ?: return@forEach
            val root = parsed as? JsonObject ?: return@forEach
            val ts = getString(root, "timestamp")
            val type = getString(root, "type")
            val subtype = getString(root, "subtype")
            val summary = buildJsonSummary(root)
            jsonEventsModel.addElement(
                JsonLineEntry(
                    lineNo = lineNo,
                    timestamp = ts.ifBlank { "n/a" },
                    type = type.ifBlank { "n/a" },
                    subtype = subtype.ifBlank { "-" },
                    summary = summary,
                    element = parsed,
                ),
            )
        }
        if (jsonEventsModel.isEmpty) {
            jsonPrettyArea.text = "No JSON events for current filter."
            jsonTree.model = DefaultTreeModel(DefaultMutableTreeNode("No JSON entries"))
            return
        }
        val restore = (0 until jsonEventsModel.size()).firstOrNull { jsonEventsModel.getElementAt(it).lineNo == previous } ?: 0
        jsonEventsList.selectedIndex = restore
        renderSelectedJson()
    }

    private fun renderSelectedJson() {
        val entry = jsonEventsList.selectedValue ?: return
        jsonPrettyArea.text = json.encodeToString(JsonElement.serializer(), entry.element)
        val rootNode = toTreeNode("root", entry.element)
        jsonTree.model = DefaultTreeModel(rootNode)
        for (idx in 0 until minOf(jsonTree.rowCount, 14)) {
            jsonTree.expandRow(idx)
        }
    }

    private fun buildJsonSummary(root: JsonObject): String {
        val event = ((root["systemPayload"] as? JsonObject)?.get("uiEvent") as? JsonObject)?.let { getString(it, "event.name") }.orEmpty()
        if (event.isNotBlank()) return event
        val cmd = ((root["systemPayload"] as? JsonObject)?.let { getString(it, "rawCommand") }).orEmpty()
        if (cmd.isNotBlank()) return cmd
        val first = extractMessageTexts(root).firstOrNull().orEmpty()
        if (first.isNotBlank()) return clip(first, maxLen = 90)
        return "json_event"
    }

    private fun parseJsonEvent(raw: String): JsonElement? {
        val text = raw.trim()
        if (!text.startsWith("{")) return null
        return runCatching { json.parseToJsonElement(text) }.getOrNull()
    }

    private fun extractMessageTexts(element: JsonElement): List<String> {
        val result = mutableListOf<String>()
        collectTextFields(element, result)
        return result
    }

    private fun collectTextFields(element: JsonElement, sink: MutableList<String>) {
        when (element) {
            is JsonObject -> {
                element.forEach { (k, v) ->
                    if (k == "text" && v is JsonPrimitive && v.isString) {
                        val value = v.content
                        if (value.isNotBlank()) sink += value
                    }
                    collectTextFields(v, sink)
                }
            }
            is JsonArray -> element.forEach { collectTextFields(it, sink) }
            is JsonPrimitive -> Unit
        }
    }

    private fun getString(obj: JsonObject, key: String): String {
        val value = obj[key] as? JsonPrimitive ?: return ""
        return value.content
    }

    private fun getNumber(obj: JsonObject, key: String): String {
        val value = obj[key] as? JsonPrimitive ?: return ""
        return value.content
    }

    private fun parseTimestamp(obj: JsonObject): Instant? {
        val raw = getString(obj, "timestamp")
        if (raw.isBlank()) return null
        return runCatching { Instant.parse(raw) }.getOrNull()
    }

    private fun toTreeNode(name: String, element: JsonElement): DefaultMutableTreeNode {
        return when (element) {
            is JsonObject -> {
                val node = DefaultMutableTreeNode("$name {object}")
                element.entries.forEach { (k, v) -> node.add(toTreeNode(k, v)) }
                node
            }
            is JsonArray -> {
                val node = DefaultMutableTreeNode("$name [array:${element.size}]")
                element.forEachIndexed { idx, child -> node.add(toTreeNode("[$idx]", child)) }
                node
            }
            is JsonPrimitive -> {
                val value = if (element.isString) "\"${element.content}\"" else element.content
                DefaultMutableTreeNode("$name: $value")
            }
        }
    }

    private fun looksLikeModelLine(lowered: String): Boolean {
        return lowered.contains("qwen-code.api_response") ||
            lowered.contains("qwen-code.api_error") ||
            lowered.contains("\"usagemetadata\"") ||
            lowered.contains("\"input_token_count\"") ||
            lowered.contains("\"output_token_count\"") ||
            lowered.contains("\"contextwindowsize\"") ||
            lowered.contains("\"model\"")
    }

    private fun looksLikeContextLine(lowered: String): Boolean {
        return lowered.contains("context from:") ||
            lowered.contains("qwen.md") ||
            lowered.contains(".qwen") ||
            lowered.contains("agents.md") ||
            lowered.contains("memory show") ||
            lowered.contains("output-language.md")
    }

    private fun clip(text: String, maxLen: Int = 220): String {
        val oneLine = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (oneLine.length <= maxLen) return oneLine
        return oneLine.take(maxLen) + "..."
    }

    private fun isCandidateLogFile(path: Path): Boolean {
        val name = path.fileName.toString().lowercase()
        if (name.endsWith(".jsonl") || name.endsWith(".ndjson") || name.endsWith(".log")) return true
        return "openai" in name || "qwen" in name || "logging" in name
    }

    private fun toEntry(path: Path): LogFileEntry {
        val size = runCatching { Files.size(path) }.getOrDefault(0L)
        val modified = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(0L)
        return LogFileEntry(path = path, sizeBytes = size, modifiedAtMs = modified)
    }

    private fun resolvePath(raw: String): Path? {
        val candidate = Paths.get(raw)
        if (candidate.isAbsolute) return candidate.normalize()
        val base = project.basePath ?: return candidate.normalize()
        return Paths.get(base).resolve(candidate).normalize()
    }

    private fun defaultPath(): String {
        val base = project.basePath ?: "."
        val qwen = Paths.get(base).resolve(".qwen")
        return if (Files.exists(qwen)) qwen.toString() else base
    }

    private fun GridBagConstraints.withPos(col: Int, wx: Double): GridBagConstraints {
        return GridBagConstraints().also {
            it.gridx = col
            it.gridy = gridy
            it.weightx = wx
            it.fill = fill
            it.insets = insets
        }
    }

    private data class LogFileEntry(
        val path: Path,
        val sizeBytes: Long,
        val modifiedAtMs: Long,
    ) {
        override fun toString(): String {
            val ts = if (modifiedAtMs > 0L) {
                DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(modifiedAtMs))
            } else {
                "n/a"
            }
            return "${path.fileName}  (${humanSize(sizeBytes)}, $ts)"
        }
    }

    private data class JsonLineEntry(
        val lineNo: Long,
        val timestamp: String,
        val type: String,
        val subtype: String,
        val summary: String,
        val element: JsonElement,
    ) {
        override fun toString(): String = "L$lineNo | $timestamp | $type/$subtype | $summary"
    }

    private data class PeriodStats(
        var events: Long = 0L,
        var modelEvents: Long = 0L,
        var contextEvents: Long = 0L,
        var inputTokens: Long = 0L,
        var outputTokens: Long = 0L,
        val files: MutableSet<String> = linkedSetOf(),
    )
}

private val SIZE_FORMAT = DecimalFormat("#,##0.#")

private fun humanSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var value = bytes.toDouble()
    var idx = -1
    while (value >= 1024.0 && idx < units.lastIndex) {
        value /= 1024.0
        idx++
    }
    return "${SIZE_FORMAT.format(value)} ${units[idx]}"
}
