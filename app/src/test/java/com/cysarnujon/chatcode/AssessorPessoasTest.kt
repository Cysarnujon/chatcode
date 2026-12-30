package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.AdvisorPeople
import com.cysarnujon.chatcode.core.Contact
import com.cysarnujon.chatcode.core.ContactsSource
import com.cysarnujon.chatcode.core.DEFAULT_AGENTS
import com.cysarnujon.chatcode.core.MemoryAdvisorStore
import com.cysarnujon.chatcode.core.TimeText
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.permissionPreview
import java.time.LocalDateTime
import java.time.MonthDay
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeContacts(val list: List<Contact>, var allowed: Boolean = true) : ContactsSource {
    override fun search(query: String, limit: Int) = if (!allowed) null else list.filter { it.name.contains(query, true) }.take(limit)
    override fun birthdays() = if (!allowed) null else list.filter { it.birthday != null }
}

/** Rascunhos, comparação, contatos e datas importantes. Hoje é quarta, 30/12/2026, 10h. */
class AssessorPessoasTest {
    private val phone = FakePhone()
    private val clock = LocalDateTime.of(2026, 12, 30, 10, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
    private val store = MemoryAdvisorStore()
    private val contacts = FakeContacts(listOf(
        Contact(1, "Ana Souza", listOf("+55 11 99999-0001"), listOf("ana@exemplo.com"), MonthDay.of(1, 3), 1990),
        Contact(2, "Bruno Lima", listOf("+55 11 98888-0002"), emptyList(), MonthDay.of(2, 20)),
        Contact(3, "Carla Dias", emptyList(), listOf("carla@exemplo.com"))
    ))
    private val people = AdvisorPeople(store, { contacts }, { phone }, { phone.zoneId }, { clock })
    private fun o(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }
    private fun at(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(phone.zoneId).toLocalDateTime()

    @Test fun rascunhoNaoEnviaNada() {
        val r = JSONObject(people.draft(o("texto" to "Oi Ana, tudo bem? Podemos remarcar para sexta?", "para" to "Ana Souza")))
        assertEquals("whatsapp", r.getJSONObject("rascunho").getString("canal"))
        assertTrue(r.getString("aviso").contains("Nada foi enviado"))
        assertTrue(JSONObject(people.draft(o("para" to "Ana"))).has("erro"))
        assertEquals(ToolPolicy.LIBERADA, ToolNames.effectivePolicy("rascunho_mensagem", emptyMap()))
    }

    @Test fun compararOpcoesComPesos() {
        val r = JSONObject(people.compare(o(
            "opcoes" to JSONArray(listOf("Tesouro Selic", "CDB 110%", "Poupança")),
            "criterios" to JSONArray().put(o("nome" to "Rendimento", "peso" to 3)).put(o("nome" to "Liquidez", "peso" to 2)).put(o("nome" to "Segurança", "peso" to 3)),
            "notas" to o("Tesouro Selic" to JSONArray(listOf(7, 9, 10)), "CDB 110%" to JSONArray(listOf(8, 6, 9)), "Poupança" to JSONArray(listOf(4, 10, 9)))
        )))
        val rank = r.getJSONArray("ranking")
        assertEquals("Tesouro Selic", rank.getJSONObject(0).getString("opcao"))
        assertEquals(8.6, rank.getJSONObject(0).getDouble("nota_final"), 0.01)
        assertEquals(7.9, rank.getJSONObject(1).getDouble("nota_final"), 0.01)
        assertTrue(r.getString("tabela_markdown").startsWith("| Opção | Rendimento (peso 3) | Liquidez (peso 2) | Segurança (peso 3) | Nota final |"))
        assertTrue(r.getString("leitura").startsWith("Tesouro Selic ganha"))
        assertTrue(JSONObject(people.compare(o("opcoes" to JSONArray(listOf("A", "B")), "criterios" to JSONArray(listOf("x")), "notas" to o("A" to JSONArray(listOf(5)))))).getString("erro").contains("\"B\""))
        assertTrue(JSONObject(people.compare(o("opcoes" to JSONArray(listOf("A", "B")), "criterios" to JSONArray(listOf("x")), "notas" to o("A" to JSONArray(listOf(11)), "B" to JSONArray(listOf(1)))))).getString("erro").contains("0 a 10"))
    }

    @Test fun contatosSoComPermissao() {
        val r = JSONObject(people.searchContacts(o("nome" to "ana")))
        val ana = r.getJSONArray("contatos").getJSONObject(0)
        assertEquals("Ana Souza", ana.getString("nome"))
        assertEquals("03/01", ana.getString("aniversario"))
        assertEquals(4, ana.getInt("proximo_aniversario_em_dias"))
        assertEquals(37, ana.getInt("vai_fazer_anos"))
        contacts.allowed = false
        assertTrue(JSONObject(people.searchContacts(o("nome" to "ana"))).getString("erro").contains("Permitir contatos"))
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("contatos_buscar", emptyMap()))
        assertTrue(ToolNames.CONTATOS in DEFAULT_AGENTS.first { it.id == "assessor" }.tools)
    }

    @Test fun dataImportanteComLembreteTodoAno() {
        val r = JSONObject(people.saveDate(o("nome" to "Mãe", "data" to "15/03/1960", "lembrar_dias_antes" to 2, "notas" to "Gosta de orquídeas")))
        assertTrue(r.toString(), r.getBoolean("ok"))
        val rem = phone.reminders().single()
        assertEquals(LocalDateTime.of(2027, 3, 13, 9, 0), at(rem.at))
        assertEquals("anual", rem.repeat)
        assertEquals("Aniversário de Mãe em 15/03", rem.text)
        assertEquals(67, r.getJSONObject("data").getInt("anos"))
        // Depois de tocar, o próximo é no ano seguinte.
        assertEquals(LocalDateTime.of(2028, 3, 13, 9, 0), at(TimeText.next(rem.at, "anual", phone.zoneId, rem.at)!!))

        val up = JSONObject(people.upcoming(o("dias" to 90)))
        val names = (0 until up.getJSONArray("datas").length()).map { up.getJSONArray("datas").getJSONObject(it).getString("nome") }
        assertEquals(listOf("Ana Souza", "Bruno Lima", "Mãe"), names)
        assertEquals("contatos", up.getJSONArray("datas").getJSONObject(0).getString("origem"))
        val id = r.getJSONObject("data").getString("id")
        assertEquals("Apagar a data: Mãe", permissionPreview("data_apagar", o("id" to id).toString()) { people.nameOf(it) })
        people.deleteDate(o("id" to id))
        assertTrue(phone.reminders().isEmpty())
        contacts.allowed = false
        assertTrue(JSONObject(people.upcoming(JSONObject())).getString("aviso").contains("Permitir contatos"))
    }

    @Test fun doisMilContatosRespondemRapido() {
        val many = (1..2000).map { Contact(it.toLong(), "Pessoa $it", listOf("+55 11 9$it"), emptyList(), MonthDay.of(it % 12 + 1, it % 28 + 1), 1950 + it % 50) }
        val big = AdvisorPeople(store, { FakeContacts(many) }, { phone }, { phone.zoneId }, { clock })
        val t0 = System.nanoTime()
        val up = JSONObject(big.upcoming(o("dias" to 30)))
        val found = JSONObject(big.searchContacts(o("nome" to "Pessoa 19")))
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("Assessor com 2.000 contatos: datas dos próximos 30 dias e busca em $ms ms")
        assertTrue(up.getInt("total") in 100..250)
        assertEquals(10, found.getInt("encontrados"))
        assertTrue("$ms ms", ms < 1500)
    }
}
