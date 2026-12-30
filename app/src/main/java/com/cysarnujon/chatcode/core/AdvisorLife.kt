package com.cysarnujon.chatcode.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import org.json.JSONArray
import org.json.JSONObject

/** Dinheiro em centavos, para as contas não errarem por arredondamento. */
object Money {
    /** Aceita "R$ 1.234,56", "1234,56", "1234.56", "1.234" e "89". Devolve centavos, ou null. */
    fun parse(raw: Any?): Long? {
        if (raw is Number) return Math.round(raw.toDouble() * 100)
        var t = raw?.toString()?.trim().orEmpty().replace("R$", "").replace("\u00A0", "").replace(" ", "")
        if (t.isEmpty()) return null
        val negative = t.startsWith("-")
        t = t.removePrefix("-")
        t = when {
            t.contains(',') -> t.replace(".", "").replace(',', '.')
            Regex("""\d{1,3}(\.\d{3})+""").matches(t) -> t.replace(".", "")
            else -> t
        }
        val v = t.toBigDecimalOrNull() ?: return null
        val cents = v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
        return if (negative) -cents else cents
    }

    /** 123456 -> "R$ 1.234,56" */
    fun show(cents: Long): String {
        val neg = cents < 0
        val abs = kotlin.math.abs(cents)
        val reais = (abs / 100).toString().reversed().chunked(3).joinToString(".").reversed()
        return (if (neg) "-" else "") + "R$ " + reais + "," + (abs % 100).toString().padStart(2, '0')
    }
}

/**
 * O resto do Assessor: metas, hábitos, contas com lembrete antes do vencimento e gastos.
 * Tudo fica no mesmo arquivo do celular das tarefas.
 */
class AdvisorLife(
    private val store: AdvisorStore,
    private val phone: () -> PhoneActions? = { null },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()
    private fun today(): LocalDate = java.time.Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
    private fun br(d: LocalDate) = "%02d/%02d/%d".format(d.dayOfMonth, d.monthValue, d.year)

    private fun list(key: String): MutableList<JSONObject> {
        val arr = store.load().optJSONArray(key) ?: return mutableListOf()
        return (0 until arr.length()).map { arr.getJSONObject(it) }.toMutableList()
    }

    private fun save(key: String, items: List<JSONObject>) {
        val data = store.load()
        data.put(key, JSONArray(items))
        store.save(data)
    }

    private fun parseDate(raw: String, default: LocalDate? = null): LocalDate? {
        val t = raw.trim().lowercase()
        if (t.isEmpty()) return default
        return when (t) {
            "hoje" -> today()
            "amanhã", "amanha" -> today().plusDays(1)
            "ontem" -> today().minusDays(1)
            else -> runCatching { LocalDate.parse(t.take(10)) }.getOrNull()
                ?: Regex("""(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?""").matchEntire(t)?.let { m ->
                    val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
                    val d = runCatching { LocalDate.of(y ?: today().year, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
                    // "10/01" sem ano: o próximo 10/01, para um vencimento no começo do ano que vem.
                    if (d != null && y == null && d < today().minusDays(15)) d.plusYears(1) else d
                }
        }
    }

    private fun dueText(d: LocalDate): String {
        val days = ChronoUnit.DAYS.between(today(), d)
        return when {
            days < 0 -> "atrasada desde ${br(d)}"
            days == 0L -> "vence hoje"
            days == 1L -> "vence amanhã"
            else -> "vence em $days dias (${br(d)})"
        }
    }

    // ---------------- Metas ----------------

    fun saveGoal(args: JSONObject): String {
        val goals = list("metas")
        val id = args.optString("id").trim()
        val old = goals.firstOrNull { it.getString("id") == id }
        if (id.isNotEmpty() && old == null) return err("Não achei a meta $id. Veja os ids com metas_listar.")
        val g = old ?: JSONObject().put("id", "m" + newId().take(7)).put("criada", today().toString()).put("progresso", 0).put("situacao", "ativa")
        val title = args.optString("titulo").trim()
        if (old == null && title.isEmpty()) return err("Diga o título da meta.")
        if (title.isNotEmpty()) g.put("titulo", title)
        if (args.has("area")) g.put("area", args.optString("area").trim())
        if (args.has("prazo")) g.put("prazo", parseDate(args.optString("prazo"))?.toString() ?: return err("Prazo no formato 2027-06-30."))
        if (args.has("progresso")) {
            val p = args.optString("progresso").replace("%", "").trim().toDoubleOrNull() ?: return err("Progresso é um número de 0 a 100.")
            g.put("progresso", p.toInt().coerceIn(0, 100))
            if (p >= 100) g.put("situacao", "concluida")
        }
        if (args.has("proximo_passo")) g.put("proximo_passo", args.optString("proximo_passo").trim())
        if (args.has("por_que")) g.put("por_que", args.optString("por_que").trim())
        when (args.optString("situacao").lowercase().replace("í", "i")) {
            "concluida", "feita" -> g.put("situacao", "concluida").put("progresso", 100)
            "pausada" -> g.put("situacao", "pausada")
            "ativa", "retomar" -> g.put("situacao", "ativa")
            "abandonada" -> g.put("situacao", "abandonada")
        }
        save("metas", if (old == null) goals + g else goals.map { if (it.getString("id") == id) g else it })
        return JSONObject().put("ok", true).put("meta", describeGoal(g)).toString()
    }

    private fun describeGoal(g: JSONObject): JSONObject {
        val out = JSONObject().put("id", g.getString("id")).put("titulo", g.optString("titulo")).put("area", g.optString("area"))
            .put("progresso_porcento", g.optInt("progresso")).put("situacao", g.optString("situacao", "ativa"))
            .put("proximo_passo", g.optString("proximo_passo")).put("por_que", g.optString("por_que"))
        val due = g.optString("prazo").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (due != null) {
            out.put("prazo", due.toString())
            val start = runCatching { LocalDate.parse(g.optString("criada")) }.getOrDefault(today())
            val total = ChronoUnit.DAYS.between(start, due).coerceAtLeast(1)
            val passed = ChronoUnit.DAYS.between(start, today()).coerceIn(0, total)
            val expected = (passed * 100 / total).toInt()
            out.put("dias_restantes", ChronoUnit.DAYS.between(today(), due))
            if (g.optString("situacao", "ativa") == "ativa") out.put("ritmo",
                when {
                    today() > due -> "prazo passou"
                    g.optInt("progresso") + 10 < expected -> "atrás do ritmo (o tempo já passou $expected% e o progresso está em ${g.optInt("progresso")}%)"
                    else -> "no ritmo"
                })
        }
        return out
    }

    fun listGoals(args: JSONObject): String {
        val which = args.optString("filtro").ifBlank { "ativas" }
        val goals = list("metas").filter { which == "todas" || it.optString("situacao", "ativa") == if (which == "concluidas") "concluida" else "ativa" }
            .sortedWith(compareBy({ it.optString("prazo").ifBlank { "9999" } }, { it.optString("titulo") }))
        return JSONObject().put("filtro", which).put("total", goals.size).put("metas", JSONArray(goals.map(::describeGoal))).toString()
    }

    // ---------------- Hábitos ----------------

    fun saveHabit(args: JSONObject): String {
        val habits = list("habitos")
        val id = args.optString("id").trim()
        val old = habits.firstOrNull { it.getString("id") == id }
        if (id.isNotEmpty() && old == null) return err("Não achei o hábito $id. Veja os ids com habitos_ver.")
        val h = old ?: JSONObject().put("id", "h" + newId().take(7)).put("criado", today().toString()).put("feitos", JSONArray())
        val name = args.optString("nome").trim()
        if (old == null && name.isEmpty()) return err("Diga o nome do hábito.")
        if (name.isNotEmpty()) h.put("nome", name)
        if (args.has("frequencia") || old == null) {
            val f = args.optString("frequencia").lowercase().trim()
            val perWeek = Regex("""(\d)""").find(f)?.groupValues?.get(1)?.toInt()
            when {
                f.isEmpty() || f.startsWith("diar") || f == "todo dia" -> h.put("frequencia", "diario")
                f.contains("uteis") || f.contains("úteis") -> h.put("frequencia", "dias_uteis")
                perWeek != null && perWeek in 1..7 -> h.put("frequencia", "semanal").put("vezes_por_semana", perWeek)
                else -> return err("Frequência: diario, dias_uteis ou \"3 por semana\".")
            }
        }
        if (args.has("meta")) h.put("meta", args.optString("meta").trim())
        save("habitos", if (old == null) habits + h else habits.map { if (it.getString("id") == id) h else it })
        return JSONObject().put("ok", true).put("habito", describeHabit(h)).toString()
    }

    fun markHabit(args: JSONObject): String {
        val habits = list("habitos")
        val id = args.optString("id").trim()
        val h = habits.firstOrNull { it.getString("id") == id } ?: return err("Não achei o hábito $id. Veja os ids com habitos_ver.")
        val day = parseDate(args.optString("data"), today()) ?: return err("Data no formato 2026-12-30.")
        if (day > today()) return err("Não dá para marcar um dia que ainda não chegou.")
        val done = h.optJSONArray("feitos") ?: JSONArray()
        val set = (0 until done.length()).map { done.getString(it) }.toSortedSet()
        if (args.optBoolean("desfazer")) set.remove(day.toString()) else set.add(day.toString())
        h.put("feitos", JSONArray(set.toList()))
        save("habitos", habits.map { if (it.getString("id") == id) h else it })
        return JSONObject().put("ok", true).put("habito", describeHabit(h)).toString()
    }

    private fun expectedDay(h: JSONObject, d: LocalDate) = when (h.optString("frequencia")) {
        "dias_uteis" -> d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY
        else -> true
    }

    private fun describeHabit(h: JSONObject): JSONObject {
        val done = h.optJSONArray("feitos") ?: JSONArray()
        val set = (0 until done.length()).map { done.getString(it) }.toHashSet()
        val t = today()
        val created = runCatching { LocalDate.parse(h.optString("criado")) }.getOrDefault(t)
        val out = JSONObject().put("id", h.getString("id")).put("nome", h.optString("nome")).put("meta", h.optString("meta"))
        val last7 = (6 downTo 0).joinToString("") { if (t.minusDays(it.toLong()).toString() in set) "✓" else "·" }
        out.put("ultimos_7_dias", last7).put("feito_hoje", t.toString() in set)
        if (h.optString("frequencia") == "semanal") {
            val n = h.optInt("vezes_por_semana", 1)
            val monday = t.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val thisWeek = (0..6).count { monday.plusDays(it.toLong()).toString() in set }
            var weeks = 0
            var w = monday.minusWeeks(1)
            while (w >= created.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) && (0..6).count { w.plusDays(it.toLong()).toString() in set } >= n) { weeks++; w = w.minusWeeks(1) }
            out.put("frequencia", "$n por semana").put("esta_semana", "$thisWeek de $n").put("semanas_seguidas_cumpridas", weeks + if (thisWeek >= n) 1 else 0)
            val from = maxOf(created, t.minusDays(27))
            val weeksIn = (ChronoUnit.DAYS.between(from, t) / 7 + 1).coerceAtLeast(1)
            val count = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= t }.count { it.toString() in set }
            out.put("taxa_4_semanas_porcento", (count * 100 / (weeksIn * n)).coerceAtMost(100))
        } else {
            out.put("frequencia", if (h.optString("frequencia") == "dias_uteis") "dias úteis" else "todo dia")
            // Sequência: hoje ainda pode ser feito, então começa de ontem se hoje não foi marcado.
            var d = if (t.toString() in set) t else t.minusDays(1)
            var streak = 0
            while (d >= created) {
                if (!expectedDay(h, d)) { d = d.minusDays(1); continue }
                if (d.toString() in set) { streak++; d = d.minusDays(1) } else break
            }
            out.put("sequencia_atual_dias", streak)
            val from = maxOf(created, t.minusDays(29))
            val days = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= t }.filter { expectedDay(h, it) }.toList()
            val hit = days.count { it.toString() in set }
            out.put("taxa_30_dias_porcento", if (days.isEmpty()) 0 else hit * 100 / days.size)
            var best = 0; var run = 0
            var x = created
            while (x <= t) { if (expectedDay(h, x)) { if (x.toString() in set) { run++; best = maxOf(best, run) } else run = 0 }; x = x.plusDays(1) }
            out.put("melhor_sequencia_dias", best)
        }
        return out
    }

    fun listHabits(args: JSONObject): String {
        val habits = list("habitos")
        return JSONObject().put("total", habits.size).put("habitos", JSONArray(habits.map(::describeHabit)))
            .put("legenda", "últimos 7 dias, do mais antigo para hoje: ✓ feito, · não feito").toString()
    }

    // ---------------- Contas ----------------

    private fun reminderAt(due: LocalDate, daysBefore: Int, time: LocalTime): Long? {
        if (daysBefore < 0) return null
        val z = zone()
        val first = due.minusDays(daysBefore.toLong()).atTime(time).atZone(z).toInstant().toEpochMilli()
        if (first > now()) return first
        // Já passou o dia do aviso: avisa no próprio vencimento, se ainda der.
        val onDue = due.atTime(time).atZone(z).toInstant().toEpochMilli()
        return onDue.takeIf { it > now() }
    }

    /** Marca (ou remarca) o lembrete da conta. Devolve uma frase sobre o lembrete. */
    private fun scheduleBill(b: JSONObject): String {
        val p = phone()
        b.optString("lembrete_id").takeIf { it.isNotBlank() }?.let { p?.deleteReminder(it) }
        b.put("lembrete_id", "")
        if (b.optString("situacao") == "paga") return "sem lembrete (conta paga)"
        val days = b.optInt("lembrar_dias_antes", 3)
        val due = LocalDate.parse(b.getString("vencimento"))
        val time = runCatching { LocalTime.parse(b.optString("hora_do_lembrete").ifBlank { "09:00" }) }.getOrDefault(LocalTime.of(9, 0))
        val at = reminderAt(due, days, time) ?: return "sem lembrete (o dia do aviso já passou)"
        if (p == null) return "lembrete não marcado: o celular não está disponível"
        val text = "Conta: ${b.getString("nome")} de ${Money.show(b.getLong("valor_centavos"))} vence ${if (due == today()) "hoje" else "em " + br(due)}"
        val r = Reminder("conta-" + b.getString("id") + "-" + due, text, at)
        p.saveReminder(r)
        b.put("lembrete_id", r.id)
        return "lembrete em " + TimeText.show(at, zone())
    }

    fun saveBill(args: JSONObject): String {
        val bills = list("contas")
        val id = args.optString("id").trim()
        val old = bills.firstOrNull { it.getString("id") == id }
        if (id.isNotEmpty() && old == null) return err("Não achei a conta $id. Veja os ids com contas_listar.")
        val b = old?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", "c" + newId().take(7)).put("situacao", "aberta").put("pagamentos", JSONArray())
        val name = args.optString("nome").trim()
        if (old == null && name.isEmpty()) return err("Diga o nome da conta, por exemplo Luz ou Internet.")
        if (name.isNotEmpty()) b.put("nome", name)
        if (args.has("valor") || old == null) b.put("valor_centavos", Money.parse(args.opt("valor"))?.takeIf { it > 0 } ?: return err("Valor como 129,90."))
        if (args.has("vencimento") || old == null) b.put("vencimento", parseDate(args.optString("vencimento"))?.toString() ?: return err("Vencimento no formato 2027-01-10 ou 10/01."))
        if (args.has("repetir") || old == null) {
            val r = args.optString("repetir").lowercase().ifBlank { "mensal" }
            b.put("repetir", when { r.startsWith("mens") || r == "todo mes" || r == "todo mês" -> "mensal"; r.startsWith("anu") -> "anual"; r == "nenhum" || r == "nao" || r == "não" || r.startsWith("uma") -> "nenhum"; else -> return err("Repetir: mensal, anual ou nenhum.") })
        }
        if (args.has("categoria") || old == null) b.put("categoria", args.optString("categoria").trim().ifBlank { "Contas" })
        if (args.has("lembrar_dias_antes") || old == null) b.put("lembrar_dias_antes", args.optInt("lembrar_dias_antes", 3).coerceIn(0, 60))
        if (args.has("hora_do_lembrete")) b.put("hora_do_lembrete", runCatching { LocalTime.parse(args.optString("hora_do_lembrete")).toString() }.getOrNull() ?: return err("Hora do lembrete como 09:00."))
        val note = scheduleBill(b)
        save("contas", if (old == null) bills + b else bills.map { if (it.getString("id") == id) b else it })
        return JSONObject().put("ok", true).put("conta", describeBill(b)).put("lembrete", note).toString()
    }

    fun payBill(args: JSONObject): String {
        val bills = list("contas")
        val id = args.optString("id").trim()
        val b = bills.firstOrNull { it.getString("id") == id }?.let { JSONObject(it.toString()) } ?: return err("Não achei a conta $id. Veja os ids com contas_listar.")
        if (b.optString("situacao") == "paga") return err("A conta ${b.optString("nome")} já está paga.")
        val paidOn = parseDate(args.optString("data"), today()) ?: return err("Data do pagamento como 2026-12-30.")
        val value = if (args.has("valor")) Money.parse(args.opt("valor"))?.takeIf { it > 0 } ?: return err("Valor como 129,90.") else b.getLong("valor_centavos")
        val due = LocalDate.parse(b.getString("vencimento"))
        b.getJSONArray("pagamentos").put(JSONObject().put("vencimento", due.toString()).put("pago_em", paidOn.toString()).put("valor_centavos", value))
        val next = when (b.optString("repetir")) { "mensal" -> due.plusMonths(1); "anual" -> due.plusYears(1); else -> null }
        if (next == null) b.put("situacao", "paga") else b.put("vencimento", next.toString())
        val note = scheduleBill(b)
        save("contas", bills.map { if (it.getString("id") == id) b else it })
        val out = JSONObject().put("ok", true).put("paga", b.optString("nome") + " de " + Money.show(value) + " em " + br(paidOn))
            .put("conta", describeBill(b)).put("lembrete", note)
        if (args.optBoolean("registrar_gasto", true)) {
            val g = addExpense(b.optString("nome"), value, b.optString("categoria").ifBlank { "Contas" }, paidOn, "conta:" + id)
            out.put("gasto_registrado", g.getString("id"))
        }
        if (next != null) out.put("proximo_vencimento", br(next))
        return out.toString()
    }

    private fun describeBill(b: JSONObject): JSONObject {
        val due = LocalDate.parse(b.getString("vencimento"))
        val paid = b.optString("situacao") == "paga"
        return JSONObject().put("id", b.getString("id")).put("nome", b.optString("nome")).put("valor", Money.show(b.optLong("valor_centavos")))
            .put("vencimento", due.toString()).put("situacao", if (paid) "paga" else dueText(due))
            .put("repete", b.optString("repetir")).put("categoria", b.optString("categoria"))
            .put("lembrar_dias_antes", b.optInt("lembrar_dias_antes", 3)).put("tem_lembrete", b.optString("lembrete_id").isNotBlank())
    }

    fun listBills(args: JSONObject): String {
        val all = list("contas")
        val t = today()
        val open = all.filter { it.optString("situacao") != "paga" }.sortedBy { it.getString("vencimento") }
        val chosen = if (args.optString("filtro") == "todas") all.sortedBy { it.getString("vencimento") }
            else open.filter { LocalDate.parse(it.getString("vencimento")) <= t.plusDays(args.optInt("dias", 30).toLong()) }
        val late = open.filter { LocalDate.parse(it.getString("vencimento")) < t }
        val month = YearMonth.from(t)
        val thisMonth = open.filter { YearMonth.from(LocalDate.parse(it.getString("vencimento"))) == month }
        return JSONObject().put("contas", JSONArray(chosen.map(::describeBill)))
            .put("atrasadas", late.size).put("total_atrasado", Money.show(late.sumOf { it.optLong("valor_centavos") }))
            .put("a_pagar_neste_mes", Money.show(thisMonth.sumOf { it.optLong("valor_centavos") }))
            .put("contas_fixas_por_mes", Money.show(all.filter { it.optString("repetir") == "mensal" && it.optString("situacao") != "paga" }.sumOf { it.optLong("valor_centavos") }))
            .toString()
    }

    // ---------------- Gastos ----------------

    private fun addExpense(desc: String, cents: Long, category: String, day: LocalDate, source: String = ""): JSONObject {
        val g = JSONObject().put("id", "g" + newId().take(7)).put("descricao", desc).put("valor_centavos", cents)
            .put("categoria", category.ifBlank { "Outros" }).put("data", day.toString())
        if (source.isNotEmpty()) g.put("origem", source)
        save("gastos", list("gastos") + g)
        return g
    }

    fun addExpense(args: JSONObject): String {
        val desc = args.optString("descricao").trim()
        if (desc.isEmpty()) return err("Diga com o que foi o gasto.")
        val cents = Money.parse(args.opt("valor"))?.takeIf { it > 0 } ?: return err("Valor como 45,90.")
        val day = parseDate(args.optString("data"), today()) ?: return err("Data como 2026-12-30.")
        val cat = args.optString("categoria").trim().replaceFirstChar { it.uppercase() }.ifBlank { "Outros" }
        val g = addExpense(desc, cents, cat, day)
        return JSONObject().put("ok", true).put("gasto", JSONObject().put("id", g.getString("id")).put("descricao", desc)
            .put("valor", Money.show(cents)).put("categoria", cat).put("data", br(day))).toString()
    }

    fun expenseSummary(args: JSONObject): String {
        val month = runCatching { YearMonth.parse(args.optString("mes").trim().take(7)) }.getOrDefault(YearMonth.from(today()))
        val prev = month.minusMonths(1)
        val all = list("gastos")
        fun ofMonth(m: YearMonth) = all.filter { it.optString("data").startsWith(m.toString()) }
        val cur = ofMonth(month)
        val before = ofMonth(prev)
        val total = cur.sumOf { it.optLong("valor_centavos") }
        val totalPrev = before.sumOf { it.optLong("valor_centavos") }
        val byCat = cur.groupBy { it.optString("categoria", "Outros") }.mapValues { e -> e.value.sumOf { it.optLong("valor_centavos") } }
        val byCatPrev = before.groupBy { it.optString("categoria", "Outros") }.mapValues { e -> e.value.sumOf { it.optLong("valor_centavos") } }
        val cats = JSONArray(byCat.entries.sortedByDescending { it.value }.map { (c, v) ->
            JSONObject().put("categoria", c).put("total", Money.show(v)).put("porcento", if (total == 0L) 0 else Math.round(v * 100.0 / total))
                .put("mes_anterior", Money.show(byCatPrev[c] ?: 0)).put("diferenca", Money.show(v - (byCatPrev[c] ?: 0)))
        })
        val biggest = cur.maxByOrNull { it.optLong("valor_centavos") }
        val recent = all.sortedWith(compareByDescending<JSONObject> { it.optString("data") }).take(10).map {
            JSONObject().put("id", it.getString("id")).put("descricao", it.optString("descricao")).put("valor", Money.show(it.optLong("valor_centavos")))
                .put("categoria", it.optString("categoria")).put("data", it.optString("data"))
        }
        val out = JSONObject().put("mes", month.toString()).put("total", Money.show(total)).put("lancamentos", cur.size)
            .put("mes_anterior", JSONObject().put("mes", prev.toString()).put("total", Money.show(totalPrev)))
            .put("diferenca_para_o_mes_anterior", Money.show(total - totalPrev))
            .put("por_categoria", cats).put("ultimos_gastos", JSONArray(recent))
        biggest?.let { out.put("maior_gasto", it.optString("descricao") + " (" + Money.show(it.optLong("valor_centavos")) + ")") }
        if (month == YearMonth.from(today())) {
            val day = today().dayOfMonth
            out.put("media_por_dia", Money.show(total / day)).put("projecao_do_mes", Money.show(total * month.lengthOfMonth() / day))
        }
        return out.toString()
    }

    // ---------------- Apagar ----------------

    fun delete(args: JSONObject): String {
        val key = when (args.optString("tipo").lowercase().trim()) {
            "meta" -> "metas"; "habito", "hábito" -> "habitos"; "conta" -> "contas"; "gasto" -> "gastos"
            else -> return err("Tipo: meta, habito, conta ou gasto.")
        }
        val id = args.optString("id").trim()
        val items = list(key)
        val item = items.firstOrNull { it.getString("id") == id } ?: return err("Não achei $id.")
        if (key == "contas") item.optString("lembrete_id").takeIf { it.isNotBlank() }?.let { phone()?.deleteReminder(it) }
        save(key, items.filterNot { it.getString("id") == id })
        return JSONObject().put("ok", true).put("apagado", item.optString("titulo").ifBlank { item.optString("nome").ifBlank { item.optString("descricao") } }).toString()
    }

    /** Nome do item, para o pedido de permissão mostrar o que muda. */
    fun nameOf(id: String): String? {
        val data = store.load()
        for (key in listOf("metas", "habitos", "contas", "gastos")) {
            val arr = data.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("id") == id.trim()) return o.optString("titulo").ifBlank { o.optString("nome").ifBlank { o.optString("descricao") } }
            }
        }
        return null
    }
}
