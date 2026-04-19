package com.example.ideaai.acp.ui

object AcpMarkdownParser {

    sealed interface Block {
        data class Paragraph(val inlines: List<Inline>) : Block
        data class Heading(val level: Int, val inlines: List<Inline>) : Block
        data class BlockQuote(val inlines: List<Inline>) : Block
        data class UnorderedList(val items: List<List<Inline>>) : Block
        data class OrderedList(val items: List<List<Inline>>) : Block
        data class CodeFence(val language: String?, val code: String) : Block
        data object HorizontalRule : Block
    }

    sealed interface Inline {
        data class Text(val text: String) : Inline
        data class Bold(val children: List<Inline>) : Inline
        data class Italic(val children: List<Inline>) : Inline
        data class Code(val code: String) : Inline
        data class Link(val label: List<Inline>, val url: String) : Inline
    }

    fun parse(markdown: String): List<Block> {
        if (markdown.isBlank()) return listOf(Block.Paragraph(listOf(Inline.Text(markdown))))
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val blocks = mutableListOf<Block>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isBlank()) {
                i++
                continue
            }

            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim().ifBlank { null }
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                if (i < lines.size && lines[i].trim().startsWith("```")) i++
                blocks += Block.CodeFence(lang, codeLines.joinToString("\n"))
                continue
            }

            if (isHorizontalRule(trimmed)) {
                blocks += Block.HorizontalRule
                i++
                continue
            }

            headingMatch(trimmed)?.let { (level, content) ->
                blocks += Block.Heading(level, parseInlines(content))
                i++
                return@let
            }?.also { continue }

            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                while (i < lines.size) {
                    val q = lines[i].trim()
                    if (!q.startsWith(">")) break
                    quoteLines += q.removePrefix(">").trimStart()
                    i++
                }
                blocks += Block.BlockQuote(parseInlines(quoteLines.joinToString(" ")))
                continue
            }

            if (isUnorderedItem(trimmed)) {
                val items = mutableListOf<List<Inline>>()
                while (i < lines.size) {
                    val li = lines[i].trim()
                    if (!isUnorderedItem(li)) break
                    items += parseInlines(li.drop(2).trimStart())
                    i++
                }
                blocks += Block.UnorderedList(items)
                continue
            }

            if (orderedItemContent(trimmed) != null) {
                val items = mutableListOf<List<Inline>>()
                while (i < lines.size) {
                    val li = lines[i].trim()
                    val content = orderedItemContent(li) ?: break
                    items += parseInlines(content)
                    i++
                }
                blocks += Block.OrderedList(items)
                continue
            }

            val paraLines = mutableListOf<String>()
            while (i < lines.size) {
                val p = lines[i]
                val pTrim = p.trim()
                if (pTrim.isBlank()) break
                if (pTrim.startsWith("```") || headingMatch(pTrim) != null || pTrim.startsWith(">") || isUnorderedItem(pTrim) ||
                    orderedItemContent(pTrim) != null || isHorizontalRule(pTrim)
                ) {
                    break
                }
                paraLines += p.trimEnd()
                i++
            }
            blocks += Block.Paragraph(parseInlines(paraLines.joinToString(" ")))
        }
        return blocks.ifEmpty { listOf(Block.Paragraph(listOf(Inline.Text(markdown)))) }
    }

    private fun parseInlines(text: String): List<Inline> {
        val out = mutableListOf<Inline>()
        var cursor = 0
        while (cursor < text.length) {
            val code = parseCode(text, cursor)
            if (code != null) {
                out += code.first
                cursor = code.second
                continue
            }
            val bold = parseDelimited(text, cursor, "**", "__") { inner -> Inline.Bold(parseInlines(inner)) }
            if (bold != null) {
                out += bold.first
                cursor = bold.second
                continue
            }
            val italic = parseDelimited(text, cursor, "*", "_") { inner -> Inline.Italic(parseInlines(inner)) }
            if (italic != null) {
                out += italic.first
                cursor = italic.second
                continue
            }
            val link = parseLink(text, cursor)
            if (link != null) {
                out += link.first
                cursor = link.second
                continue
            }

            val next = nextMarker(text, cursor)
            val chunk = text.substring(cursor, next)
            if (chunk.isNotEmpty()) out += Inline.Text(chunk)
            cursor = next
        }
        return out
    }

    private fun parseCode(text: String, cursor: Int): Pair<Inline, Int>? {
        if (text.getOrNull(cursor) != '`') return null
        val close = text.indexOf('`', startIndex = cursor + 1)
        if (close <= cursor + 1) return null
        return Inline.Code(text.substring(cursor + 1, close)) to (close + 1)
    }

    private fun parseDelimited(
        text: String,
        cursor: Int,
        firstDelimiter: String,
        secondDelimiter: String,
        factory: (String) -> Inline,
    ): Pair<Inline, Int>? {
        val delimiter = when {
            text.startsWith(firstDelimiter, cursor) -> firstDelimiter
            text.startsWith(secondDelimiter, cursor) -> secondDelimiter
            else -> return null
        }
        val close = text.indexOf(delimiter, startIndex = cursor + delimiter.length)
        if (close <= cursor + delimiter.length) return null
        return factory(text.substring(cursor + delimiter.length, close)) to (close + delimiter.length)
    }

    private fun parseLink(text: String, cursor: Int): Pair<Inline, Int>? {
        if (text.getOrNull(cursor) != '[') return null
        val labelEnd = text.indexOf(']', startIndex = cursor + 1)
        if (labelEnd <= cursor + 1) return null
        if (text.getOrNull(labelEnd + 1) != '(') return null
        val urlEnd = text.indexOf(')', startIndex = labelEnd + 2)
        if (urlEnd <= labelEnd + 2) return null
        val label = text.substring(cursor + 1, labelEnd)
        val url = text.substring(labelEnd + 2, urlEnd).trim()
        if (url.isBlank()) return null
        return Inline.Link(label = parseInlines(label), url = url) to (urlEnd + 1)
    }

    private fun nextMarker(text: String, cursor: Int): Int {
        var next = text.length
        listOf('`', '*', '_', '[').forEach { ch ->
            val idx = text.indexOf(ch, startIndex = cursor)
            if (idx >= 0 && idx < next) next = idx
        }
        return next
    }

    private fun headingMatch(line: String): Pair<Int, String>? {
        val match = Regex("^(#{1,6})\\s+(.+)$").find(line) ?: return null
        val level = match.groupValues[1].length
        val content = match.groupValues[2].trim()
        return level to content
    }

    private fun isUnorderedItem(line: String): Boolean {
        return line.startsWith("- ") || line.startsWith("* ")
    }

    private fun orderedItemContent(line: String): String? {
        val match = Regex("^\\d+\\.\\s+(.+)$").find(line) ?: return null
        return match.groupValues[1].trim()
    }

    private fun isHorizontalRule(line: String): Boolean {
        val t = line.replace(" ", "")
        return t == "---" || t == "***" || t == "___"
    }
}

