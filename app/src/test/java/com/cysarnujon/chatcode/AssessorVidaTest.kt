package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.AdvisorLife
import com.cysarnujon.chatcode.core.MemoryAdvisorStore
import com.cysarnujon.chatcode.core.Money
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.permissionPreview
import java.time.LocalDate
import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Metas, hábitos, contas com lembrete e gastos do Assessor. Hoje é quarta, 30/12/2026, 10h. */
class AssessorVidaTest {
    private val phone = FakePhone()
    private var clock = LocalDateTime.of(2026, 12, 30, 10, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
    private val store = MemoryAdvisorStore()
    private val life = AdvisorLife(store, { phone }, { phone.zoneId }, { clock })
    private fun o(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }
    private fun at(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(phone.zoneId).toLocalDateTime()

    @Test fun dinheiroEmReais() {
        assertEquals(123456L, Money.parse("R$ 1.234,56"))
        assertEquals(12990L, Money.parse("129,90"))
        assertEquals(12990L, Money.parse("129.90"))
        assertEquals(120000L, Money.parse("1.200"))
        assertEquals(8900L, Money.parse("89"))
        assertEquals(4550L, Money.parse(45.5))
        assertNull(Money.parse("caro"))
        assertEquals("R$ 1.234,56", Money.show(123456))
        assertEquals("R$ 0,05", Money.show(5))
        assertEquals("R$ 1.000.000,00", Money.show(100_000_000))
    }

    @Test fun contaComLembreteAntesDoVencimentoEPagarPassaParaOProximoMes() {
        val r = JSONObject(life.saveBill(o("nome" to "Internet", "valor" to "119,90", "vencimento" to "10/01", "lembrar_dias_antes" to 3)))
        assertTrue(r.toString(), r.getBoolean("ok"))
        val id = r.getJSONObject("conta").getString("id")
        val rem = phone.reminders().single()
        assertEquals(LocalDateTime.of(2027, 1, 7, 9, 0), at(rem.at))
        assertEquals("Conta: Internet de R$ 119,90 vence em 10/01/2027", rem.text)
        assertEquals("vence em 11 dias (10/01/2027)", r.getJSONObject("conta").getString("situacao"))

        val p = JSONObject(life.payBill(o("id" to id)))
        assertEquals("10/02/2027", p.getString("proximo_vencimento"))
        val rem2 = phone.reminders().single()
        assertEquals("o lembrete antigo sai e entra o do próximo mês", LocalDateTime.of(2027, 2, 7, 9, 0), at(rem2.at))
        val sum = JSONObject(life.expenseSummary(JSONObject()))
        assertEquals("R$ 119,90", sum.getString("total"))
        assertEquals("Contas", sum.getJSONArray("por_categoria").getJSONObject(0).getString("categoria"))
        assertTrue(JSONObject(life.payBill(o("id" to id, "valor" to "125,00", "data" to "2027-01-09"))).getBoolean("ok"))
        assertEquals("2027-03-10", life.listBills(o("filtro" to "todas")).let { JSONObject(it).getJSONArray("contas").getJSONObject(0).getString("vencimento") })
    }

    @Test fun contaQueVenceLogoAvisaNoDiaEContaUnicaFicaPaga() {
        // Vence amanhã e o aviso de 3 dias antes já passou: avisa no próprio dia do vencimento.
        val r = JSONObject(life.saveBill(o("nome" to "IPVA", "valor" to "R$ 1.480,00", "vencimento" to "amanhã", "repetir" to "nenhum", "categoria" to "Carro")))
        assertEquals(LocalDateTime.of(2026, 12, 31, 9, 0), at(phone.reminders().single().at))
        assertTrue(r.getString("lembrete").startsWith("lembrete em"))
        val id = r.getJSONObject("conta").getString("id")
        life.payBill(o("id" to id))
        assertTrue("conta única paga não deixa lembrete", phone.reminders().isEmpty())
        assertTrue(JSONObject(life.payBill(o("id" to id))).getString("erro").contains("já está paga"))
        // Conta atrasada.
        JSONObject(life.saveBill(o("nome" to "Água", "valor" to "80", "vencimento" to "2026-12-20")))
        val list = JSONObject(life.listBills(JSONObject()))
        assertEquals(1, list.getInt("atrasadas"))
        assertEquals("R$ 80,00", list.getString("total_atrasado"))
        assertEquals("atrasada desde 20/12/2026", list.getJSONArray("contas").getJSONObject(0).getString("situacao"))
    }

    @Test fun metasComRitmo() {
        clock = LocalDateTime.of(2026, 7, 1, 10, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
        val id = JSONObject(life.saveGoal(o("titulo" to "Lançar o curso Modo Investidor", "area" to "Negócio", "prazo" to "2026-12-31", "proximo_passo" to "Gravar a aula 1"))).getJSONObject("meta").getString("id")
        clock = LocalDateTime.of(2026, 10, 1, 10, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
        life.saveGoal(o("id" to id, "progresso" to 20))
        val g = JSONObject(life.listGoals(JSONObject())).getJSONArray("metas").getJSONObject(0)
        assertTrue(g.getString("ritmo"), g.getString("ritmo").startsWith("atrás do ritmo"))
        life.saveGoal(o("id" to id, "progresso" to "60%"))
        assertEquals("no ritmo", JSONObject(life.listGoals(JSONObject())).getJSONArray("metas").getJSONObject(0).getString("ritmo"))
        life.saveGoal(o("id" to id, "situacao" to "concluída"))
        assertEquals(0, JSONObject(life.listGoals(JSONObject())).getInt("total"))
        assertEquals(1, JSONObject(life.listGoals(o("filtro" to "concluidas"))).getInt("total"))
    }

    @Test fun habitosComSequenciaESemana() {
        clock = LocalDateTime.of(2026, 12, 1, 8, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
        val read = JSONObject(life.saveHabit(o("nome" to "Ler 20 minutos", "frequencia" to "diario"))).getJSONObject("habito").getString("id")
        val gym = JSONObject(life.saveHabit(o("nome" to "Academia", "frequencia" to "3 por semana"))).getJSONObject("habito").getString("id")
        clock = LocalDateTime.of(2026, 12, 30, 10, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
        for (d in 20..29) life.markHabit(o("id" to read, "data" to "2026-12-%02d".format(d)))
        var h = JSONObject(life.listHabits(JSONObject())).getJSONArray("habitos").getJSONObject(0)
        assertEquals(10, h.getInt("sequencia_atual_dias"))
        assertEquals(false, h.getBoolean("feito_hoje"))
        assertEquals("✓✓✓✓✓✓·", h.getString("ultimos_7_dias"))
        life.markHabit(o("id" to read))
        h = JSONObject(life.listHabits(JSONObject())).getJSONArray("habitos").getJSONObject(0)
        assertEquals(11, h.getInt("sequencia_atual_dias"))
        assertTrue(JSONObject(life.markHabit(o("id" to read, "data" to "2027-01-05"))).getString("erro").contains("ainda não chegou"))
        // Academia: semana de 28/12 (segunda) a hoje.
        life.markHabit(o("id" to gym, "data" to "2026-12-28")); life.markHabit(o("id" to gym, "data" to "2026-12-29"))
        val g = JSONObject(life.listHabits(JSONObject())).getJSONArray("habitos").getJSONObject(1)
        assertEquals("2 de 3", g.getString("esta_semana"))
        assertEquals("3 por semana", g.getString("frequencia"))
    }

    @Test fun pedidoDePermissaoMostraOQueMuda() {
        val id = JSONObject(life.saveBill(o("nome" to "Luz", "valor" to "210,35", "vencimento" to "2027-01-15"))).getJSONObject("conta").getString("id")
        assertEquals("Marcar como paga: Luz\nDia: hoje\nTambém registra nos gastos.", permissionPreview("conta_pagar", o("id" to id).toString()) { life.nameOf(it) })
        assertEquals("Nova conta\nConta: Internet\nValor: 99,90\nVencimento: 2027-01-10\nLembrete no celular 3 dia(s) antes, às 09:00",
            permissionPreview("conta_salvar", o("nome" to "Internet", "valor" to "99,90", "vencimento" to "2027-01-10").toString()))
        assertEquals("Apagar conta: Luz", permissionPreview("assessor_apagar", o("tipo" to "conta", "id" to id).toString()) { life.nameOf(it) })
        for (f in listOf("meta_salvar", "habito_salvar", "habito_marcar", "conta_salvar", "conta_pagar", "gasto_registrar", "assessor_apagar"))
            assertEquals(f, ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy(f, mapOf(ToolNames.ASSESSOR_MUDAR to ToolPolicy.LIBERADA)))
        life.delete(o("tipo" to "conta", "id" to id))
        assertTrue("apagar a conta tira o lembrete", phone.reminders().isEmpty())
    }

    /** Dois anos de uso: 3.600 gastos, 20 contas, 6 metas e 8 hábitos com um ano de marcações. */
    @Test fun doisAnosDeDadosRespondemRapido() {
        val gastos = JSONArray()
        val cats = listOf("Mercado", "Transporte", "Lazer", "Saúde", "Casa", "Educação")
        var start = LocalDate.of(2025, 1, 1)
        var n = 0
        while (start <= LocalDate.of(2026, 12, 30)) {
            repeat(5) { k ->
                n++
                gastos.put(o("id" to "g$n", "descricao" to "Gasto $n", "valor_centavos" to (1000L + (n * 37) % 20000), "categoria" to cats[(n + k) % cats.size], "data" to start.toString()))
            }
            start = start.plusDays(1)
        }
        val habitos = JSONArray((1..8).map { i ->
            o("id" to "h$i", "nome" to "Hábito $i", "frequencia" to if (i % 3 == 0) "semanal" else "diario", "vezes_por_semana" to 3, "criado" to "2025-12-30",
                "feitos" to JSONArray((0 until 365).filter { (it + i) % 4 != 0 }.map { LocalDate.of(2026, 12, 30).minusDays(it.toLong()).toString() }))
        })
        store.save(o("gastos" to gastos, "habitos" to habitos))
        for (i in 1..20) life.saveBill(o("nome" to "Conta $i", "valor" to "${50 + i * 10},00", "vencimento" to LocalDate.of(2027, 1, 1).plusDays(i.toLong()).toString()))
        for (i in 1..6) life.saveGoal(o("titulo" to "Meta $i", "prazo" to "2027-0${i}-28", "progresso" to i * 10))
        val t0 = System.nanoTime()
        val sum = JSONObject(life.expenseSummary(JSONObject()))
        val bills = JSONObject(life.listBills(JSONObject()))
        val habits = JSONObject(life.listHabits(JSONObject()))
        val goals = JSONObject(life.listGoals(JSONObject()))
        val readMs = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        life.addExpense(o("descricao" to "Padaria", "valor" to "12,50", "categoria" to "mercado"))
        val writeMs = (System.nanoTime() - t1) / 1_000_000
        println("Assessor com dois anos de dados (${gastos.length()} gastos): ler tudo ${readMs} ms, registrar um gasto ${writeMs} ms")
        assertEquals(150, sum.getInt("lancamentos"))
        assertEquals(6, sum.getJSONArray("por_categoria").length())
        assertTrue(sum.has("projecao_do_mes") && sum.getJSONObject("mes_anterior").getString("total").startsWith("R$"))
        assertEquals(20, bills.getJSONArray("contas").length())
        assertEquals(8, habits.getInt("total"))
        assertEquals(6, goals.getInt("total"))
        assertTrue("ler tudo devia levar menos de 2 s: $readMs ms", readMs < 2000)
        assertTrue("registrar um gasto devia levar menos de 1 s: $writeMs ms", writeMs < 1000)
    }
}
