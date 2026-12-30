package com.cysarnujon.chatcode.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import org.json.JSONArray
import org.json.JSONObject

/** Uma tarefa do Assessor. Prazo no formato AAAA-MM-DD (opcional). */
data class AdvisorTask(
    val id: String, val title: String, val priority: String = "media", val due: String = "", val project: String = "",
    val notes: String = "", val done: Boolean = false, val createdAt: Long = System.currentTimeMillis(), val doneAt: Long = 0
)

/** Onde o Assessor guarda os dados dele (no celular, num arquivo do app). */
interface AdvisorStore {
    fun load(): JSONObject
    fun save(data: JSONObject)
}

class MemoryAdvisorStore(var data: JSONObject = JSONObject()) : AdvisorStore {
    override fun load() = JSONObject(data.toString())
    override fun save(data: JSONObject) { this.data = JSONObject(data.toString()) }
}

/** Tarefas com prioridade, plano do dia e da semana e revisão da semana. */
class AdvisorTools(
    private val store: AdvisorStore,
    private val phone: () -> PhoneActions? = { null },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()
    private val priorities = listOf("alta", "media", "baixa")

    companion object {
        fun priority(raw: String): String? = when (raw.trim().lowercase().replace("é", "e").replace("á", "a")) {
            "", "media", "normal", "m" -> "media"
            "alta", "urgente", "alto", "a", "1" -> "alta"
            "baixa", "baixo", "b", "3" -> "baixa"
            "2" -> "media"
            else -> null
        }
    }

    private fun today(): LocalDate = java.time.Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()

    fun tasks(): List<AdvisorTask> {
        val arr = store.load().optJSONArray("tarefas") ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            AdvisorTask(it.getString("id"), it.getString("titulo"), it.optString("prioridade", "media"), it.optString("prazo"), it.optString("projeto"),
                it.optString("notas"), it.optBoolean("feita"), it.optLong("criada"), it.optLong("feita_em"))
        }
    }

    private fun saveTasks(list: List<AdvisorTask>) {
        val data = store.load()
        data.put("tarefas", JSONArray(list.map {
            JSONObject().put("id", it.id).put("titulo", it.title).put("prioridade", it.priority).put("prazo", it.due).put("projeto", it.project)
                .put("notas", it.notes).put("feita", it.done).put("criada", it.createdAt).put("feita_em", it.doneAt)
        }))
        store.save(data)
    }

    /** Ordem do que fazer primeiro: atrasadas, depois prioridade, depois prazo mais perto. */
    fun ordered(list: List<AdvisorTask>): List<AdvisorTask> {
        val t = today()
        return list.sortedWith(compareBy<AdvisorTask>(
            { if (it.due.isNotBlank() && runCatching { LocalDate.parse(it.due) < t }.getOrDefault(false)) 0 else 1 },
            { priorities.indexOf(it.priority).let { p -> if (p < 0) 1 else p } },
            { it.due.ifBlank { "9999-12-31" } },
            { it.createdAt }
        ))
    }

    private fun describe(task: AdvisorTask): JSONObject {
        val t = today()
        val status = when {
            task.done -> "feita"
            task.due.isBlank() -> "sem prazo"
            else -> runCatching {
                val d = LocalDate.parse(task.due)
                when {
                    d < t -> "atrasada desde ${task.due}"
                    d == t -> "vence hoje"
                    d == t.plusDays(1) -> "vence amanhã"
                    else -> "vence em ${java.time.temporal.ChronoUnit.DAYS.between(t, d)} dias"
                }
            }.getOrDefault("prazo ${task.due}")
        }
        return JSONObject().put("id", task.id).put("titulo", task.title).put("prioridade", task.priority).put("prazo", task.due)
            .put("situacao", status).put("projeto", task.project).put("notas", task.notes)
    }

    /** Título de uma tarefa pelo id, para o pedido de permissão mostrar qual tarefa muda. */
    fun titleOf(id: String): String? = tasks().firstOrNull { it.id == id.trim() }?.title

    fun list(args: JSONObject): String {
        val which = args.optString("filtro").ifBlank { "abertas" }
        val project = args.optString("projeto").trim()
        val all = tasks().filter { project.isEmpty() || it.project.equals(project, true) }
        val chosen = when (which) { "feitas" -> all.filter { it.done }.sortedByDescending { it.doneAt }; "todas" -> ordered(all); else -> ordered(all.filter { !it.done }) }
        return JSONObject().put("filtro", which).put("total", chosen.size).put("tarefas", JSONArray(chosen.take(100).map(::describe)))
            .put("projetos", JSONArray(tasks().map { it.project }.filter { it.isNotBlank() }.distinct())).toString()
    }

    private fun parseDue(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return when (t.lowercase()) {
            "hoje" -> today().toString()
            "amanhã", "amanha" -> today().plusDays(1).toString()
            else -> runCatching { LocalDate.parse(t.take(10)).toString() }.getOrNull()
        }
    }

    fun create(args: JSONObject): String {
        val title = args.optString("titulo").trim()
        if (title.isEmpty()) return err("Diga o título da tarefa.")
        val p = priority(args.optString("prioridade")) ?: return err("Prioridade tem que ser alta, media ou baixa.")
        val due = parseDue(args.optString("prazo")) ?: return err("Prazo no formato 2026-12-31 (ou hoje, amanhã).")
        val task = AdvisorTask(newId().take(8), title, p, due, args.optString("projeto").trim(), args.optString("notas").trim(), createdAt = now())
        saveTasks(tasks() + task)
        return JSONObject().put("ok", true).put("tarefa", describe(task)).toString()
    }

    fun update(args: JSONObject): String {
        val id = args.optString("id").trim()
        val list = tasks()
        val old = list.firstOrNull { it.id == id } ?: return err("Não achei a tarefa $id. Veja os ids com tarefas_listar.")
        var t = old
        if (args.has("titulo")) t = t.copy(title = args.optString("titulo").trim().ifBlank { t.title })
        if (args.has("prioridade")) t = t.copy(priority = priority(args.optString("prioridade")) ?: return err("Prioridade tem que ser alta, media ou baixa."))
        if (args.has("prazo")) t = t.copy(due = parseDue(args.optString("prazo")) ?: return err("Prazo no formato 2026-12-31."))
        if (args.has("projeto")) t = t.copy(project = args.optString("projeto").trim())
        if (args.has("notas")) t = t.copy(notes = args.optString("notas").trim())
        when (args.optString("situacao").lowercase()) {
            "feita", "concluida", "concluída" -> t = t.copy(done = true, doneAt = now())
            "aberta", "reabrir" -> t = t.copy(done = false, doneAt = 0)
        }
        saveTasks(list.map { if (it.id == id) t else it })
        return JSONObject().put("ok", true).put("tarefa", describe(t)).toString()
    }

    fun delete(args: JSONObject): String {
        val id = args.optString("id").trim()
        val list = tasks()
        val t = list.firstOrNull { it.id == id } ?: return err("Não achei a tarefa $id.")
        saveTasks(list.filterNot { it.id == id })
        return JSONObject().put("ok", true).put("apagada", t.title).toString()
    }

    private fun agenda(from: LocalDate, toInclusive: LocalDate): Pair<JSONArray, String?> {
        val p = phone() ?: return JSONArray() to "agenda indisponível"
        val z = zone()
        val ev = p.events(from.atStartOfDay(z).toInstant().toEpochMilli(), toInclusive.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli())
            ?: return JSONArray() to "agenda não permitida (aba Celular)"
        return JSONArray(ev.sortedBy { it.start }.map {
            JSONObject().put("titulo", it.title).put("dia_inteiro", it.allDay)
                .put("inicio", TimeText.iso(it.start, if (it.allDay) java.time.ZoneOffset.UTC else z)).put("fim", TimeText.iso(it.end, if (it.allDay) java.time.ZoneOffset.UTC else z))
                .put("local", it.location)
        }) to null
    }

    /** Dados para montar o plano: tarefas na ordem certa, compromissos e horários livres. */
    fun plan(args: JSONObject): String {
        val week = args.optString("periodo").lowercase().startsWith("seman")
        val start = parseDue(args.optString("data"))?.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) } ?: today()
        val end = if (week) start.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)) else start
        val (events, agendaNote) = agenda(start, end)
        val open = ordered(tasks().filter { !it.done })
        val dueInPeriod = open.filter { it.due.isNotBlank() && runCatching { LocalDate.parse(it.due) <= end }.getOrDefault(false) }
        val out = JSONObject().put("periodo", if (week) "semana de $start a $end" else "dia $start (${start.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale("pt", "BR"))})")
            .put("compromissos", events).put("tarefas_na_ordem", JSONArray(open.take(30).map(::describe)))
            .put("prazos_no_periodo", JSONArray(dueInPeriod.map { it.title + " (" + it.due + ")" }))
            .put("lembretes", JSONArray(phone()?.reminders()?.filter { r ->
                val d = java.time.Instant.ofEpochMilli(r.at).atZone(zone()).toLocalDate(); d in start..end
            }?.map { it.text + " — " + TimeText.show(it.at, zone()) }.orEmpty()))
        if (!week) out.put("horarios_livres", JSONArray(freeSlots(start, events)))
        agendaNote?.let { out.put("aviso", it) }
        return out.put("dica", "Encaixe primeiro as tarefas atrasadas e de prioridade alta nos horários livres; deixe folga entre compromissos.").toString()
    }

    /** Horários livres do dia, entre 8h e 20h, fora dos compromissos com hora. */
    fun freeSlots(day: LocalDate, events: JSONArray): List<String> {
        val busy = (0 until events.length()).map { events.getJSONObject(it) }.filter { !it.optBoolean("dia_inteiro") }.mapNotNull {
            runCatching { java.time.LocalDateTime.parse(it.getString("inicio")) to java.time.LocalDateTime.parse(it.getString("fim")) }.getOrNull()
        }.filter { it.first.toLocalDate() == day || it.second.toLocalDate() == day }.sortedBy { it.first }
        var cursor = day.atTime(LocalTime.of(8, 0))
        val endDay = day.atTime(LocalTime.of(20, 0))
        val now = java.time.Instant.ofEpochMilli(now()).atZone(zone()).toLocalDateTime()
        if (day == now.toLocalDate() && now > cursor) cursor = now.withSecond(0).withNano(0)
        val out = mutableListOf<String>()
        for ((s, e) in busy) {
            if (s > cursor && java.time.Duration.between(cursor, minOf(s, endDay)).toMinutes() >= 30) out += "${cursor.toLocalTime()}–${minOf(s, endDay).toLocalTime()}"
            if (e > cursor) cursor = e
        }
        if (cursor < endDay && java.time.Duration.between(cursor, endDay).toMinutes() >= 30) out += "${cursor.toLocalTime()}–${endDay.toLocalTime()}"
        return out
    }

    /** Dados da revisão: o que foi feito, o que atrasou e o que vem na próxima semana. */
    fun review(args: JSONObject): String {
        val end = today()
        val start = end.minusDays(6)
        val z = zone()
        val startMs = start.atStartOfDay(z).toInstant().toEpochMilli()
        val all = tasks()
        val done = all.filter { it.done && it.doneAt >= startMs }.sortedBy { it.doneAt }
        val late = ordered(all.filter { !it.done && it.due.isNotBlank() && runCatching { LocalDate.parse(it.due) < end }.getOrDefault(false) })
        val next = ordered(all.filter { !it.done && it.due.isNotBlank() && runCatching { LocalDate.parse(it.due) in end..end.plusDays(7) }.getOrDefault(false) })
        val created = all.count { it.createdAt >= startMs }
        val (pastEvents, note) = agenda(start, end)
        val (nextEvents, _) = agenda(end.plusDays(1), end.plusDays(7))
        return JSONObject().put("semana", "$start a $end").put("feitas", JSONArray(done.map { it.title }))
            .put("atrasadas", JSONArray(late.map(::describe))).put("proximos_prazos", JSONArray(next.map(::describe)))
            .put("tarefas_criadas", created).put("abertas_sem_prazo", all.count { !it.done && it.due.isBlank() })
            .put("compromissos_na_semana", pastEvents.length()).put("compromissos_na_proxima_semana", nextEvents)
            .apply { note?.let { put("aviso", it) } }
            .put("dica", "Mostre o que foi feito, o que atrasou e por quê, e proponha o próximo passo mais importante.").toString()
    }
}
