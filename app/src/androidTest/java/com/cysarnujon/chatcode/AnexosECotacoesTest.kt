package com.cysarnujon.chatcode

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.PdfText
import com.cysarnujon.chatcode.data.Store
import java.io.ByteArrayOutputStream
import java.io.File
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Arquivo anexado (PDF de verdade) e cotações pela internet, dentro de uma conversa. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AnexosECotacoesTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var server: MockWebServer
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun sse(vararg events: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
    private fun toolCall(index: Int, id: String, name: String, args: JSONObject) = JSONObject().put("choices", JSONArray().put(
        JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
            JSONObject().put("index", index).put("id", id).put("function", JSONObject().put("name", name).put("arguments", args.toString()))
        )))
    ))
    private fun answer(t: String) = sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", t)))))

    private fun pdf(vararg pages: String): ByteArray {
        val doc = PdfDocument()
        pages.forEachIndexed { i, text ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawText(text, 72f, 100f, Paint().apply { textSize = 18f })
            doc.finishPage(page)
        }
        return ByteArrayOutputStream().also { doc.writeTo(it); doc.close() }.toByteArray()
    }

    @Before fun setUp() {
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        File(ctx.filesDir, "conversas.json").delete()
        server = MockWebServer(); server.start()
        val store = Store(ctx)
        val fake = Provider("teste_local", "Modelo de teste", server.url("/v1").toString().trimEnd('/'), listOf("falso"))
        store.saveProviders(DEFAULT_PROVIDERS + fake)
        store.activeProviderId = fake.id; store.activeModel = "falso"; store.activeAgentId = "principal"
    }

    @After fun tearDown() { scenario?.close(); server.shutdown() }

    @Test fun pdfDeVerdadeViraTexto() {
        val text = PdfText.extract(ctx, pdf("Relatorio de investimentos 2026", "Selic em 15 por cento"))
        assertTrue(text, text.contains("Página 1") && text.contains("Relatorio de investimentos 2026"))
        assertTrue(text, text.contains("Página 2") && text.contains("Selic em 15 por cento"))
    }

    @Test fun anexaPdfNaConversaEOAgenteLe() {
        val dir = File(ctx.cacheDir, "atualizacoes").apply { mkdirs() }
        val file = File(dir, "relatorio.pdf").apply { writeBytes(pdf("Meta do ano: juntar 20 mil reais")) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".arquivos", file)
        server.enqueue(sse(toolCall(0, "c1", "ler_anexo", JSONObject())))
        server.enqueue(answer("Sua meta é juntar 20 mil reais."))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario!!.onActivity { ViewModelProvider(it.application as ChatCodeApp, ViewModelProvider.AndroidViewModelFactory.getInstance(it.application))[ChatViewModel::class.java].attachFile(uri) }
        rule.waitUntilAtLeastOneExists(hasTestTag("anexo_pendente"), 20_000)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Qual é a meta do relatório?")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        rule.onNodeWithTag("anexo:relatorio.pdf", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("ferramenta:ler_anexo:ok", useUnmergedTree = true).assertExists()

        val first = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        val user = first.getJSONObject(first.length() - 1).optString("content")
        assertTrue(user, user.contains("Qual é a meta") && user.contains("[Arquivo anexado: relatorio.pdf") && user.contains("juntar 20 mil reais"))
        val second = server.takeRequest().body.readUtf8()
        assertTrue(second.takeLast(800), second.contains("juntar 20 mil reais") && second.contains("relatorio.pdf"))
    }

    @Test fun cotacoesDeVerdadeNaConversa() {
        server.enqueue(sse(
            toolCall(0, "c1", "indicadores_brasil", JSONObject().put("indicadores", "selic")),
            toolCall(1, "c2", "cotacao_moedas", JSONObject().put("moedas", "USD"))
        ))
        server.enqueue(answer("Pronto."))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Quanto está a Selic e o dólar?")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 90_000)
        server.takeRequest()
        val msgs = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        val sent = (0 until msgs.length()).joinToString("\n") { msgs.getJSONObject(it).optString("content") }
        assertTrue(sent.takeLast(1500), sent.contains("Selic meta") && sent.contains("cotacoes_em_reais"))
        rule.onNodeWithTag("ferramenta:indicadores_brasil:ok", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("ferramenta:cotacao_moedas:ok", useUnmergedTree = true).assertExists()
    }

    @Test fun climaENoticiaDoYoutubeNaConversa() {
        server.enqueue(sse(
            toolCall(0, "c1", "previsao_do_tempo", JSONObject().put("cidade", "Curitiba, PR").put("dias", 2)),
            toolCall(1, "c2", "transcricao_youtube", JSONObject().put("video", "https://www.youtube.com/watch?v=jNQXAC9IVRw"))
        ))
        server.enqueue(answer("Pronto."))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Como vai estar o tempo em Curitiba?")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 90_000)
        server.takeRequest()
        val msgs = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        val sent = (0 until msgs.length()).joinToString("\n") { msgs.getJSONObject(it).optString("content") }
        android.util.Log.i("ChatCodeTeste", "YouTube no emulador: " + sent.substringAfterLast("tool: ", sent.takeLast(600)).take(600))
        assertTrue(sent.takeLast(1500), sent.contains("Curitiba, Paraná") && sent.contains("previsao"))
        rule.onNodeWithTag("ferramenta:previsao_do_tempo:ok", useUnmergedTree = true).assertExists()
        // O YouTube costuma bloquear servidores de nuvem; aqui só conferimos que a ferramenta rodou e respondeu algo.
        assertTrue(rule.onAllNodes(hasTestTag("ferramenta:transcricao_youtube:ok").or(hasTestTag("ferramenta:transcricao_youtube:erro")), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty())
    }
}

