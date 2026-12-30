package com.cysarnujon.chatcode.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.json.JSONArray
import org.json.JSONObject

/** Um contato do celular. birthday pode vir sem ano (só dia e mês). */
data class Contact(val id: Long, val name: String, val phones: List<String>, val emails: List<String>,
                   val birthday: MonthDay? = null, val birthYear: Int? = null)

/** Os contatos do celular. null quando a pessoa ainda não permitiu ler os contatos. */
interface ContactsSource {
    fun search(query: String, limit: Int): List<Contact>?
    fun birthdays(): List<Contact>?
}

/**
 * Mais do Assessor: rascunhos de mensagem para copiar, comparação de opções com pesos,
 * contatos do celular e datas importantes com lembrete todo ano.
 */
class AdvisorPeople(
    private val store: AdvisorStore,
    private val contacts: () -> ContactsSource? = { null },
    private val phone: () -> PhoneActions? = { null },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()
    private fun today(): LocalDate = java.time.Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
    private val noContacts = "Os contatos ainda não foram permitidos. Peça para a pessoa abrir o menu, Celular, e tocar em Permitir contatos."

    // ---------------- Rascunhos ----------------

    /** Não manda nada: só devolve o rascunho, que aparece na conversa com os botões Copiar e Compartilhar. */
    fun draft(args: JSONObject): String {
        val text = args.optString("texto").trim()
        if (text.isEmpty()) return err("Escreva o texto da mensagem.")
        val channel = args.optString("canal").lowercase().trim().ifBlank { "whatsapp" }
        return JSONObject().put("ok", true).put("rascunho", JSONObject().put("para", args.optString("para").trim()).put("canal", channel)
            .put("assunto", args.optString("assunto").trim()).put("texto", text))
            .put("aviso", "O rascunho aparece na conversa com Copiar e Compartilhar. Nada foi enviado: a pessoa manda se quiser.").toString()
    }

    // ---------------- Comparar opções ----------------

    /**
     * Matriz de decisão: notas de 0 a 10 por critério, com pesos. Devolve a nota final de cada opção e uma tabela.
     * opcoes: ["A","B"], criterios: [{"nome":"Preço","peso":3}], notas: {"A":[8,6], "B":[5,9]} (na ordem dos critérios).
     */
    fun compare(args: JSONObject): String {
        val options = args.optJSONArray("opcoes")?.let { a -> (0 until a.length()).map { a.getString(it).trim() } }?.filter { it.isNotEmpty() }.orEmpty()
        if (options.size < 2) return err("Mande pelo menos duas opções em 'opcoes'.")
        val critArr = args.optJSONArray("criterios") ?: return err("Mande os critérios em 'criterios', com nome e peso de 1 a 5.")
        val criteria = (0 until critArr.length()).map { i ->
            val c = critArr.opt(i)
            if (c is JSONObject) c.optString("nome").trim() to c.optDouble("peso", 1.0).coerceIn(0.0, 10.0)
            else c.toString().trim() to 1.0
        }.filter { it.first.isNotEmpty() }
        if (criteria.isEmpty()) return err("Mande pelo menos um critério.")
        val scores = args.optJSONObject("notas") ?: return err("Mande as notas em 'notas': para cada opção, uma lista de notas de 0 a 10 na ordem dos critérios.")
        val totalWeight = criteria.sumOf { it.second }.takeIf { it > 0 } ?: return err("Algum critério precisa ter peso maior que zero.")
        val rows = mutableListOf<Triple<String, List<Double>, Double>>()
        for (o in options) {
            val arr = scores.optJSONArray(o) ?: return err("Faltam as notas da opção \"$o\".")
            if (arr.length() != criteria.size) return err("A opção \"$o\" tem ${arr.length()} notas, mas são ${criteria.size} critérios.")
            val n = (0 until arr.length()).map { arr.optDouble(it, Double.NaN) }
            if (n.any { it.isNaN() || it < 0 || it > 10 }) return err("As notas da opção \"$o\" têm que ser de 0 a 10.")
            val final = criteria.indices.sumOf { n[it] * criteria[it].second } / totalWeight
            rows += Triple(o, n, final)
        }
        val ranked = rows.sortedByDescending { it.third }
        fun f(x: Double) = String.format(java.util.Locale("pt", "BR"), "%.1f", x)
        val table = buildString {
            append("| Opção | ").append(criteria.joinToString(" | ") { "${it.first} (peso ${f(it.second).removeSuffix(",0")})" }).append(" | Nota final |\n")
            append("|---|").append(criteria.joinToString("") { "---|" }).append("---|\n")
            for (r in ranked) append("| ${r.first} | ").append(r.second.joinToString(" | ") { f(it) }).append(" | **${f(r.third)}** |\n")
        }.trim()
        val gap = ranked[0].third - ranked[1].third
        val out = JSONObject().put("ranking", JSONArray(ranked.mapIndexed { i, r -> JSONObject().put("posicao", i + 1).put("opcao", r.first).put("nota_final", Math.round(r.third * 10) / 10.0) }))
            .put("tabela_markdown", table)
            .put("leitura", if (gap < 0.5) "Empate técnico entre ${ranked[0].first} e ${ranked[1].first} (diferença de ${f(gap)}): decida pelo critério de maior peso ou por um fator que não entrou na tabela."
                else "${ranked[0].first} ganha por ${f(gap)} pontos.")
        // Que critério decide: onde a vencedora mais se distancia da segunda, considerando o peso.
        val lead = criteria.indices.maxByOrNull { (ranked[0].second[it] - ranked[1].second[it]) * criteria[it].second }
        lead?.let { out.put("criterio_que_mais_pesou", criteria[it].first) }
        return out.toString()
    }

    // ---------------- Contatos ----------------

    fun searchContacts(args: JSONObject): String {
        val q = args.optString("nome").trim()
        if (q.length < 2) return err("Diga pelo menos 2 letras do nome.")
        val src = contacts() ?: return err("Essa função só funciona no celular.")
        val found = src.search(q, 10) ?: return err(noContacts)
        return JSONObject().put("busca", q).put("encontrados", found.size).put("contatos", JSONArray(found.map(::describeContact))).toString()
    }

    private fun describeContact(c: Contact): JSONObject {
        val o = JSONObject().put("nome", c.name).put("telefones", JSONArray(c.phones)).put("emails", JSONArray(c.emails))
        c.birthday?.let { b ->
            o.put("aniversario", "%02d/%02d".format(b.dayOfMonth, b.monthValue))
            val next = nextOccurrence(b)
            o.put("proximo_aniversario_em_dias", ChronoUnit.DAYS.between(today(), next))
            c.birthYear?.let { y -> o.put("vai_fazer_anos", next.year - y) }
        }
        return o
    }

    private fun nextOccurrence(md: MonthDay): LocalDate {
        val t = today()
        // 29/02 em ano que não é bissexto vira 28/02.
        val thisYear = md.atYear(t.year)
        return if (thisYear >= t) thisYear else md.atYear(t.year + 1)
    }

    // ---------------- Datas importantes ----------------

    private fun dates(): MutableList<JSONObject> {
        val arr = store.load().optJSONArray("datas") ?: return mutableListOf()
        return (0 until arr.length()).map { arr.getJSONObject(it) }.toMutableList()
    }

    private fun saveDates(list: List<JSONObject>) {
        val data = store.load(); data.put("datas", JSONArray(list)); store.save(data)
    }

    private fun parseMonthDay(raw: String): Pair<MonthDay, Int?>? {
        val t = raw.trim()
        runCatching { val d = LocalDate.parse(t.take(10)); return MonthDay.from(d) to d.year }
        Regex("""(\d{1,2})/(\d{1,2})(?:/(\d{4}))?""").matchEntire(t)?.let { m ->
            return runCatching { MonthDay.of(m.groupValues[2].toInt(), m.groupValues[1].toInt()) to m.groupValues[3].toIntOrNull() }.getOrNull()
        }
        Regex("""--(\d{2})-(\d{2})""").matchEntire(t)?.let { m -> return runCatching { MonthDay.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) to null }.getOrNull() }
        return null
    }

    private fun scheduleDate(d: JSONObject): String {
        val p = phone()
        d.optString("lembrete_id").takeIf { it.isNotBlank() }?.let { p?.deleteReminder(it) }
        d.put("lembrete_id", "")
        val days = d.optInt("lembrar_dias_antes", 1)
        if (days < 0) return "sem lembrete"
        if (p == null) return "lembrete não marcado: o celular não está disponível"
        val md = MonthDay.parse(d.getString("dia_mes"))
        val time = runCatching { LocalTime.parse(d.optString("hora_do_lembrete").ifBlank { "09:00" }) }.getOrDefault(LocalTime.of(9, 0))
        var occ = nextOccurrence(md)
        var at = occ.minusDays(days.toLong()).atTime(time).atZone(zone()).toInstant().toEpochMilli()
        if (at <= now()) { occ = md.atYear(occ.year + 1); at = occ.minusDays(days.toLong()).atTime(time).atZone(zone()).toInstant().toEpochMilli() }
        val what = d.optString("tipo").let { if (it == "aniversario") "Aniversário de " else "" } + d.getString("nome")
        val text = what + if (days == 0) " é hoje" else " em %02d/%02d".format(md.dayOfMonth, md.monthValue)
        val r = Reminder("data-" + d.getString("id"), text, at, "anual")
        p.saveReminder(r)
        d.put("lembrete_id", r.id)
        return "lembrete todo ano, o próximo em " + TimeText.show(at, zone())
    }

    fun saveDate(args: JSONObject): String {
        val list = dates()
        val id = args.optString("id").trim()
        val old = list.firstOrNull { it.getString("id") == id }
        if (id.isNotEmpty() && old == null) return err("Não achei a data $id. Veja os ids com datas_proximas.")
        val d = old?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", "d" + newId().take(7))
        val name = args.optString("nome").trim()
        if (old == null && name.isEmpty()) return err("Diga de quem ou do que é a data, por exemplo Mãe ou Aniversário de casamento.")
        if (name.isNotEmpty()) d.put("nome", name)
        if (args.has("data") || old == null) {
            val (md, year) = parseMonthDay(args.optString("data")) ?: return err("Data como 15/03 ou 15/03/1960.")
            d.put("dia_mes", md.toString()); if (year != null) d.put("ano", year) else d.remove("ano")
        }
        if (args.has("tipo") || old == null) d.put("tipo", args.optString("tipo").lowercase().replace("á", "a").ifBlank { "aniversario" })
        if (args.has("lembrar_dias_antes") || old == null) d.put("lembrar_dias_antes", args.optInt("lembrar_dias_antes", 1).coerceIn(-1, 60))
        if (args.has("hora_do_lembrete")) d.put("hora_do_lembrete", runCatching { LocalTime.parse(args.optString("hora_do_lembrete")).toString() }.getOrNull() ?: return err("Hora como 09:00."))
        if (args.has("notas")) d.put("notas", args.optString("notas").trim())
        val note = scheduleDate(d)
        saveDates(if (old == null) list + d else list.map { if (it.getString("id") == id) d else it })
        return JSONObject().put("ok", true).put("data", describeDate(d)).put("lembrete", note).toString()
    }

    private fun describeDate(d: JSONObject): JSONObject {
        val md = MonthDay.parse(d.getString("dia_mes"))
        val next = nextOccurrence(md)
        val o = JSONObject().put("id", d.getString("id")).put("nome", d.optString("nome")).put("tipo", d.optString("tipo"))
            .put("data", "%02d/%02d".format(md.dayOfMonth, md.monthValue)).put("em_dias", ChronoUnit.DAYS.between(today(), next))
            .put("notas", d.optString("notas")).put("origem", "Assessor")
        if (d.has("ano")) o.put("anos", next.year - d.getInt("ano"))
        return o
    }

    fun deleteDate(args: JSONObject): String {
        val id = args.optString("id").trim()
        val list = dates()
        val d = list.firstOrNull { it.getString("id") == id } ?: return err("Não achei a data $id.")
        d.optString("lembrete_id").takeIf { it.isNotBlank() }?.let { phone()?.deleteReminder(it) }
        saveDates(list.filterNot { it.getString("id") == id })
        return JSONObject().put("ok", true).put("apagada", d.optString("nome")).toString()
    }

    /** Aniversários dos contatos e as datas guardadas no Assessor nos próximos dias. */
    fun upcoming(args: JSONObject): String {
        val days = args.optInt("dias", 30).coerceIn(1, 366)
        val items = mutableListOf<JSONObject>()
        dates().map(::describeDate).filter { it.getLong("em_dias") <= days }.forEach { items += it }
        val src = contacts()
        val fromContacts = src?.birthdays()
        val saved = items.map { it.getString("nome").lowercase() }.toSet()
        fromContacts?.filter { it.birthday != null }?.forEach { c ->
            val next = nextOccurrence(c.birthday!!)
            val inDays = ChronoUnit.DAYS.between(today(), next)
            if (inDays <= days && c.name.lowercase() !in saved) {
                val o = JSONObject().put("nome", c.name).put("tipo", "aniversario").put("data", "%02d/%02d".format(c.birthday.dayOfMonth, c.birthday.monthValue))
                    .put("em_dias", inDays).put("origem", "contatos")
                c.birthYear?.let { o.put("anos", next.year - it) }
                if (c.phones.isNotEmpty()) o.put("telefone", c.phones.first())
                items += o
            }
        }
        val sorted = items.sortedWith(compareBy({ it.getLong("em_dias") }, { it.getString("nome") }))
        val out = JSONObject().put("proximos_dias", days).put("total", sorted.size).put("datas", JSONArray(sorted))
        when {
            src == null -> out.put("aviso", "Contatos só no celular; mostrando só as datas guardadas no Assessor.")
            fromContacts == null -> out.put("aviso", noContacts + " Mostrando só as datas guardadas no Assessor.")
        }
        return out.toString()
    }

    fun nameOf(id: String): String? = dates().firstOrNull { it.optString("id") == id.trim() }?.optString("nome")
}
