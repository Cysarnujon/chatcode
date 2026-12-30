package com.cysarnujon.chatcode.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Clima pela Open-Meteo (grátis, sem chave). */
class Weather(
    private val http: OkHttpClient = LlmClient.defaultHttp(),
    private val geo: String = "https://geocoding-api.open-meteo.com",
    private val api: String = "https://api.open-meteo.com"
) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()

    private fun get(url: String): Pair<Int, String> = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", "ChatCode-Android").build()).execute().use { it.code to (it.body?.string().orEmpty()) }
    }.getOrElse { 0 to (it.message ?: it.javaClass.simpleName) }

    companion object {
        fun describe(code: Int): String = when (code) {
            0 -> "céu limpo"; 1 -> "quase limpo"; 2 -> "parcialmente nublado"; 3 -> "nublado"
            45, 48 -> "neblina"
            51, 53, 55 -> "garoa"; 56, 57 -> "garoa congelante"
            61 -> "chuva fraca"; 63 -> "chuva moderada"; 65 -> "chuva forte"; 66, 67 -> "chuva congelante"
            71, 73, 75, 77 -> "neve"
            80 -> "pancadas de chuva fracas"; 81 -> "pancadas de chuva"; 82 -> "pancadas de chuva fortes"
            85, 86 -> "pancadas de neve"
            95 -> "trovoadas"; 96, 99 -> "trovoadas com granizo"
            else -> "tempo indefinido"
        }
    }

    fun forecast(args: JSONObject): String {
        val city = args.optString("cidade").trim()
        if (city.isBlank()) return err("Diga a cidade, por exemplo São Paulo ou Curitiba, PR.")
        val days = args.optInt("dias", 3).coerceIn(1, 16)
        val name = city.substringBefore(',').trim()
        val hint = city.substringAfter(',', "").trim()
        val (cg, bg) = get("$geo/v1/search?name=${java.net.URLEncoder.encode(name, "UTF-8")}&count=10&language=pt&format=json")
        if (cg != 200) return err("Não consegui achar a cidade agora (${if (cg == 0) bg else cg}).")
        val results = JSONObject(bg).optJSONArray("results") ?: return err("Não achei a cidade \"$city\". Confira o nome.")
        val pick = (0 until results.length()).map { results.getJSONObject(it) }.let { list ->
            list.firstOrNull { hint.isNotEmpty() && (it.optString("admin1").contains(hint, true) || it.optString("country").contains(hint, true) || it.optString("country_code").equals(hint, true)) }
                ?: list.firstOrNull { it.optString("country_code") == "BR" } ?: list.first()
        }
        val lat = pick.getDouble("latitude"); val lon = pick.getDouble("longitude")
        val url = "$api/v1/forecast?latitude=$lat&longitude=$lon&timezone=auto&forecast_days=$days" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum,uv_index_max,sunrise,sunset"
        val (c, b) = get(url)
        if (c != 200) return err("A previsão não respondeu agora (${if (c == 0) b else c}).")
        val o = JSONObject(b)
        val cur = o.optJSONObject("current")
        val d = o.optJSONObject("daily") ?: JSONObject()
        val dates = d.optJSONArray("time") ?: JSONArray()
        val daily = JSONArray()
        for (i in 0 until dates.length()) {
            daily.put(JSONObject().put("data", dates.getString(i))
                .put("tempo", describe(d.optJSONArray("weather_code")?.optInt(i) ?: -1))
                .put("minima", d.optJSONArray("temperature_2m_min")?.optDouble(i)).put("maxima", d.optJSONArray("temperature_2m_max")?.optDouble(i))
                .put("chance_de_chuva_porcento", d.optJSONArray("precipitation_probability_max")?.opt(i))
                .put("chuva_mm", d.optJSONArray("precipitation_sum")?.optDouble(i)).put("uv_maximo", d.optJSONArray("uv_index_max")?.optDouble(i))
                .put("nascer_do_sol", d.optJSONArray("sunrise")?.optString(i)?.substringAfter('T')).put("por_do_sol", d.optJSONArray("sunset")?.optString(i)?.substringAfter('T')))
        }
        return JSONObject().put("cidade", listOf(pick.optString("name"), pick.optString("admin1"), pick.optString("country")).filter { it.isNotBlank() }.joinToString(", "))
            .apply {
                if (cur != null) put("agora", JSONObject().put("temperatura", cur.optDouble("temperature_2m")).put("sensacao", cur.optDouble("apparent_temperature"))
                    .put("umidade_porcento", cur.optInt("relative_humidity_2m")).put("tempo", describe(cur.optInt("weather_code", -1)))
                    .put("vento_kmh", cur.optDouble("wind_speed_10m")).put("chuva_mm", cur.optDouble("precipitation")).put("hora", cur.optString("time")))
            }
            .put("previsao", daily).put("unidades", "°C, mm, km/h").put("fonte", "Open-Meteo").toString()
    }
}

/** Transcrição (legendas) de vídeos do YouTube, sem chave. */
class YoutubeTranscript(
    private val http: OkHttpClient = LlmClient.defaultHttp(),
    private val base: String = "https://www.youtube.com"
) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()

    companion object {
        const val MAX_CHARS = 40_000
        private val ID = Regex("^[A-Za-z0-9_-]{11}$")

        fun videoId(raw: String): String? {
            val t = raw.trim()
            if (ID.matches(t)) return t
            Regex("(?:v=|youtu\\.be/|/shorts/|/embed/|/live/|/v/)([A-Za-z0-9_-]{11})").find(t)?.let { return it.groupValues[1] }
            return null
        }

        fun clock(seconds: Double): String {
            val s = seconds.toLong(); val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
        }

        /** Lê as legendas nos dois formatos do YouTube: <text start dur> e <p t d>. */
        fun parseCaptions(xml: String): List<Pair<Double, String>> {
            val out = mutableListOf<Pair<Double, String>>()
            Regex("<text[^>]*start=\"([\\d.]+)\"[^>]*>(.*?)</text>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach {
                out += it.groupValues[1].toDouble() to clean(it.groupValues[2])
            }
            if (out.isEmpty()) Regex("<p[^>]*\\bt=\"(\\d+)\"[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach {
                out += it.groupValues[1].toDouble() / 1000 to clean(it.groupValues[2].replace(Regex("<[^>]+>"), ""))
            }
            return out.filter { it.second.isNotBlank() }
        }

        private fun clean(s: String) = FileText.unescape(FileText.unescape(s)).replace('\n', ' ').replace(Regex("\\s+"), " ").trim()

        /** Junta as falas em blocos de ~30 segundos, com o tempo no começo. */
        fun group(lines: List<Pair<Double, String>>, every: Double = 30.0): String {
            val sb = StringBuilder(); var blockStart = -1.0; val cur = StringBuilder()
            for ((t, text) in lines) {
                if (blockStart < 0) blockStart = t
                if (t - blockStart >= every && cur.isNotEmpty()) {
                    sb.append('[').append(clock(blockStart)).append("] ").append(cur.toString().trim()).append('\n')
                    cur.clear(); blockStart = t
                }
                cur.append(text).append(' ')
            }
            if (cur.isNotEmpty()) sb.append('[').append(clock(blockStart)).append("] ").append(cur.toString().trim()).append('\n')
            return sb.toString().trim()
        }
    }

    private class Client(val name: String, val ua: String, val client: JSONObject, val extra: JSONObject? = null)

    private val clients = listOf(
        Client("ANDROID", "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            JSONObject().put("clientName", "ANDROID").put("clientVersion", "20.10.38").put("androidSdkVersion", 34)),
        Client("IOS", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            JSONObject().put("clientName", "IOS").put("clientVersion", "20.10.4").put("deviceMake", "Apple").put("deviceModel", "iPhone16,2")
                .put("osName", "iPhone").put("osVersion", "18.3.2.22D82")),
        Client("TV", "Mozilla/5.0 (PlayStation; PlayStation 4/12.00) AppleWebKit/605.1.15 (KHTML, like Gecko)",
            JSONObject().put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER").put("clientVersion", "2.0"),
            JSONObject().put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/")))
    )

    private fun call(url: String, ua: String, body: JSONObject? = null): Pair<Int, String> = runCatching {
        val b = Request.Builder().url(url).header("User-Agent", ua).header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
            .header("Cookie", "CONSENT=YES+1; SOCS=CAI")
        if (body != null) b.post(body.toString().toRequestBody("application/json".toMediaType()))
        http.newCall(b.build()).execute().use { it.code to (it.body?.string().orEmpty()) }
    }.getOrElse { 0 to (it.message ?: it.javaClass.simpleName) }

    /** A resposta do player: pelos apps (Android, iPhone, TV) e, por último, pela página do vídeo. */
    private fun players(id: String): Sequence<Pair<String, JSONObject?>> = sequence {
        for (c in clients) {
            val body = JSONObject().put("videoId", id).put("context", JSONObject().put("client", JSONObject(c.client.toString()).put("hl", "pt").put("gl", "BR"))
                .apply { c.extra?.let { e -> e.keys().forEach { k -> put(k, e.get(k)) } } })
            val (code, text) = call("$base/youtubei/v1/player?prettyPrint=false", c.ua, body)
            yield(c.name to if (code == 200) runCatching { JSONObject(text) }.getOrNull() else null)
        }
        val (code, html) = call("$base/watch?v=$id&hl=pt", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36")
        val json = if (code == 200) Regex("ytInitialPlayerResponse\\s*=\\s*(\\{.+?\\})\\s*;\\s*(?:var |</script>)", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1) else null
        yield("WEB" to json?.let { runCatching { JSONObject(it) }.getOrNull() })
    }

    /** Lê a legenda no formato json3 (eventos com segmentos). */
    private fun parseJson3(text: String): List<Pair<Double, String>> = runCatching {
        val ev = JSONObject(text).optJSONArray("events") ?: return@runCatching emptyList()
        (0 until ev.length()).mapNotNull { i ->
            val e = ev.getJSONObject(i); val segs = e.optJSONArray("segs") ?: return@mapNotNull null
            val t = (0 until segs.length()).joinToString("") { segs.getJSONObject(it).optString("utf8") }.replace('\n', ' ').trim()
            if (t.isBlank()) null else e.optLong("tStartMs") / 1000.0 to t
        }
    }.getOrDefault(emptyList())

    fun transcript(args: JSONObject): String {
        val raw = args.optString("video").ifBlank { args.optString("link") }
        val id = videoId(raw) ?: return err("Não reconheci o vídeo. Mande o link do YouTube (youtube.com/watch?v=… ou youtu.be/…).")
        val wanted = args.optString("idioma").ifBlank { "pt" }.lowercase()
        val tried = mutableListOf<String>()
        var blockedReason = ""
        var details: JSONObject? = null
        var noCaptions = 0
        for ((client, o) in players(id)) {
            if (o == null) { tried += "$client: sem resposta"; continue }
            val status = o.optJSONObject("playabilityStatus")
            o.optJSONObject("videoDetails")?.let { if (details == null) details = it }
            val tracks = o.optJSONObject("captions")?.optJSONObject("playerCaptionsTracklistRenderer")?.optJSONArray("captionTracks")
            if (tracks == null || tracks.length() == 0) {
                val st = status?.optString("status").orEmpty()
                if (st != "OK" && st.isNotBlank()) { blockedReason = status?.optString("reason").orEmpty().ifBlank { st }; tried += "$client: $st" }
                else { noCaptions++; tried += "$client: sem legendas" }
                continue
            }
            val list = (0 until tracks.length()).map { tracks.getJSONObject(it) }
            fun lang(t: JSONObject) = t.optString("languageCode").lowercase()
            fun auto(t: JSONObject) = t.optString("kind") == "asr"
            val track = list.sortedBy { auto(it) }.let { l ->
                l.firstOrNull { lang(it) == wanted } ?: l.firstOrNull { lang(it).startsWith(wanted.substringBefore('-')) }
                    ?: l.firstOrNull { lang(it).startsWith("pt") } ?: l.firstOrNull { lang(it).startsWith("en") } ?: l.first()
            }
            val baseUrl = track.optString("baseUrl").let { if (it.startsWith("http")) it else base + it }
            var lines: List<Pair<Double, String>> = emptyList()
            for (url in listOf(baseUrl, baseUrl.replace(Regex("&fmt=[^&]*"), ""), baseUrl.replace(Regex("&fmt=[^&]*"), "") + "&fmt=json3")) {
                val (cc, body) = call(url, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36")
                if (cc != 200 || body.isBlank()) continue
                lines = if (body.trimStart().startsWith("{")) parseJson3(body) else parseCaptions(body)
                if (lines.isNotEmpty()) break
            }
            if (lines.isEmpty()) { tried += "$client: legenda veio vazia"; continue }
            val text = group(lines)
            val d = details
            val trackName = track.optJSONObject("name")?.let { n -> n.optString("simpleText").ifBlank { n.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty() } }.orEmpty()
            return JSONObject().put("video", id).put("titulo", d?.optString("title").orEmpty()).put("canal", d?.optString("author").orEmpty())
                .put("duracao", d?.optString("lengthSeconds")?.toDoubleOrNull()?.let { clock(it) } ?: "")
                .put("idioma", trackName.ifBlank { lang(track) }).put("legenda_automatica", auto(track))
                .put("outros_idiomas", JSONArray(list.map { lang(it) }.distinct())).put("lido_por", client)
                .put("transcricao", if (text.length > MAX_CHARS) text.take(MAX_CHARS) + "\n[…transcrição cortada…]" else text).toString()
        }
        val why = tried.joinToString("; ")
        return when {
            blockedReason.isNotBlank() && noCaptions == 0 -> err("O YouTube não liberou esse vídeo: $blockedReason ($why)")
            else -> err("Não consegui a transcrição: o vídeo pode não ter legendas, ou o YouTube bloqueou a leitura agora. Tentativas: $why")
        }
    }
}
