package com.cysarnujon.chatcode

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.DeviceNoteStore
import com.cysarnujon.chatcode.data.Folder
import com.cysarnujon.chatcode.data.Store
import java.io.File
import java.util.regex.Pattern
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A aba Pastas e o agente Obsidian mexendo em notas de verdade no aparelho. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PastasTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var server: MockWebServer? = null

    private fun shell(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private fun sse(vararg events: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")

    private fun toolCall(index: Int, id: String, name: String, args: JSONObject) = JSONObject().put("choices", JSONArray().put(
        JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
            JSONObject().put("index", index).put("id", id).put("function", JSONObject().put("name", name).put("arguments", args.toString()))
        )))
    ))

    @Before fun setUp() {
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        File(ctx.filesDir, "conversas.json").delete()
    }

    @After fun tearDown() {
        scenario?.close()
        server?.shutdown()
    }

    @Test fun agenteObsidianBuscaLeEAcrescentaDepoisDoSim() {
        val cofre = File(ctx.filesDir, "cofre-teste").apply { deleteRecursively(); mkdirs() }
        File(cofre, "Estudos").mkdirs()
        File(cofre, "Estudos/Selic.md").writeText("---\ntags: [juros]\n---\n# Selic\nTaxa básica de juros. Ver [[Tesouro]].\n")
        File(cofre, "Tesouro.md").writeText("# Tesouro\n")
        val srv = MockWebServer().also { server = it; it.start() }
        val store = Store(ctx)
        val fake = Provider("teste_local", "Modelo de teste", srv.url("/v1").toString().trimEnd('/'), listOf("falso"))
        store.saveProviders(DEFAULT_PROVIDERS + fake)
        store.activeProviderId = fake.id; store.activeModel = "falso"; store.activeAgentId = "obsidian"
        store.folders = listOf(Folder("Cofre", "file://" + cofre.absolutePath))

        srv.enqueue(sse(toolCall(0, "c1", "notas_buscar", JSONObject().put("busca", "#juros")), toolCall(1, "c2", "notas_ler", JSONObject().put("caminho", "Selic"))))
        srv.enqueue(sse(toolCall(0, "c3", "notas_editar", JSONObject().put("arquivos", JSONArray().put(
            JSONObject().put("caminho", "Selic").put("acrescentar", "- [ ] estudar a ata do Copom"))))))
        srv.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Anotei na nota Selic."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Anote na nota da Selic que preciso estudar a ata do Copom")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 60_000)
        assertTrue(rule.onAllNodes(hasText("estudar a ata do Copom", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("ainda não podia mudar", !File(cofre, "Estudos/Selic.md").readText().contains("Copom"))
        rule.onNode(hasText("Permitir")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        rule.onNodeWithTag("ferramenta:notas_buscar:ok", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("ferramenta:notas_ler:ok", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("ferramenta:notas_editar:ok", useUnmergedTree = true).assertExists()
        assertTrue(File(cofre, "Estudos/Selic.md").readText().endsWith("- [ ] estudar a ata do Copom"))

        srv.takeRequest()
        val second = JSONObject(srv.takeRequest().body.readUtf8()).getJSONArray("messages").let { m -> (0 until m.length()).joinToString("\n") { m.getJSONObject(it).optString("content") } }
        assertTrue(second.takeLast(1500), second.contains("Cofre/Estudos/Selic.md") && second.contains("Taxa básica de juros"))
    }

    @Test fun escolherPastaPeloSeletorDoAndroidEGravarNota() {
        val dir = "/sdcard/Documents/CofreTeste"
        shell("rm -rf $dir")
        shell("mkdir -p $dir/Estudos")
        // executeShellCommand não entende aspas nem ">", então cria o arquivo pelo app e copia com o shell.
        val src = File(ctx.getExternalFilesDir(null), "Ideias.md").apply { writeText("# Ideias\n") }
        shell("cp ${src.absolutePath} $dir/Ideias.md")
        assertTrue("não criou a nota de teste: " + shell("ls $dir"), shell("ls $dir").contains("Ideias.md"))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("abrir_menu").performClick()
        rule.onNodeWithTag("menu_pastas").performClick()
        rule.onNodeWithTag("sem_pastas").assertExists()
        rule.onNodeWithTag("adicionar_pasta").performClick()

        val device = UiDevice.getInstance(inst)
        // O seletor às vezes abre devagar no emulador, ou em outra pasta: procura a pasta e, se preciso, entra em Documentos.
        var folder = device.wait(Until.findObject(By.text("CofreTeste")), 40_000)
        if (folder == null) {
            device.findObject(By.text(Pattern.compile("Documents|Documentos")))?.click()
            folder = device.wait(Until.findObject(By.text("CofreTeste")), 15_000)
        }
        if (folder == null) {
            val shown = device.findObjects(By.textContains("")).mapNotNull { it.text }.filter { it.isNotBlank() }.take(30)
            throw AssertionError("o seletor não mostrou a pasta CofreTeste. Na tela: $shown")
        }
        folder.click()
        device.wait(Until.findObject(By.text(Pattern.compile("(?i)use this folder|usar esta pasta"))), 10_000)!!.click()
        device.wait(Until.findObject(By.text(Pattern.compile("(?i)allow|permitir"))), 10_000)!!.click()

        rule.waitUntilAtLeastOneExists(hasTestTag("pasta:CofreTeste"), 15_000)
        // Espera a contagem terminar ("Contando arquivos…" vira "N arquivos" ou um erro).
        val counted = androidx.compose.ui.test.SemanticsMatcher("contagem pronta") { node ->
            node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
                .any { Regex("^\\d+ arquivos$").matches(it.text) || it.text.startsWith("Não consegui") }
        }
        rule.waitUntilAtLeastOneExists(counted, 20_000)
        val shown = rule.onAllNodes(counted).fetchSemanticsNodes().flatMap { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() } }.map { it.text }
        assertTrue("a pasta devia ter 1 arquivo: $shown; no disco: " + shell("ls -la $dir"), shown.contains("1 arquivos"))

        // Grava pelo acesso do seletor, como o agente faz, criando uma subpasta.
        val f = Store(ctx).folders.single()
        val st = DeviceNoteStore(ctx, listOf(f))
        assertEquals(listOf("CofreTeste/Ideias.md"), st.list().map { it.path })
        st.write("CofreTeste/Projetos/ChatCode.md", "# ChatCode\n")
        st.write("CofreTeste/Ideias.md", "# Ideias\n- usar o Obsidian no ChatCode\n")
        assertEquals("# ChatCode\n", shell("cat $dir/Projetos/ChatCode.md"))
        assertTrue(shell("cat $dir/Ideias.md").contains("usar o Obsidian"))
        assertTrue("o nome do arquivo tem que ficar .md: " + shell("ls $dir/Projetos"), shell("ls $dir/Projetos").trim() == "ChatCode.md")
        st.delete("CofreTeste/Projetos/ChatCode.md")
        assertTrue(shell("ls $dir/Projetos").isBlank())
        shell("rm -rf $dir")
    }
}
