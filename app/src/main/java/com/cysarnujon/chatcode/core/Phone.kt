package com.cysarnujon.chatcode.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Um lembrete do ChatCode: avisa por notificação no horário. */
data class Reminder(val id: String, val text: String, val at: Long, val repeat: String = "nenhum")

/** Um compromisso da agenda do celular. */
data class CalendarEvent(val id: Long, val title: String, val start: Long, val end: Long, val allDay: Boolean,
                         val location: String, val description: String, val calendar: String)

/** O que o celular faz: notificações, alarmes e agenda. No Android é a implementação de verdade; nos testes, uma falsa. */
interface PhoneActions {
    fun zone(): ZoneId
    fun reminders(): List<Reminder>
    fun saveReminder(r: Reminder)
    fun deleteReminder(id: String): Boolean
    /** Abre o relógio do celular com o alarme ou o timer. Devolve null se deu certo, ou o erro. */
    fun setAlarm(hour: Int, minute: Int, label: String, days: List<Int>): String?
    fun setTimer(seconds: Int, label: String): String?
    /** null quando falta a permissão da agenda. */
    fun events(from: Long, to: Long): List<CalendarEvent>?
    fun addEvent(title: String, start: Long, end: Long, allDay: Boolean, location: String, description: String, remindMinutes: Int?): Result<Pair<Long, String>>
    fun deleteEvent(id: Long): Result<String>
}

object TimeText {
    private val PT = Locale("pt", "BR")

    /** Aceita "2026-12-31T09:00", "2026-12-31 09:00", "2026-12-31" e com fuso; devolve o instante em ms. */
    fun parse(raw: String, zone: ZoneId, defaultTime: LocalTime = LocalTime.of(9, 0)): Long? {
        val t = raw.trim().replace(' ', 'T')
        if (t.isEmpty()) return null
        runCatching { return OffsetDateTime.parse(t).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(t).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(t + ":00").atZone(zone).toInstant().toEpochMilli() }
        runCatching { return LocalDate.parse(t).atTime(defaultTime).atZone(zone).toInstant().toEpochMilli() }
        return null
    }

    fun show(ms: Long, zone: ZoneId): String =
        ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone).format(DateTimeFormatter.ofPattern("EEEE, dd/MM/yyyy 'às' HH:mm", PT))

    fun iso(ms: Long, zone: ZoneId): String = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone).toLocalDateTime().toString()

    /** Próxima vez de um lembrete que repete. */
    fun next(at: Long, repeat: String, zone: ZoneId, now: Long): Long? {
        var z = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(at), zone)
        val step: (ZonedDateTime) -> ZonedDateTime = when (repeat) {
            "diario" -> { d -> d.plusDays(1) }
            "semanal" -> { d -> d.plusWeeks(1) }
            "mensal" -> { d -> d.plusMonths(1) }
            "anual" -> { d -> d.plusYears(1) }
            "dias_uteis" -> { d -> var n = d.plusDays(1); while (n.dayOfWeek == DayOfWeek.SATURDAY || n.dayOfWeek == DayOfWeek.SUNDAY) n = n.plusDays(1); n }
            else -> return null
        }
        while (z.toInstant().toEpochMilli() <= now) z = step(z)
        return z.toInstant().toEpochMilli()
    }

    val DAYS = mapOf("dom" to 1, "seg" to 2, "ter" to 3, "qua" to 4, "qui" to 5, "sex" to 6, "sab" to 7, "sáb" to 7)
}

/** As ferramentas de lembretes, alarmes e agenda. */
class PhoneTools(private val phone: () -> PhoneActions?, private val now: () -> Long = { System.currentTimeMillis() }) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()
    private val unavailable = "Essa função só funciona no celular."
    private val repeats = setOf("nenhum", "diario", "semanal", "mensal", "anual", "dias_uteis")

    fun createReminder(args: JSONObject): String {
        val p = phone() ?: return err(unavailable)
        val text = args.optString("texto").trim()
        if (text.isEmpty()) return err("Diga o que lembrar em 'texto'.")
        val at = TimeText.parse(args.optString("quando"), p.zone()) ?: return err("Diga quando em 'quando', no formato 2026-12-31T09:00.")
        val repeat = args.optString("repetir").ifBlank { "nenhum" }.lowercase().replace("á", "a").replace("ú", "u")
        if (repeat !in repeats) return err("'repetir' tem que ser: ${repeats.joinToString()}.")
        val first = if (at <= now()) (TimeText.next(at, repeat, p.zone(), now()) ?: return err("Esse horário já passou (${TimeText.show(at, p.zone())}). Diga um horário no futuro.")) else at
        val r = Reminder(newId().take(8), text, first, repeat)
        p.saveReminder(r)
        return JSONObject().put("ok", true).put("id", r.id).put("texto", text).put("quando", TimeText.show(first, p.zone())).put("repetir", repeat).toString()
    }

    fun listReminders(): String {
        val p = phone() ?: return err(unavailable)
        val list = p.reminders().sortedBy { it.at }
        return JSONObject().put("lembretes", JSONArray(list.map {
            JSONObject().put("id", it.id).put("texto", it.text).put("quando", TimeText.show(it.at, p.zone())).put("repetir", it.repeat)
        })).put("total", list.size).toString()
    }

    fun deleteReminder(args: JSONObject): String {
        val p = phone() ?: return err(unavailable)
        val id = args.optString("id").trim()
        val r = p.reminders().firstOrNull { it.id == id } ?: return err("Não achei o lembrete $id. Veja os ids com lembretes_listar.")
        p.deleteReminder(id)
        return JSONObject().put("ok", true).put("apagado", r.text).toString()
    }

    fun alarm(args: JSONObject): String {
        val p = phone() ?: return err(unavailable)
        val seconds = args.optInt("timer_segundos", 0) + args.optInt("timer_minutos", 0) * 60
        val label = args.optString("nome").ifBlank { args.optString("texto") }
        if (seconds > 0) {
            if (seconds > 24 * 3600) return err("O timer vai até 24 horas.")
            p.setTimer(seconds, label)?.let { return err(it) }
            return JSONObject().put("ok", true).put("timer", "${seconds / 60} min ${seconds % 60} s").put("nome", label).toString()
        }
        val time = args.optString("hora").trim()
        val m = Regex("^(\\d{1,2})[:hH]?(\\d{2})?$").find(time) ?: return err("Diga a hora em 'hora' (por exemplo 07:30) ou um timer em 'timer_minutos'.")
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifBlank { "0" }.toInt()
        if (h > 23 || min > 59) return err("Hora inválida: $time.")
        val days = args.optString("dias").lowercase().split(',', ' ').mapNotNull { TimeText.DAYS[it.trim().take(3)] }.distinct()
        p.setAlarm(h, min, label, days)?.let { return err(it) }
        return JSONObject().put("ok", true).put("alarme", "%02d:%02d".format(h, min)).put("nome", label)
            .put("dias", if (days.isEmpty()) "uma vez" else args.optString("dias")).toString()
    }

    fun listEvents(args: JSONObject): String {
        val p = phone() ?: return err(unavailable)
        val z = p.zone()
        val from = TimeText.parse(args.optString("inicio"), z, LocalTime.MIDNIGHT) ?: LocalDate.now(z).atStartOfDay(z).toInstant().toEpochMilli()
        val to = TimeText.parse(args.optString("fim"), z, LocalTime.of(23, 59)) ?: (from + args.optInt("dias", 7).coerceIn(1, 92) * 86_400_000L)
        val list = p.events(from, to) ?: return err("Falta permitir o acesso à agenda: abra o menu lateral, aba Celular, e toque em Permitir agenda.")
        return JSONObject().put("de", TimeText.show(from, z)).put("ate", TimeText.show(to, z)).put("total", list.size)
            .put("compromissos", JSONArray(list.sortedBy { it.start }.take(200).map {
                JSONObject().put("id", it.id).put("titulo", it.title)
                    .put("inicio", if (it.allDay) "dia inteiro em " + TimeText.iso(it.start, java.time.ZoneOffset.UTC).take(10) else TimeText.show(it.start, z))
                    .put("fim", if (it.allDay) "" else TimeText.show(it.end, z)).put("local", it.location)
                    .put("descricao", it.description.take(300)).put("agenda", it.calendar)
            })).toString()
    }

    fun addEvent(args: JSONObject): String {
        val p = phone() ?: return err(unavailable)
        val z = p.zone()
        val title = args.optString("titulo").trim()
        if (title.isEmpty()) return err("Diga o título do compromisso.")
        val allDay = args.optBoolean("dia_inteiro")
        val start = TimeText.parse(args.optString("inicio"), z) ?: return err("Diga o início em 'inicio', no formato 2026-12-31T14:00.")
        val end = TimeText.parse(args.optString("fim"), z) ?: (start + args.optInt("duracao_minutos", 60) * 60_000L)
        if (end <= start && !allDay) return err("O fim tem que ser depois do início.")
        val remind = if (args.has("lembrar_minutos_antes")) args.optInt("lembrar_minutos_antes") else null
        val res = p.addEvent(title, start, end, allDay, args.optString("local"), args.optString("descricao"), remind)
        return res.fold({ (id, cal) ->
            JSONObject().put("ok", true).put("id", id).put("titulo", title).put("inicio", TimeText.show(start, z)).put("fim", TimeText.show(end, z)).put("agenda", cal).toString()
        }, { err(it.message ?: "Não consegui criar o compromisso.") })
    }

    fun deleteEvent(args: JSONObject): String {
        val p = phone() ?: return err(unavailable)
        val id = args.optLong("id", -1L).takeIf { it > 0 } ?: args.optString("id").filter { it.isDigit() }.toLongOrNull()
            ?: return err("Diga o id do compromisso (veja com agenda_ver).")
        return p.deleteEvent(id).fold({ JSONObject().put("ok", true).put("apagado", it).toString() }, { err(it.message ?: "Não consegui apagar.") })
    }
}
