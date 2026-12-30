package com.cysarnujon.chatcode.core

/** Blocos de Markdown que o app sabe desenhar. */
sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class ListItem(val text: String, val marker: String, val indent: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

object MarkdownParser {
    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private val bullet = Regex("^(\\s*)([-*+•])\\s+(.*)$")
    private val ordered = Regex("^(\\s*)(\\d{1,3}[.)])\\s+(.*)$")
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val tableSep = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun parse(markdown: String): List<MdBlock> {
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<MdBlock>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += MdBlock.Paragraph(para.toString().trim())
            para.setLength(0)
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flush()
                val fence = trimmed.take(3)
                val lang = trimmed.drop(3).trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(fence)) {
                    code.append(lines[i]).append('\n'); i++
                }
                out += MdBlock.Code(lang, code.toString().trimEnd('\n'))
                i++ // pula o fechamento
                continue
            }
            if (trimmed.isEmpty()) { flush(); i++; continue }
            val h = heading.find(trimmed)
            if (h != null) {
                flush(); out += MdBlock.Heading(h.groupValues[1].length, h.groupValues[2].trim().trimEnd('#').trim())
                i++; continue
            }
            if (rule.matches(trimmed)) { flush(); out += MdBlock.Rule; i++; continue }
            if (trimmed.startsWith("|") && i + 1 < lines.size && tableSep.matches(lines[i + 1])) {
                flush()
                val header = splitRow(trimmed)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows += splitRow(lines[i].trim()); i++
                }
                out += MdBlock.Table(header, rows)
                continue
            }
            val b = bullet.find(line)
            if (b != null && !rule.matches(trimmed)) {
                flush(); out += MdBlock.ListItem(b.groupValues[3], "•", b.groupValues[1].length / 2); i++; continue
            }
            val o = ordered.find(line)
            if (o != null) {
                flush(); out += MdBlock.ListItem(o.groupValues[3], o.groupValues[2], o.groupValues[1].length / 2); i++; continue
            }
            if (trimmed.startsWith(">")) {
                flush()
                val q = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    q.append(lines[i].trim().removePrefix(">").trim()).append('\n'); i++
                }
                out += MdBlock.Quote(q.toString().trim())
                continue
            }
            if (para.isNotEmpty()) para.append('\n')
            para.append(line.trimEnd())
            i++
        }
        flush()
        return out
    }

    private fun splitRow(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    /** Pedaços de texto com estilo dentro de uma linha. */
    sealed interface Span {
        data class Plain(val text: String) : Span
        data class Bold(val text: String) : Span
        data class Italic(val text: String) : Span
        data class Code(val text: String) : Span
        data class Link(val text: String, val url: String) : Span
        data class Strike(val text: String) : Span
    }

    private val inline = Regex(
        "(\\*\\*|__)(.+?)\\1" +              // negrito
            "|`([^`]+)`" +                    // código
            "|\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)" + // link
            "|~~(.+?)~~" +                    // riscado
            "|(?<![\\w*])\\*(?!\\s)([^*]+?)\\*(?!\\w)" + // itálico *x*
            "|(?<![\\w_])_(?!\\s)([^_]+?)_(?!\\w)" +     // itálico _x_
            "|(https?://[^\\s)]+)"            // link solto
    )

    fun spans(text: String): List<Span> {
        val out = mutableListOf<Span>()
        var last = 0
        for (m in inline.findAll(text)) {
            if (m.range.first > last) out += Span.Plain(text.substring(last, m.range.first))
            val g = m.groupValues
            out += when {
                g[2].isNotEmpty() -> Span.Bold(g[2])
                g[3].isNotEmpty() -> Span.Code(g[3])
                g[4].isNotEmpty() -> Span.Link(g[4], g[5])
                g[6].isNotEmpty() -> Span.Strike(g[6])
                g[7].isNotEmpty() -> Span.Italic(g[7])
                g[8].isNotEmpty() -> Span.Italic(g[8])
                g[9].isNotEmpty() -> Span.Link(g[9].trimEnd('.', ',', ';', ':'), g[9].trimEnd('.', ',', ';', ':'))
                else -> Span.Plain(m.value)
            }
            last = m.range.last + 1
        }
        if (last < text.length) out += Span.Plain(text.substring(last))
        return out
    }
}
