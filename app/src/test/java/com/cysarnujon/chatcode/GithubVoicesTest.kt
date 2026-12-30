package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.BuiltinTools
import com.cysarnujon.chatcode.core.GeminiVoices
import com.cysarnujon.chatcode.core.GithubClient
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.Toolkit
import java.util.Base64
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GithubVoicesTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun gh(token: String? = "tok") = GithubClient({ token }, { "" }, api = server.url("").toString().trimEnd('/'))

    @Test fun semTokenAvisaOndeColar() {
        val out = JSONObject(gh(null).listRepos())
        assertTrue(out.getString("erro").contains("aba GitHub"))
        assertEquals(0, server.requestCount)
    }

    @Test fun leArquivoDecodificado() {
        val content = Base64.getEncoder().encodeToString("olá mundo".toByteArray())
        server.enqueue(MockResponse().setBody("""{"path":"README.md","content":"$content","sha":"abc"}"""))
        val out = JSONObject(gh().readFile(JSONObject().put("repositorio", "dono/repo").put("caminho", "README.md")))
        assertEquals("olá mundo", out.getString("conteudo"))
        val req = server.takeRequest()
        assertEquals("/repos/dono/repo/contents/README.md", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
    }

    @Test fun salvaArquivoExistenteComSha() {
        server.enqueue(MockResponse().setBody("""{"path":"a.txt","content":"","sha":"sha1"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"commit":{"html_url":"https://github.com/x/commit/1"}}"""))
        val out = JSONObject(gh().saveFile(JSONObject().put("repositorio", "dono/repo").put("caminho", "a.txt")
            .put("conteudo", "novo").put("mensagem", "Muda a.txt")))
        assertEquals("atualizado", out.getString("acao"))
        server.takeRequest()
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        val body = JSONObject(put.body.readUtf8())
        assertEquals("sha1", body.getString("sha"))
        assertEquals("novo", String(Base64.getDecoder().decode(body.getString("content"))))
    }

    @Test fun criaArquivoNovo() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"commit":{"html_url":"u"}}"""))
        val out = JSONObject(gh().saveFile(JSONObject().put("repositorio", "dono/repo").put("caminho", "novo.txt")
            .put("conteudo", "x").put("mensagem", "Cria")))
        assertEquals("criado", out.getString("acao"))
    }

    @Test fun mudarNoGithubSempreEsperaOSim() {
        val liberado = mapOf(ToolNames.GITHUB_MUDAR to ToolPolicy.LIBERADA)
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("github_salvar_arquivo", liberado))
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("github_abrir_issue", liberado))
        assertEquals(ToolPolicy.LIBERADA, ToolNames.effectivePolicy("github_ler_arquivo", emptyMap()))
        val specs = Toolkit(BuiltinTools(), gh()) { "ok" }
            .specs(setOf(ToolNames.GITHUB_LER, ToolNames.GITHUB_MUDAR), emptyMap(), emptyList(), null).map { it.name }
        assertTrue(specs.containsAll(ToolNames.GITHUB_READ_FUNCS + ToolNames.GITHUB_WRITE_FUNCS))
    }

    @Test fun vozDoGoogleDevolveAudio() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val b64 = Base64.getEncoder().encodeToString(pcm)
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"$b64"}}]}}]}"""))
        val voices = GeminiVoices(baseUrl = server.url("/v1beta").toString().trimEnd('/'))
        assertArrayEquals(pcm, voices.synthesize("chave", "Olá", "Kore"))
        val req = server.takeRequest()
        assertEquals("chave", req.getHeader("x-goog-api-key"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("Kore", body.getJSONObject("generationConfig").getJSONObject("speechConfig")
            .getJSONObject("voiceConfig").getJSONObject("prebuiltVoiceConfig").getString("voiceName"))
        assertTrue(req.path!!.contains(GeminiVoices.MODELS.first()))
    }

    @Test fun vozTentaOutroModeloQuandoUmFalha() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"inlineData":{"data":"AQI="}}]}}]}"""))
        val voices = GeminiVoices(baseUrl = server.url("/v1beta").toString().trimEnd('/'))
        assertEquals(2, voices.synthesize("k", "Oi", "Puck").size)
    }

    @Test fun divideTextoParaFalar() {
        val text = (1..30).joinToString(" ") { "Esta é a frase número $it." }
        val parts = GeminiVoices.splitForSpeech(text, 300)
        assertTrue(parts.all { it.length <= 300 })
        assertTrue(parts.first().length <= 220)
        assertEquals(text.replace(" ", ""), parts.joinToString("").replace(" ", ""))
        assertEquals(30, GeminiVoices.VOICES.size)
    }
}
