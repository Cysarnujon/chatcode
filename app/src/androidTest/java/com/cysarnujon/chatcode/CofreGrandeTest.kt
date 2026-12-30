package com.cysarnujon.chatcode

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.NotesTools
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.DeviceNoteStore
import com.cysarnujon.chatcode.data.Store
import java.io.File
import java.util.regex.Pattern
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cofre de tamanho real (600 notas em 30 pastas) escolhido pelo seletor do Android, como no celular.
 * Mede o tempo do jeito antigo (relendo o cofre a cada ferramenta) e do novo (com índice e notas guardados).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CofreGrandeTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private val dir = "/sdcard/Documents/CofreGrande"

    private fun shell(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private fun log(msg: String) = android.util.Log.i("ChatCodeTeste", msg).also { println(msg) }

    private fun makeVault() {
        shell("rm -rf $dir")
        val src = File(ctx.getExternalFilesDir(null), "CofreGrande").apply { deleteRecursively(); mkdirs() }
        File(src, ".obsidian").mkdirs(); File(src, ".obsidian/app.json").writeText("{}")
        for (i in 1..600) {
            val folder = File(src, "Pasta-${i % 30}").apply { mkdirs() }
            val body = buildString {
                append("---\ntags: [tag${i % 10}]\n---\n# Nota-$i\n")
                append("Ligada a [[Nota-${(i % 600) + 1}]] e [[Nota-${((i * 7) % 600) + 1}]].\n")
                repeat(12) { append("Linha $it da nota $i sobre ${if (i % 50 == 0) "renda fixa" else "assuntos gerais"} e planejamento.\n") }
            }
            File(folder, "Nota-$i.md").writeText(body)
        }
        shell("cp -r ${src.absolutePath} $dir")
        assertTrue("cópia do cofre: " + shell("ls $dir"), shell("ls $dir/Pasta-1").contains("Nota-1.md"))
    }

    private fun pickVault() {
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("abrir_menu").performClick()
        rule.onNodeWithTag("menu_pastas").performClick()
        rule.onNodeWithTag("adicionar_pasta").performClick()
        val device = UiDevice.getInstance(inst)
        var folder = device.wait(Until.findObject(By.text("CofreGrande")), 40_000)
        if (folder == null) { device.findObject(By.text(Pattern.compile("Documents|Documentos")))?.click(); folder = device.wait(Until.findObject(By.text("CofreGrande")), 15_000) }
        assertTrue("o seletor não mostrou o CofreGrande", folder != null)
        folder.click()
        device.wait(Until.findObject(By.text(Pattern.compile("(?i)use this folder|usar esta pasta"))), 10_000)!!.click()
        device.wait(Until.findObject(By.text(Pattern.compile("(?i)allow|permitir"))), 10_000)!!.click()
        rule.waitUntilAtLeastOneExists(hasTestTag("pasta:CofreGrande"), 15_000)
        scenario.close()
    }

    private fun steps(tools: NotesTools): List<String> = listOf(
        tools.list(JSONObject()),
        tools.search(JSONObject().put("busca", "renda fixa")),
        tools.read(JSONObject().put("caminho", "Nota-300")),
        tools.search(JSONObject().put("busca", "#tag5"))
    )

    private fun time(block: () -> Unit): Long { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1_000_000 }

    @Test fun cofreGrandeFicaRapidoComIndiceGuardado() {
        makeVault()
        pickVault()
        val folder = Store(ctx).folders.single()
        File(ctx.filesDir, "cache_notas").deleteRecursively()

        // Jeito antigo: cada ferramenta monta tudo de novo (sem cache).
        lateinit var oldOut: List<String>
        val oldMs = time { oldOut = steps(NotesTools({ DeviceNoteStore(ctx, listOf(folder), indexTtlMs = 0, cacheDir = null) })) }

        // Jeito novo: o mesmo cofre entre as ferramentas.
        val st = DeviceNoteStore(ctx, listOf(folder))
        val tools = NotesTools({ st })
        lateinit var newOut: List<String>
        val coldMs = time { newOut = steps(tools) }
        val warmMs = time { steps(tools) }
        // Abrindo o app de novo: o cache do disco já tem as notas.
        val st2 = DeviceNoteStore(ctx, listOf(folder))
        val reopenMs = time { steps(NotesTools({ st2 })) }
        log("Cofre de 600 notas: jeito antigo ${oldMs} ms; novo, primeira vez ${coldMs} ms; novo, de novo ${warmMs} ms; app reaberto ${reopenMs} ms")

        assertEquals(JSONObject(oldOut[0]).getInt("total"), JSONObject(newOut[0]).getInt("total"))
        assertEquals(600, JSONObject(newOut[0]).getInt("total"))
        assertEquals(JSONObject(oldOut[1]).getInt("encontrados"), JSONObject(newOut[1]).getInt("encontrados"))
        assertEquals(12 * 12, JSONObject(newOut[1]).getInt("encontrados"))
        assertEquals(JSONObject(oldOut[2]).getJSONArray("notas_que_apontam_para_esta").length(), JSONObject(newOut[2]).getJSONArray("notas_que_apontam_para_esta").length())
        assertEquals(60, JSONObject(newOut[3]).getInt("encontrados"))
        assertTrue("a segunda rodada devia ser bem mais rápida (antigo $oldMs ms, novo $warmMs ms)", warmMs * 5 < oldMs)
        assertTrue("com o app reaberto também (antigo $oldMs ms, reaberto $reopenMs ms)", reopenMs * 2 < oldMs)

        // Mudança feita fora do app (como no Obsidian) aparece na hora ao ler a nota.
        shell("cp $dir/Pasta-1/Nota-31.md $dir/Pasta-0/Nota-300.md")
        val after = JSONObject(tools.read(JSONObject().put("caminho", "Nota-300"))).getString("conteudo")
        assertTrue("devia ler a versão nova da nota: ${after.take(60)}", after.contains("# Nota-31"))

        // Gravação do app atualiza só aquele arquivo e a busca já acha o texto novo.
        tools.edit(JSONObject().put("arquivos", JSONArray().put(JSONObject().put("caminho", "Nota-5").put("acrescentar", "palavra-unica-xyz"))))
        val found = JSONObject(tools.search(JSONObject().put("busca", "palavra-unica-xyz")))
        assertEquals(1, found.getInt("encontrados"))
        assertTrue(shell("cat $dir/Pasta-5/Nota-5.md").contains("palavra-unica-xyz"))
        st.close(); st2.close()
    }

    @Test fun conversaMostraLendoOCofre() {
        makeVault()
        pickVault()
        File(ctx.filesDir, "cache_notas").deleteRecursively()
        val server = MockWebServer(); server.start()
        try {
            val store = Store(ctx)
            val fake = Provider("teste_local", "Modelo de teste", server.url("/v1").toString().trimEnd('/'), listOf("falso"))
            store.saveProviders(DEFAULT_PROVIDERS + fake)
            store.activeProviderId = fake.id; store.activeModel = "falso"; store.activeAgentId = "obsidian"
            fun sse(o: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $o\n\ndata: [DONE]\n\n")
            server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
                JSONObject().put("index", 0).put("id", "c1").put("type", "function").put("function", JSONObject().put("name", "notas_buscar").put("arguments", JSONObject().put("busca", "renda fixa").toString()))
            )))))))
            server.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Achei 12 notas."))))))
            File(ctx.filesDir, "conversas.json").delete()
            val scenario = ActivityScenario.launch(MainActivity::class.java)
            rule.onNodeWithTag("campo_mensagem").performTextInput("Quais notas falam de renda fixa?")
            val t0 = System.currentTimeMillis()
            rule.onNode(hasContentDescription("Enviar")).performClick()
            var sawReading = false
            try {
                rule.waitUntil(90_000) {
                    if (rule.onAllNodesWithTag("lendo_cofre", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) sawReading = true
                    rule.onAllNodes(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro"))).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                log("Tela quando falhou: " + rule.onRoot(useUnmergedTree = true).printToString(maxDepth = 30).take(6000))
                throw e
            }
            log("Conversa com busca no cofre de 600 notas: ${System.currentTimeMillis() - t0} ms; aviso Lendo o cofre visto: $sawReading")
            rule.onNodeWithTag("ferramenta:notas_buscar:ok", useUnmergedTree = true).assertExists()
            scenario.close()
        } finally { server.shutdown(); shell("rm -rf $dir") }
    }
}
