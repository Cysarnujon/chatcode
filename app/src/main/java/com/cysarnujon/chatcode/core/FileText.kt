package com.cysarnujon.chatcode.core

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** Tira o texto de arquivos comuns: texto, Markdown, CSV, JSON, Word (docx), Excel (xlsx) e PowerPoint (pptx). */
object FileText {
    const val MAX_CHARS = 2_000_000
    val TEXT_EXT = setOf("txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "yaml", "yml", "log", "ini", "toml",
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "cpp", "h", "cs", "go", "rs", "rb", "php", "sh", "sql", "css", "gradle", "properties", "srt", "vtt")

    class Unsupported(msg: String) : Exception(msg)

    fun extract(name: String, mime: String?, bytes: ByteArray): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        val text = when {
            ext == "docx" -> docx(bytes)
            ext == "xlsx" -> xlsx(bytes)
            ext == "pptx" -> pptx(bytes)
            ext in TEXT_EXT || mime?.startsWith("text/") == true || mime == "application/json" -> decode(bytes)
            looksLikeText(bytes) -> decode(bytes)
            else -> throw Unsupported("Não sei ler arquivos .$ext ainda. Leio texto, Markdown, CSV, JSON, PDF, Word (.docx), Excel (.xlsx) e PowerPoint (.pptx).")
        }
        return if (text.length > MAX_CHARS) text.take(MAX_CHARS) + "\n[…arquivo cortado…]" else text
    }

    fun decode(bytes: ByteArray): String {
        val b = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) bytes.copyOfRange(3, bytes.size) else bytes
        // UTF-8 estrito; se não for UTF-8 válido, é um arquivo antigo em Latin-1 (Windows).
        return runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(b)).toString()
        }.getOrElse { String(b, Charsets.ISO_8859_1) }
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val head = bytes.take(4000)
        return head.isNotEmpty() && head.none { it == 0.toByte() }
    }

    private fun zipEntries(bytes: ByteArray, wanted: (String) -> Boolean): Map<String, String> {
        val out = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && wanted(e.name)) out[e.name] = String(z.readBytes(), Charsets.UTF_8)
            }
        }
        if (out.isEmpty()) throw Unsupported("O arquivo parece estar danificado ou não é um documento do Office.")
        return out
    }

    fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.let { c -> String(Character.toChars(c)) } ?: it.value }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { it.groupValues[1].toIntOrNull(16)?.let { c -> String(Character.toChars(c)) } ?: it.value }
        .replace("&amp;", "&")

    private fun stripTags(xml: String) = unescape(xml.replace(Regex("<[^>]+>"), ""))

    fun docx(bytes: ByteArray): String {
        val xml = zipEntries(bytes) { it == "word/document.xml" }["word/document.xml"] ?: throw Unsupported("Não achei o texto do documento.")
        return stripTags(xml.replace(Regex("<w:tab\\s*/>"), "\t").replace(Regex("<w:br\\s*/>"), "\n").replace("</w:p>", "\n"))
            .lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    fun pptx(bytes: ByteArray): String {
        val slides = zipEntries(bytes) { Regex("ppt/slides/slide\\d+\\.xml").matches(it) }
            .entries.sortedBy { it.key.filter(Char::isDigit).toIntOrNull() ?: 0 }
        return slides.mapIndexed { i, (_, xml) ->
            val texts = Regex("<a:t>([^<]*)</a:t>").findAll(xml.replace("</a:p>", "<a:t>\n</a:t>")).joinToString("") { unescape(it.groupValues[1]) }
            "## Slide ${i + 1}\n" + texts.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        }.joinToString("\n\n")
    }

    fun xlsx(bytes: ByteArray): String {
        val files = zipEntries(bytes) { it == "xl/sharedStrings.xml" || it == "xl/workbook.xml" || it == "xl/_rels/workbook.xml.rels" || it.startsWith("xl/worksheets/sheet") }
        val shared = files["xl/sharedStrings.xml"]?.let { xml ->
            Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { si ->
                Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(si.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) }
            }.toList()
        }.orEmpty()
        // Nomes das planilhas, na ordem do arquivo.
        val rels = files["xl/_rels/workbook.xml.rels"].orEmpty()
        val relTarget = Regex("<Relationship[^>]*Id=\"([^\"]+)\"[^>]*Target=\"([^\"]+)\"").findAll(rels).associate { it.groupValues[1] to it.groupValues[2] } +
            Regex("<Relationship[^>]*Target=\"([^\"]+)\"[^>]*Id=\"([^\"]+)\"").findAll(rels).associate { it.groupValues[2] to it.groupValues[1] }
        val sheets = Regex("<sheet [^>]*name=\"([^\"]+)\"[^>]*r:id=\"([^\"]+)\"").findAll(files["xl/workbook.xml"].orEmpty())
            .map { unescape(it.groupValues[1]) to ("xl/" + (relTarget[it.groupValues[2]] ?: "").removePrefix("/xl/").removePrefix("xl/")) }.toList()
            .ifEmpty { files.keys.filter { it.startsWith("xl/worksheets/sheet") }.sorted().mapIndexed { i, k -> "Planilha ${i + 1}" to k } }
        val sb = StringBuilder()
        for ((name, path) in sheets) {
            val xml = files[path] ?: continue
            sb.append("## Planilha: ").append(name).append('\n')
            var rows = 0
            for (row in Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
                if (rows++ >= 5000) { sb.append("[…mais linhas…]\n"); break }
                val cells = mutableListOf<Pair<Int, String>>()
                for (c in Regex("<c ([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1])) {
                    val attrs = c.groupValues[1]; val inner = c.groupValues[2]
                    val ref = Regex("r=\"([A-Z]+)\\d+\"").find(attrs)?.groupValues?.get(1).orEmpty()
                    val col = ref.fold(0) { acc, ch -> acc * 26 + (ch - 'A' + 1) }
                    val type = Regex("t=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
                    val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                    val value = when (type) {
                        "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                        "inlineStr" -> Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(inner).joinToString("") { unescape(it.groupValues[1]) }
                        "b" -> if (v == "1") "VERDADEIRO" else "FALSO"
                        else -> unescape(v.orEmpty())
                    }
                    cells += (if (col > 0) col else cells.size + 1) to value
                }
                if (cells.all { it.second.isBlank() }) continue
                val width = cells.maxOf { it.first }
                val line = Array(width) { "" }
                for ((col, v) in cells) line[col - 1] = v.replace('\t', ' ').replace('\n', ' ')
                sb.append(line.joinToString("\t")).append('\n')
            }
            sb.append('\n')
        }
        return sb.toString().trim()
    }
}
