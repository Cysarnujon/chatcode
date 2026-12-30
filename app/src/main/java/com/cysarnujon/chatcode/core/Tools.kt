package com.cysarnujon.chatcode.core

import java.net.URLDecoder
import java.net.URLEncoder
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Uma ferramenta que o agente pode chamar. */
class ToolSpec(
    val name: String,
    val description: String,
    val parameters: JSONObject,
    val run: suspend (JSONObject) -> String
) {
    fun toApi(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function",
            JSONObject().put("name", name).put("description", description).put("parameters", parameters)
        )
}

/** Monta um JSON Schema simples: campos de texto ou número. */
fun schema(vararg fields: Triple<String, String, String>, required: List<String> = fields.map { it.first }): JSONObject {
    val props = JSONObject()
    fields.forEach { (name, type, desc) -> props.put(name, JSONObject().put("type", type).put("description", desc)) }
    return JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required))
}

data class SearchResult(val title: String, val url: String, val snippet: String)

/** Ferramentas que rodam no próprio aparelho. */
class BuiltinTools(
    private val http: OkHttpClient = LlmClient.defaultHttp(),
    private val zone: () -> ZoneId = { ZoneId.systemDefault() }
) {
    private val browserAgent =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    fun dataHora(): String {
        val now = ZonedDateTime.now(zone())
        val fmt = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'de' yyyy, HH:mm", Locale("pt", "BR"))
        return JSONObject()
            .put("agora", now.format(fmt))
            .put("iso", now.toOffsetDateTime().toString())
            .put("fuso", now.zone.id)
            .toString()
    }

    fun calcular(expressao: String): String = try {
        val v = Calculator.evaluate(expressao)
        JSONObject().put("expressao", expressao).put("resultado", Calculator.format(v)).toString()
    } catch (e: Exception) {
        JSONObject().put("erro", e.message ?: "Não consegui calcular").toString()
    }

    // ---- Busca na internet ----

    fun search(query: String, max: Int = 6): List<SearchResult> {
        val errors = mutableListOf<String>()
        for (engine in listOf(::searchDuckHtml, ::searchDuckLite)) {
            try {
                val r = engine(query, max)
                if (r.isNotEmpty()) return r
            } catch (e: Exception) {
                errors += e.message ?: e.javaClass.simpleName
            }
        }
        try {
            val r = searchWikipedia(query, max)
            if (r.isNotEmpty()) return r
        } catch (e: Exception) {
            errors += e.message ?: e.javaClass.simpleName
        }
        if (errors.isNotEmpty()) throw java.io.IOException("Busca falhou: ${errors.joinToString("; ")}")
        return emptyList()
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", browserAgent)
            .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.7").get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun searchDuckHtml(query: String, max: Int): List<SearchResult> {
        val req = Request.Builder().url("https://html.duckduckgo.com/html/")
            .header("User-Agent", browserAgent)
            .header("Accept-Language", "pt-BR,pt;q=0.9")
            .post(FormBody.Builder().add("q", query).add("kl", "br-pt").build())
            .build()
        val html = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("DuckDuckGo HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        return parseDuckHtml(html, max)
    }

    private fun searchDuckLite(query: String, max: Int): List<SearchResult> {
        val html = get("https://lite.duckduckgo.com/lite/?q=" + URLEncoder.encode(query, "UTF-8") + "&kl=br-pt")
        val results = mutableListOf<SearchResult>()
        val link = Regex("<a[^>]+href=\"([^\"]+)\"[^>]*class=['\"]result-link['\"][^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        val link2 = Regex("<a[^>]+class=['\"]result-link['\"][^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        val snippet = Regex("<td[^>]*class=['\"]result-snippet['\"][^>]*>(.*?)</td>", RegexOption.DOT_MATCHES_ALL)
        val links = (link.findAll(html) + link2.findAll(html)).toList()
        val snippets = snippet.findAll(html).map { cleanHtml(it.groupValues[1]) }.toList()
        links.forEachIndexed { i, m ->
            val url = resolveDuckUrl(m.groupValues[1])
            if (url.startsWith("http") && results.none { it.url == url }) {
                results += SearchResult(cleanHtml(m.groupValues[2]), url, snippets.getOrElse(i) { "" })
            }
        }
        return results.take(max)
    }

    private fun searchWikipedia(query: String, max: Int): List<SearchResult> {
        val url = "https://pt.wikipedia.org/w/api.php?action=query&list=search&format=json&utf8=1&srlimit=$max&srsearch=" +
            URLEncoder.encode(query, "UTF-8")
        val o = JSONObject(get(url))
        val arr = o.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        return (0 until arr.length()).map {
            val item = arr.getJSONObject(it)
            val title = item.optString("title")
            SearchResult(
                title = "$title (Wikipédia)",
                url = "https://pt.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8"),
                snippet = cleanHtml(item.optString("snippet"))
            )
        }
    }

    fun searchJson(query: String): String = try {
        val results = search(query)
        if (results.isEmpty()) {
            JSONObject().put("consulta", query).put("resultados", JSONArray()).put("aviso", "Nada encontrado").toString()
        } else {
            JSONObject().put("consulta", query).put(
                "resultados",
                JSONArray().apply {
                    results.forEach {
                        put(JSONObject().put("titulo", it.title).put("link", it.url).put("resumo", it.snippet))
                    }
                }
            ).toString()
        }
    } catch (e: Exception) {
        JSONObject().put("erro", e.message ?: "A busca falhou").toString()
    }

    // ---- Abrir página ----

    fun openPage(url: String, maxChars: Int = 9000): String {
        val clean = url.trim()
        if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) {
            return JSONObject().put("erro", "O link precisa começar com http:// ou https://").toString()
        }
        return try {
            val req = Request.Builder().url(clean).header("User-Agent", browserAgent)
                .header("Accept-Language", "pt-BR,pt;q=0.9").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return JSONObject().put("erro", "A página respondeu HTTP ${resp.code}").toString()
                }
                val type = resp.header("Content-Type").orEmpty()
                val raw = resp.body?.source()?.let { src ->
                    src.request(600_000)
                    src.buffer.readUtf8(minOf(src.buffer.size, 600_000))
                }.orEmpty()
                val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(raw)?.groupValues?.get(1)?.let { cleanHtml(it) }.orEmpty()
                val text = if (type.contains("html", true) || raw.trimStart().startsWith("<")) htmlToText(raw) else raw
                val cut = text.length > maxChars
                JSONObject()
                    .put("link", clean)
                    .put("titulo", title)
                    .put("texto", if (cut) text.take(maxChars) + "\n[…texto cortado…]" else text)
                    .toString()
            }
        } catch (e: Exception) {
            JSONObject().put("erro", "Não consegui abrir a página: ${e.message ?: e.javaClass.simpleName}").toString()
        }
    }

    companion object {
        fun resolveDuckUrl(href: String): String {
            var h = href.replace("&amp;", "&")
            if (h.startsWith("//")) h = "https:$h"
            val m = Regex("[?&]uddg=([^&]+)").find(h)
            return if (m != null) URLDecoder.decode(m.groupValues[1], "UTF-8") else h
        }

        fun parseDuckHtml(html: String, max: Int): List<SearchResult> {
            val results = mutableListOf<SearchResult>()
            val anchor = Regex("<a[^>]*class=\"result__a\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
            val hrefRe = Regex("href=\"([^\"]+)\"")
            val snippetRe = Regex("<a[^>]*class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
            val anchors = anchor.findAll(html).toList()
            anchors.forEachIndexed { i, m ->
                val tag = m.value.substringBefore(">")
                val href = hrefRe.find(tag)?.groupValues?.get(1) ?: return@forEachIndexed
                val url = resolveDuckUrl(href)
                if (!url.startsWith("http") || url.contains("duckduckgo.com/y.js")) return@forEachIndexed
                val end = anchors.getOrNull(i + 1)?.range?.first ?: html.length
                val block = html.substring(m.range.last, end)
                val snippet = snippetRe.find(block)?.groupValues?.get(1)?.let { cleanHtml(it) }.orEmpty()
                if (results.none { it.url == url }) results += SearchResult(cleanHtml(m.groupValues[1]), url, snippet)
            }
            return results.take(max)
        }

        private val ENTITIES = mapOf(
            "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&#x27;" to "'",
            "&apos;" to "'", "&nbsp;" to " ", "&ndash;" to "–", "&mdash;" to "—", "&hellip;" to "…"
        )

        fun decodeEntities(s: String): String {
            var out = s
            ENTITIES.forEach { (k, v) -> out = out.replace(k, v) }
            out = Regex("&#(\\d+);").replace(out) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
            out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m -> m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value }
            return out
        }

        fun cleanHtml(s: String): String =
            decodeEntities(s.replace(Regex("<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim()

        fun htmlToText(html: String): String {
            var s = html
            s = s.replace(Regex("(?is)<(script|style|noscript|svg|head|template)[^>]*>.*?</\\1>"), " ")
            s = s.replace(Regex("(?is)<!--.*?-->"), " ")
            s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
            s = s.replace(Regex("(?i)</(p|div|li|h[1-6]|tr|section|article|header|footer|ul|ol|table|blockquote)>"), "\n")
            s = s.replace(Regex("(?i)<li[^>]*>"), "• ")
            s = s.replace(Regex("<[^>]+>"), " ")
            s = decodeEntities(s)
            s = s.lines().map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            return s
        }
    }
}
