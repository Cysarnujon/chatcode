package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.Weather
import com.cysarnujon.chatcode.core.YoutubeTranscript
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ClimaTest {
    private lateinit var server: MockWebServer
    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/v1/search") && p.contains("Nada") -> MockResponse().setBody("{}")
                    p.startsWith("/v1/search") -> MockResponse().setBody(JSONObject().put("results", JSONArray()
                        .put(JSONObject().put("name", "Curitiba").put("admin1", "Paraná").put("country", "Brasil").put("country_code", "BR").put("latitude", -25.43).put("longitude", -49.27))).toString())
                    p.startsWith("/v1/forecast") -> MockResponse().setBody(JSONObject()
                        .put("current", JSONObject().put("temperature_2m", 18.4).put("apparent_temperature", 17.0).put("relative_humidity_2m", 80).put("weather_code", 61).put("wind_speed_10m", 12.0).put("precipitation", 0.4).put("time", "2026-12-30T10:00"))
                        .put("daily", JSONObject().put("time", JSONArray().put("2026-12-30").put("2026-12-31"))
                            .put("weather_code", JSONArray().put(61).put(0)).put("temperature_2m_min", JSONArray().put(15.0).put(16.0))
                            .put("temperature_2m_max", JSONArray().put(22.0).put(27.0)).put("precipitation_probability_max", JSONArray().put(80).put(5))
                            .put("precipitation_sum", JSONArray().put(6.2).put(0.0)).put("uv_index_max", JSONArray().put(5.0).put(9.0))
                            .put("sunrise", JSONArray().put("2026-12-30T05:30").put("2026-12-31T05:31")).put("sunset", JSONArray().put("2026-12-30T19:30").put("2026-12-31T19:30")))
                        .toString())
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }
    @After fun tearDown() { server.shutdown() }
    private fun w() = server.url("").toString().trimEnd('/').let { Weather(geo = it, api = it) }

    @Test fun previsaoEmPortugues() {
        val o = JSONObject(w().forecast(JSONObject().put("cidade", "Curitiba, PR").put("dias", 2)))
        assertEquals("Curitiba, Paraná, Brasil", o.getString("cidade"))
        assertEquals("chuva fraca", o.getJSONObject("agora").getString("tempo"))
        val d = o.getJSONArray("previsao")
        assertEquals(2, d.length()); assertEquals("céu limpo", d.getJSONObject(1).getString("tempo")); assertEquals("05:30", d.getJSONObject(0).getString("nascer_do_sol"))
        assertTrue(server.takeRequest().path!!.contains("name=Curitiba&"))
    }

    @Test fun cidadeQueNaoExisteOuFaltando() {
        assertTrue(JSONObject(w().forecast(JSONObject().put("cidade", "Nada"))).getString("erro").contains("Não achei"))
        assertTrue(JSONObject(w().forecast(JSONObject())).getString("erro").contains("Diga a cidade"))
        assertEquals(ToolNames.CLIMA, ToolNames.groupOf("previsao_do_tempo"))
    }
}

class YoutubeTest {
    private lateinit var server: MockWebServer
    var player: JSONObject = JSONObject()
    var captions = ""
    var lastPlayerBody = ""

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/youtubei/v1/player") -> { lastPlayerBody = request.body.readUtf8(); MockResponse().setBody(player.toString()) }
                    p.startsWith("/api/timedtext") -> MockResponse().setBody(if (p.contains("fmt=srv3")) "" else captions)
                    p.startsWith("/watch") -> MockResponse().setBody("<html>sem player</html>")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }
    @After fun tearDown() { server.shutdown() }
    private fun yt() = YoutubeTranscript(base = server.url("").toString().trimEnd('/'))

    private fun track(lang: String, auto: Boolean) = JSONObject().put("baseUrl", "/api/timedtext?v=abc&lang=$lang&fmt=srv3")
        .put("languageCode", lang).put("name", JSONObject().put("simpleText", lang)).apply { if (auto) put("kind", "asr") }

    @Test fun reconheceOsLinks() {
        for (l in listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10", "https://youtu.be/dQw4w9WgXcQ", "https://youtube.com/shorts/dQw4w9WgXcQ", "dQw4w9WgXcQ", "https://m.youtube.com/live/dQw4w9WgXcQ?si=x"))
            assertEquals(l, "dQw4w9WgXcQ", YoutubeTranscript.videoId(l))
        assertEquals(null, YoutubeTranscript.videoId("https://vimeo.com/123"))
    }

    @Test fun preferePortuguesFeitoAMaoEAgrupaPorTempo() {
        player = JSONObject().put("playabilityStatus", JSONObject().put("status", "OK"))
            .put("videoDetails", JSONObject().put("title", "Aula de juros").put("author", "Canal").put("lengthSeconds", "125"))
            .put("captions", JSONObject().put("playerCaptionsTracklistRenderer", JSONObject().put("captionTracks", JSONArray()
                .put(track("en", false)).put(track("pt", true)).put(track("pt", false)))))
        captions = "<transcript><text start=\"0.5\" dur=\"2\">Olá &amp;amp; bem-vindo</text><text start=\"10\" dur=\"2\">juros &#39;compostos&#39;</text>" +
            "<text start=\"40\" dur=\"2\">segunda parte</text></transcript>"
        val o = JSONObject(yt().transcript(JSONObject().put("video", "https://youtu.be/dQw4w9WgXcQ")))
        assertEquals("Aula de juros", o.getString("titulo")); assertEquals("02:05", o.getString("duracao"))
        assertEquals(false, o.getBoolean("legenda_automatica"))
        assertEquals("[00:00] Olá & bem-vindo juros 'compostos'\n[00:40] segunda parte", o.getString("transcricao"))
        assertTrue(JSONObject(lastPlayerBody).getString("videoId") == "dQw4w9WgXcQ")
    }

    @Test fun quandoUmAppNaoTemLegendaTentaOProximo() {
        var calls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                if (p.startsWith("/youtubei/v1/player")) {
                    calls++
                    val client = JSONObject(request.body.readUtf8()).getJSONObject("context").getJSONObject("client").getString("clientName")
                    val withTracks = client == "IOS"
                    return MockResponse().setBody(JSONObject().put("playabilityStatus", JSONObject().put("status", "OK")).apply {
                        if (withTracks) put("captions", JSONObject().put("playerCaptionsTracklistRenderer", JSONObject().put("captionTracks", JSONArray().put(track("en", true)))))
                    }.toString())
                }
                if (p.startsWith("/api/timedtext") && p.contains("fmt=json3")) return MockResponse().setBody(
                    JSONObject().put("events", JSONArray().put(JSONObject().put("tStartMs", 0).put("segs", JSONArray().put(JSONObject().put("utf8", "hello"))))).toString())
                return MockResponse().setBody("")
            }
        }
        val o = JSONObject(yt().transcript(JSONObject().put("video", "dQw4w9WgXcQ")))
        assertEquals(o.toString(), "IOS", o.getString("lido_por")); assertEquals("[00:00] hello", o.getString("transcricao")); assertEquals(2, calls)
    }

    @Test fun formatoNovoDeLegendaTambem() {
        assertEquals(listOf(1.2 to "Bom dia", 65.0 to "tchau"), YoutubeTranscript.parseCaptions("<timedtext><body><p t=\"1200\" d=\"500\"><s>Bom</s><s> dia</s></p><p t=\"65000\">tchau</p></body></timedtext>"))
    }

    @Test fun semLegendaOuBloqueadoExplica() {
        player = JSONObject().put("playabilityStatus", JSONObject().put("status", "OK")).put("videoDetails", JSONObject().put("title", "x"))
        val none = JSONObject(yt().transcript(JSONObject().put("video", "dQw4w9WgXcQ"))).getString("erro")
        assertTrue(none, none.contains("pode não ter legendas") && none.contains("ANDROID: sem legendas") && none.contains("WEB: sem resposta"))
        player = JSONObject().put("playabilityStatus", JSONObject().put("status", "LOGIN_REQUIRED").put("reason", "Sign in to confirm you're not a bot"))
        assertTrue(JSONObject(yt().transcript(JSONObject().put("video", "dQw4w9WgXcQ"))).getString("erro").contains("não liberou"))
        assertTrue(JSONObject(yt().transcript(JSONObject().put("video", "abc"))).getString("erro").contains("Não reconheci"))
    }
}
