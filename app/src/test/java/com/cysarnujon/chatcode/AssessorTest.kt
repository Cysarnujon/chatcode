package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.ASSESSOR_INSTRUCOES
import com.cysarnujon.chatcode.core.AdvisorTools
import com.cysarnujon.chatcode.core.CalendarEvent
import com.cysarnujon.chatcode.core.DEFAULT_AGENTS
import com.cysarnujon.chatcode.core.MemoryAdvisorStore
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.permissionPreview
import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssessorTest {
    private val phone = FakePhone()
    private var clock = LocalDateTime.of(2026, 12, 30, 10, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
    private val store = MemoryAdvisorStore()
    private val tools = AdvisorTools(store, { phone }, { phone.zoneId }, { clock })
    private fun id(r: String) = JSONObject(r).getJSONObject("tarefa").getString("id")

    @Test fun ordemDoQueFazerPrimeiro() {
        tools.create(JSONObject().put("titulo", "Ler livro").put("prioridade", "baixa"))
        tools.create(JSONObject().put("titulo", "Declarar imposto").put("prioridade", "alta").put("prazo", "2027-04-30"))
        tools.create(JSONObject().put("titulo", "Pagar boleto").put("prioridade", "media").put("prazo", "2026-12-28"))
        tools.create(JSONObject().put("titulo", "Gravar aula").put("prioridade", "urgente").put("prazo", "amanhã"))
        val list = JSONObject(tools.list(JSONObject())).getJSONArray("tarefas")
        val order = (0 until list.length()).map { list.getJSONObject(it).getString("titulo") }
        assertEquals(listOf("Pagar boleto", "Gravar aula", "Declarar imposto", "Ler livro"), order)
        assertEquals("atrasada desde 2026-12-28", list.getJSONObject(0).getString("situacao"))
        assertEquals("vence amanhã", list.getJSONObject(1).getString("situacao"))
        assertTrue(JSONObject(tools.create(JSONObject().put("titulo", "x").put("prioridade", "talvez"))).getString("erro").contains("alta, media ou baixa"))
    }

    @Test fun concluirMudarEApagar() {
        val t = id(tools.create(JSONObject().put("titulo", "Enviar proposta")))
        val u = JSONObject(tools.update(JSONObject().put("id", t).put("situacao", "feita")))
        assertEquals("feita", u.getJSONObject("tarefa").getString("situacao"))
        assertEquals(0, JSONObject(tools.list(JSONObject())).getInt("total"))
        assertEquals(1, JSONObject(tools.list(JSONObject().put("filtro", "feitas"))).getInt("total"))
        tools.update(JSONObject().put("id", t).put("situacao", "aberta").put("prazo", "hoje").put("prioridade", "alta"))
        assertEquals("vence hoje", JSONObject(tools.list(JSONObject())).getJSONArray("tarefas").getJSONObject(0).getString("situacao"))
        assertEquals("Enviar proposta", JSONObject(tools.delete(JSONObject().put("id", t))).getString("apagada"))
        assertTrue(JSONObject(tools.update(JSONObject().put("id", "nao"))).getString("erro").contains("tarefas_listar"))
    }

    @Test fun planoDoDiaComAgendaEHorariosLivres() {
        val z = phone.zoneId
        fun ms(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 30, h, m).atZone(z).toInstant().toEpochMilli()
        phone.events += CalendarEvent(1, "Reunião", ms(11), ms(12), false, "", "", "Pessoal")
        phone.events += CalendarEvent(2, "Dentista", ms(15), ms(16, 30), false, "", "", "Pessoal")
        tools.create(JSONObject().put("titulo", "Estudar renda fixa").put("prioridade", "alta").put("prazo", "hoje"))
        val p = JSONObject(tools.plan(JSONObject()))
        assertTrue(p.getString("periodo").contains("quarta-feira"))
        assertEquals(2, p.getJSONArray("compromissos").length())
        assertEquals(listOf("10:00–11:00", "12:00–15:00", "16:30–20:00"), (0 until p.getJSONArray("horarios_livres").length()).map { p.getJSONArray("horarios_livres").getString(it) })
        assertEquals("Estudar renda fixa (2026-12-30)", p.getJSONArray("prazos_no_periodo").getString(0))
        val w = JSONObject(tools.plan(JSONObject().put("periodo", "semana")))
        assertEquals("semana de 2026-12-30 a 2027-01-03", w.getString("periodo"))
        phone.calendarAllowed = false
        assertTrue(JSONObject(tools.plan(JSONObject())).getString("aviso").contains("aba Celular"))
    }

    @Test fun revisaoDaSemana() {
        val a = id(tools.create(JSONObject().put("titulo", "Feita na semana")))
        tools.update(JSONObject().put("id", a).put("situacao", "feita"))
        tools.create(JSONObject().put("titulo", "Atrasada").put("prazo", "2026-12-20"))
        tools.create(JSONObject().put("titulo", "Próxima").put("prazo", "2027-01-04"))
        val r = JSONObject(tools.review(JSONObject()))
        assertEquals("Feita na semana", r.getJSONArray("feitas").getString(0))
        assertEquals("Atrasada", r.getJSONArray("atrasadas").getJSONObject(0).getString("titulo"))
        assertEquals("Próxima", r.getJSONArray("proximos_prazos").getJSONObject(0).getString("titulo"))
        assertEquals(3, r.getInt("tarefas_criadas"))
    }

    @Test fun agenteAssessorComOTextoAprovadoEMudancasPedemOSim() {
        val a = DEFAULT_AGENTS.first { it.id == "assessor" }
        assertTrue(a.instructions.startsWith("Você é o assessor pessoal e conselheiro estratégico de Fernando."))
        assertTrue(a.instructions.contains("Diagnóstico, Análise, Alternativas, Recomendação e Próximo passo"))
        assertTrue(a.instructions.endsWith("aumentar a qualidade do pensamento e das decisões dele."))
        assertEquals(ASSESSOR_INSTRUCOES, a.instructions)
        assertTrue(ToolNames.ASSESSOR_MUDAR in a.tools && ToolNames.CELULAR_MUDAR in a.tools && ToolNames.PASTAS_LER in a.tools)
        for (f in listOf("tarefa_criar", "tarefa_atualizar", "tarefa_apagar"))
            assertEquals(f, ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy(f, mapOf(ToolNames.ASSESSOR_MUDAR to ToolPolicy.LIBERADA)))
        assertEquals("Tarefa: Pagar\nPrioridade: alta\nPrazo: hoje", permissionPreview("tarefa_criar", JSONObject().put("titulo", "Pagar").put("prioridade", "alta").put("prazo", "hoje").toString()))
    }

    @Test fun pedidoDePermissaoMostraQualTarefaMuda() {
        val t = id(tools.create(JSONObject().put("titulo", "Gravar aula 3 do curso").put("prioridade", "alta")))
        val change = permissionPreview("tarefa_atualizar", JSONObject().put("id", t).put("situacao", "feita").toString()) { tools.titleOf(it) }
        assertEquals("Tarefa: Gravar aula 3 do curso\nSituação: feita", change)
        assertEquals("Apagar a tarefa: Gravar aula 3 do curso", permissionPreview("tarefa_apagar", JSONObject().put("id", t).toString()) { tools.titleOf(it) })
        assertTrue(com.cysarnujon.chatcode.core.advisorWorkflow(setOf("planejar"), "2026-12-30T10:00").contains("planejar"))
        assertEquals("", com.cysarnujon.chatcode.core.advisorWorkflow(setOf("calculadora"), "2026-12-30T10:00"))
    }

    /** Uso de verdade: 500 tarefas (um ano de uso) e uma semana cheia de compromissos. */
    @Test fun quinhentasTarefasRespondemRapido() {
        val start = System.nanoTime()
        for (i in 1..500) {
            val due = if (i % 4 == 0) "" else java.time.LocalDate.of(2026, 12, 30).plusDays((i % 60 - 20).toLong()).toString()
            tools.create(JSONObject().put("titulo", "Tarefa $i").put("prioridade", listOf("alta", "media", "baixa")[i % 3]).put("prazo", due).put("projeto", "Projeto ${i % 8}"))
        }
        for (i in 1..200 step 2) {
            val list = tools.tasks()
            tools.update(JSONObject().put("id", list[i].id).put("situacao", "feita"))
        }
        val createMs = (System.nanoTime() - start) / 1_000_000
        for (d in 0..6) for (h in listOf(9, 14, 17)) phone.events += CalendarEvent((d * 10 + h).toLong(), "Compromisso $d-$h",
            LocalDateTime.of(2026, 12, 30, h, 0).plusDays(d.toLong()).atZone(phone.zoneId).toInstant().toEpochMilli(),
            LocalDateTime.of(2026, 12, 30, h + 1, 0).plusDays(d.toLong()).atZone(phone.zoneId).toInstant().toEpochMilli(), false, "", "", "Pessoal")
        val t0 = System.nanoTime()
        val list = JSONObject(tools.list(JSONObject()))
        val day = JSONObject(tools.plan(JSONObject()))
        val week = JSONObject(tools.plan(JSONObject().put("periodo", "semana")))
        val review = JSONObject(tools.review(JSONObject()))
        val readMs = (System.nanoTime() - t0) / 1_000_000
        println("Assessor com 500 tarefas: criar e concluir ${createMs} ms; listar, planejar o dia e a semana e revisar ${readMs} ms")
        assertEquals(400, list.getInt("total"))
        assertEquals(100, list.getJSONArray("tarefas").length())
        assertTrue(list.getJSONArray("tarefas").getJSONObject(0).getString("situacao").startsWith("atrasada desde"))
        assertEquals(listOf("10:00–14:00", "15:00–17:00", "18:00–20:00"), (0 until day.getJSONArray("horarios_livres").length()).map { day.getJSONArray("horarios_livres").getString(it) })
        assertEquals(3, day.getJSONArray("compromissos").length())
        assertEquals(15, week.getJSONArray("compromissos").length())
        assertEquals(100, review.getJSONArray("feitas").length())
        assertTrue("devia responder em menos de 1,5 s: $readMs ms", readMs < 1500)
    }
}
