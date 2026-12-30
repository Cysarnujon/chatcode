package com.cysarnujon.chatcode

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.Store
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Conversa de verdade no app usando o GitHub com um token real: um modelo falso
 * (servidor no próprio emulador) pede as ferramentas do GitHub, e o app chama o
 * GitHub de verdade com o token salvo, como acontece no celular.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class GithubNaConversaTest {
    @get:Rule val rule = createEmptyComposeRule()
    private lateinit var server: MockWebServer
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun sse(vararg events: JSONObject) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")

    private fun toolCall(index: Int, id: String, name: String, args: JSONObject) = JSONObject().put(
        "choices", JSONArray().put(
            JSONObject().put(
                "delta", JSONObject().put(
                    "tool_calls", JSONArray().put(
                        JSONObject().put("index", index).put("id", id)
                            .put("function", JSONObject().put("name", name).put("arguments", args.toString()))
                    )
                )
            )
        )
    )

    /** Tudo o que o app mandou ao modelo (o org.json do Android escreve "/" como "\\/", então decodifica). */
    private fun sentToModel(): String {
        val sent = StringBuilder()
        while (true) {
            val r = server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS) ?: break
            val body = runCatching { JSONObject(r.body.readUtf8()) }.getOrNull() ?: continue
            val msgs = body.optJSONArray("messages") ?: continue
            for (k in 0 until msgs.length()) sent.append(msgs.getJSONObject(k).optString("role")).append(": ")
                .append(msgs.getJSONObject(k).optString("content")).append('\n')
        }
        return sent.toString()
    }

    private fun assertTool(tag: String, sent: String) {
        val ok = runCatching { rule.onNodeWithTag(tag, useUnmergedTree = true).assertExists() }.isSuccess
        assertTrue("faltou $tag. O que as ferramentas devolveram: ${sent.substringAfter("tool: ", "").take(2500)}", ok)
    }

    /** O emulador às vezes demora para ter internet de verdade (o nome resolve para 127.x). Espera até 60 s. */
    private fun waitForGithubDns() {
        val until = System.currentTimeMillis() + 60_000
        var last = ""
        while (System.currentTimeMillis() < until) {
            val addr = runCatching { java.net.InetAddress.getByName("api.github.com") }.getOrNull()
            last = addr?.hostAddress ?: "sem resposta"
            if (addr != null && !addr.isLoopbackAddress) return
            Thread.sleep(2000)
        }
        throw AssertionError("O emulador ficou sem internet: api.github.com resolve para $last")
    }

    @Before fun setUp() {
        val token = InstrumentationRegistry.getArguments().getString("githubToken").orEmpty()
        assumeTrue("Sem token do GitHub para o teste", token.isNotBlank())
        waitForGithubDns()
        server = MockWebServer(); server.start()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        java.io.File(ctx.filesDir, "conversas.json").delete()
        val store = Store(ctx)
        val fake = Provider("teste_local", "Modelo de teste", server.url("/v1").toString().trimEnd('/'), listOf("falso"))
        store.saveProviders(DEFAULT_PROVIDERS + fake)
        store.activeProviderId = fake.id
        store.activeModel = "falso"
        store.activeAgentId = "principal"
        store.githubToken = token
        store.githubDefaultRepo = "https://github.com/Cysarnujon/chatcode"
    }

    @After fun tearDown() {
        scenario?.close()
        if (::server.isInitialized) server.shutdown()
    }

    @Test fun agenteListaRepositoriosELeArquivoComOTokenSalvo() {
        server.enqueue(
            sse(
                toolCall(0, "c1", "github_listar_repositorios", JSONObject()),
                toolCall(1, "c2", "github_ler_arquivo", JSONObject().put("caminho", "README.md"))
            )
        )
        server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Pronto, li o GitHub."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Liste meus repositórios e leia o README")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)

        val second = sentToModel()
        assertTool("ferramenta:github_listar_repositorios:ok", second)
        assertTool("ferramenta:github_ler_arquivo:ok", second)
        rule.onNodeWithTag("resposta_assistente").assertExists()

        // O que o app devolveu ao modelo veio do GitHub de verdade.
        assertTrue(second.contains("token da pessoa já está salvo"))
        assertTrue("faltou a lista de repositórios: $second", second.contains("chatcode"))
        assertTrue("faltou o README: ${second.take(500)}", second.contains("App Android de chat com agentes"))
    }

    @Test fun agenteDeCodigoVeAsPastasBuscaEPedeOSimParaEditar() {
        server.enqueue(
            sse(
                toolCall(0, "c1", "github_arvore", JSONObject().put("filtro", "GithubClient")),
                toolCall(1, "c2", "github_buscar_codigo", JSONObject().put("busca", "fun normalizeRepo").put("pasta", "app/src/main"))
            )
        )
        val edit = JSONObject().put("mensagem", "Teste que deve ser recusado").put(
            "arquivos", JSONArray().put(
                JSONObject().put("caminho", "README.md").put("trocas", JSONArray().put(JSONObject().put("de", "ChatCode").put("para", "ChatCode!")))
            )
        )
        server.enqueue(sse(toolCall(0, "c3", "github_editar_varios", edit)))
        server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Tudo bem, não mudei nada."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Ache onde normaliza o repositório")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 90_000)
        rule.onNodeWithTag("previa_mudanca", useUnmergedTree = true).assertExists()
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("Editar README.md", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

        rule.onNode(androidx.compose.ui.test.hasText("Recusar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        rule.onNodeWithTag("ferramenta:github_editar_varios:recusada", useUnmergedTree = true).assertExists()

        val second = sentToModel()
        assertTool("ferramenta:github_arvore:ok", second)
        assertTool("ferramenta:github_buscar_codigo:ok", second)
        assertTrue("faltou a árvore: ${second.takeLast(1500)}", second.contains("core/GithubClient.kt"))
        assertTrue("faltou a busca: ${second.take(800)}", second.contains("fun normalizeRepo"))
    }

    @Test fun agenteVeRamosEPedeOSimParaCriarRamo() {
        server.enqueue(sse(toolCall(0, "c1", "github_listar_ramos", JSONObject()), toolCall(1, "c2", "github_listar_prs", JSONObject())))
        server.enqueue(sse(toolCall(0, "c3", "github_criar_ramo", JSONObject().put("nome", "teste-que-sera-recusado"))))
        server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Certo, não criei o ramo."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Crie um ramo para a melhoria")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 90_000)
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("teste-que-sera-recusado", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNode(androidx.compose.ui.test.hasText("Recusar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        rule.onNodeWithTag("ferramenta:github_criar_ramo:recusada", useUnmergedTree = true).assertExists()

        val sent = sentToModel()
        assertTool("ferramenta:github_listar_ramos:ok", sent)
        assertTool("ferramenta:github_listar_prs:ok", sent)
        assertTrue("faltou o ramo padrão: ${sent.takeLast(1500)}", sent.contains("\"ramo_padrao\":\"main\""))
    }

    @Test fun agenteLeOErroDoActions() {
        server.enqueue(
            sse(
                toolCall(0, "c1", "github_ver_actions", JSONObject()),
                toolCall(1, "c2", "github_ver_execucao", JSONObject().put("execucao", 52677940100L))
            )
        )
        server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "O build falhou num teste de tela."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Por que o build falhou?")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 90_000)

        val sent = sentToModel()
        assertTool("ferramenta:github_ver_actions:ok", sent)
        assertTool("ferramenta:github_ver_execucao:ok", sent)
        assertTrue("faltou o erro do log: ${sent.takeLast(2000)}", sent.contains("\"situacao\":\"falhou\"") && sent.contains("erro_no_log"))
    }

    @Test fun agenteRodaCodigoNoActionsDepoisDoSim() {
        server.enqueue(sse(toolCall(0, "c1", "github_rodar_codigo", JSONObject().put("linguagem", "python").put("codigo", "print(6 * 7)"))))
        server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Deu 42."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Rode print(6 * 7)")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 60_000)
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("print(6 * 7)", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNode(androidx.compose.ui.test.hasText("Permitir")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 360_000)

        val sent = sentToModel()
        assertTool("ferramenta:github_rodar_codigo:ok", sent)
        assertTrue("faltou a saída: ${sent.takeLast(1500)}", sent.contains("\"saida\":\"42\""))
    }

    @Test fun agenteVeReleasesEPedeOSimParaComentar() {
        server.enqueue(sse(toolCall(0, "c1", "github_listar_releases", JSONObject())))
        server.enqueue(sse(toolCall(0, "c2", "github_comentar", JSONObject().put("numero", 1).put("texto", "Comentário de teste que será recusado"))))
        server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Certo, não comentei."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Veja as versões e comente na issue 1")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        if (runCatching { rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 120_000) }.isFailure) {
            throw AssertionError("o pedido de permissão não apareceu. Chamadas ao modelo: ${server.requestCount}. " + sentToModel().takeLast(1500))
        }
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("Comentário de teste que será recusado", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNode(androidx.compose.ui.test.hasText("Recusar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        rule.onNodeWithTag("ferramenta:github_comentar:recusada", useUnmergedTree = true).assertExists()

        val sent = sentToModel()
        assertTool("ferramenta:github_listar_releases:ok", sent)
        assertTrue("faltou a lista de Releases: ${sent.takeLast(1500)}", sent.contains("chatcode-v1.0."))
    }
}

