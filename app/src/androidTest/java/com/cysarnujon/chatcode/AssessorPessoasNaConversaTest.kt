package com.cysarnujon.chatcode

import android.Manifest
import android.content.ClipboardManager
import android.content.ContentProviderOperation
import android.provider.ContactsContract
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.cysarnujon.chatcode.core.AdvisorPeople
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.AndroidContacts
import com.cysarnujon.chatcode.data.AndroidPhone
import com.cysarnujon.chatcode.data.FileAdvisorStore
import com.cysarnujon.chatcode.data.Store
import java.io.File
import java.time.LocalDate
import java.util.regex.Pattern
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Contatos, datas importantes, rascunhos e comparação como o Fernando vai usar: 300 contatos de verdade na agenda do Android,
 * o pedido de permissão do Android na aba Celular, e a conversa com o Assessor.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AssessorPessoasNaConversaTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var server: MockWebServer? = null
    private val file get() = File(ctx.filesDir, "assessor.json")
    private val prefix = "Teste Assessor"

    private fun log(msg: String) = android.util.Log.i("ChatCodeTeste", msg).also { println(msg) }
    private fun o(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }

    /** Grava contatos de verdade na agenda do Android (com a permissão do shell, só no teste). */
    private fun insertContacts(n: Int) {
        inst.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CONTACTS, Manifest.permission.READ_CONTACTS)
        try {
            val today = LocalDate.now()
            for (chunk in (1..n).chunked(50)) {
                val ops = ArrayList<ContentProviderOperation>()
                for (i in chunk) {
                    val back = ops.size
                    ops += ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                        .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null).withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build()
                    ops += ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, back)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, "$prefix $i").build()
                    ops += ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, back)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, "+55 11 9%04d-%04d".format(i, i)).build()
                    // Aniversários espalhados pelo ano; o contato 1 faz anos daqui a 5 dias.
                    val bday = if (i == 1) today.plusDays(5).withYear(1985) else LocalDate.of(1970 + i % 40, 1, 1).plusDays((i * 7L) % 365)
                    ops += ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, back)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Event.TYPE, ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY)
                        .withValue(ContactsContract.CommonDataKinds.Event.START_DATE, bday.toString()).build()
                }
                ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            }
        } finally { inst.uiAutomation.dropShellPermissionIdentity() }
    }

    private fun deleteContacts() {
        inst.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CONTACTS, Manifest.permission.READ_CONTACTS)
        try {
            ctx.contentResolver.delete(ContactsContract.RawContacts.CONTENT_URI.buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build(),
                "${ContactsContract.RawContacts._ID} IN (SELECT ${ContactsContract.Data.RAW_CONTACT_ID} FROM view_data WHERE ${ContactsContract.Data.DISPLAY_NAME} LIKE ?)", arrayOf("$prefix%"))
        } catch (e: Exception) {
            // Sem a subconsulta: apaga um por um.
            val ids = mutableListOf<Long>()
            ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI, arrayOf(ContactsContract.RawContacts._ID),
                "${ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY} LIKE ?", arrayOf("$prefix%"), null)?.use { c -> while (c.moveToNext()) ids += c.getLong(0) }
            ids.forEach { ctx.contentResolver.delete(ContactsContract.RawContacts.CONTENT_URI.buildUpon().appendPath(it.toString())
                .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build(), null, null) }
        } finally { inst.uiAutomation.dropShellPermissionIdentity() }
    }

    @Before fun setUp() {
        (ctx.applicationContext as ChatCodeApp).viewModelStore.clear()
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        File(ctx.filesDir, "conversas.json").delete()
        file.delete()
    }

    @After fun tearDown() {
        scenario?.close(); server?.shutdown()
        val phone = AndroidPhone(ctx)
        phone.reminders().forEach { phone.deleteReminder(it.id) }
        file.delete()
        (ctx.applicationContext as ChatCodeApp).viewModelStore.clear()
    }

    @Test fun a_permitirContatosNaAbaCelular() {
        if (AndroidPhone.hasPermission(ctx, Manifest.permission.READ_CONTACTS)) { log("Contatos já estavam permitidos neste emulador"); return }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("abrir_menu").performClick()
        rule.onNodeWithTag("menu_celular").performClick()
        rule.onNodeWithTag("estado_contatos").performScrollTo().assertExists()
        rule.onNode(hasText("Ainda não permitidos")).assertExists()
        rule.onNodeWithTag("permitir_contatos").performScrollTo().performClick()
        val device = UiDevice.getInstance(inst)
        device.wait(Until.findObject(By.text(Pattern.compile("(?i)allow|permitir"))), 15_000)!!.click()
        rule.waitUntil(15_000) { rule.onAllNodes(hasText("Permitidos")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(AndroidPhone.hasPermission(ctx, Manifest.permission.READ_CONTACTS))
    }

    @Test fun b_trezentosContatosDeVerdade() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.READ_CONTACTS)
        deleteContacts()
        val t0 = System.currentTimeMillis()
        insertContacts(300)
        log("Gravar 300 contatos na agenda do emulador: ${System.currentTimeMillis() - t0} ms")
        try {
            val people = AdvisorPeople(FileAdvisorStore(file), { AndroidContacts(ctx) }, { AndroidPhone(ctx) })
            var t = System.nanoTime()
            val found = JSONObject(people.searchContacts(o("nome" to "$prefix 1")))
            val searchMs = (System.nanoTime() - t) / 1_000_000
            t = System.nanoTime()
            val up = JSONObject(people.upcoming(o("dias" to 30)))
            val upMs = (System.nanoTime() - t) / 1_000_000
            log("Assessor com 300 contatos: buscar $searchMs ms, aniversários dos próximos 30 dias $upMs ms (${up.getInt("total")} datas)")
            assertEquals(10, found.getInt("encontrados"))
            val first = (0 until found.getJSONArray("contatos").length()).map { found.getJSONArray("contatos").getJSONObject(it) }.first { it.getString("nome") == "$prefix 1" }
            assertEquals("+55 11 90001-0001", first.getJSONArray("telefones").getString(0))
            assertEquals(5, first.getInt("proximo_aniversario_em_dias"))
            val names = (0 until up.getJSONArray("datas").length()).map { up.getJSONArray("datas").getJSONObject(it).getString("nome") }
            assertTrue(names.toString(), "$prefix 1" in names)
            assertTrue(up.getInt("total") in 15..60)
            assertTrue("buscar demorou $searchMs ms", searchMs < 2000)
            assertTrue("aniversários demoraram $upMs ms", upMs < 3000)
        } finally { deleteContacts() }
    }

    @Test fun c_conversaContatoRascunhoDataEComparacao() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.READ_CONTACTS)
        deleteContacts(); insertContacts(5)
        val srv = MockWebServer().also { server = it; it.start() }
        try {
            val store = Store(ctx)
            val fake = Provider("teste_local", "Modelo de teste", srv.url("/v1").toString().trimEnd('/'), listOf("falso"))
            store.saveProviders(DEFAULT_PROVIDERS + fake)
            store.activeProviderId = fake.id; store.activeModel = "falso"
            fun sse(o: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $o\n\ndata: [DONE]\n\n")
            fun call(id: String, name: String, args: JSONObject) = sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
                JSONObject().put("index", 0).put("id", id).put("function", JSONObject().put("name", name).put("arguments", args.toString()))))))))
            val draft = "Oi! Feliz aniversário adiantado. Vamos almoçar no sábado?"
            srv.enqueue(call("c1", "contatos_buscar", o("nome" to "$prefix 1")))
            srv.enqueue(call("c2", "data_salvar", o("nome" to "$prefix 1", "data" to "15/03", "lembrar_dias_antes" to 2, "notas" to "Gosta de livros")))
            srv.enqueue(call("c3", "comparar_opcoes", o("opcoes" to JSONArray(listOf("Livro", "Jantar")),
                "criterios" to JSONArray().put(o("nome" to "Preço", "peso" to 2)).put(o("nome" to "Gosto dele", "peso" to 3)),
                "notas" to o("Livro" to JSONArray(listOf(9, 9)), "Jantar" to JSONArray(listOf(5, 7))))))
            srv.enqueue(call("c4", "rascunho_mensagem", o("texto" to draft, "para" to "$prefix 1", "canal" to "whatsapp")))
            srv.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Anotei a data e deixei a mensagem pronta."))))))

            scenario = ActivityScenario.launch(MainActivity::class.java)
            rule.onNodeWithTag("seletor_agente").performClick()
            rule.onNodeWithTag("agente:Assessor").performClick()
            rule.onNodeWithTag("campo_mensagem").performTextInput("Anote o aniversário do meu amigo, me ajude a escolher o presente e escreva uma mensagem para ele")
            rule.onNode(hasContentDescription("Enviar")).performClick()

            // Ler os contatos pede o sim.
            rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 60_000)
            assertTrue(rule.onAllNodes(hasText("Buscar nos contatos", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            rule.onNode(hasText("Permitir")).performClick()
            rule.waitUntil(60_000) { rule.onAllNodes(hasText("Nova data importante", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(AndroidPhone(ctx).reminders().isEmpty())
            rule.onNode(hasText("Permitir")).performClick()
            rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
            for (t in listOf("contatos_buscar", "data_salvar", "comparar_opcoes", "rascunho_mensagem")) rule.onNodeWithTag("ferramenta:$t:ok", useUnmergedTree = true).assertExists()

            val rem = AndroidPhone(ctx).reminders().single()
            assertEquals("anual", rem.repeat)
            assertEquals("Aniversário de $prefix 1 em 15/03", rem.text)

            // O rascunho aparece com Copiar e Compartilhar, e nada foi enviado.
            rule.onNodeWithTag("rascunho", useUnmergedTree = true).assertExists()
            rule.onNodeWithTag("rascunho_texto", useUnmergedTree = true).assertExists()
            rule.onNodeWithTag("copiar_rascunho", useUnmergedTree = true).performClick()
            var clip = ""
            inst.runOnMainSync { clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty() }
            assertEquals(draft, clip)
            rule.onNodeWithTag("compartilhar_rascunho", useUnmergedTree = true).performClick()
            val device = UiDevice.getInstance(inst)
            val chooser = device.wait(Until.findObject(By.text(Pattern.compile("Enviar com|Share|Compartilhar"))), 10_000)
            assertTrue("devia abrir a escolha do app para enviar", chooser != null)
            device.pressBack()

            repeat(3) { srv.takeRequest() }
            val fourth = srv.takeRequest().body.readUtf8()
            assertTrue("a comparação devia ir para o modelo: ${fourth.takeLast(600)}", fourth.contains("Livro ganha"))
        } finally { deleteContacts() }
    }
}
