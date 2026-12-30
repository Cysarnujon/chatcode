package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.CalendarEvent
import com.cysarnujon.chatcode.core.PhoneActions
import com.cysarnujon.chatcode.core.PhoneTools
import com.cysarnujon.chatcode.core.Reminder
import com.cysarnujon.chatcode.core.TimeText
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.permissionPreview
import com.cysarnujon.chatcode.core.phoneWorkflow
import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakePhone : PhoneActions {
    val zoneId: ZoneId = ZoneId.of("America/Sao_Paulo")
    val list = mutableListOf<Reminder>()
    var alarm: String? = null
    var calendarAllowed = true
    val events = mutableListOf<CalendarEvent>()
    override fun zone() = zoneId
    override fun reminders() = list.toList()
    override fun saveReminder(r: Reminder) { list.removeAll { it.id == r.id }; list += r }
    override fun deleteReminder(id: String) = list.removeAll { it.id == id }
    override fun setAlarm(hour: Int, minute: Int, label: String, days: List<Int>): String? { alarm = "alarme $hour:$minute $label $days"; return null }
    override fun setTimer(seconds: Int, label: String): String? { alarm = "timer $seconds $label"; return null }
    override fun events(from: Long, to: Long) = if (!calendarAllowed) null else events.filter { it.start in from..to }
    override fun addEvent(title: String, start: Long, end: Long, allDay: Boolean, location: String, description: String, remindMinutes: Int?): Result<Pair<Long, String>> {
        val id = (events.size + 1).toLong(); events += CalendarEvent(id, title, start, end, allDay, location, description, "Pessoal"); return Result.success(id to "Pessoal")
    }
    override fun deleteEvent(id: Long): Result<String> = events.firstOrNull { it.id == id }?.let { events.remove(it); Result.success(it.title) } ?: Result.failure(IllegalStateException("Não achei o compromisso $id."))
}

class CelularTest {
    private val phone = FakePhone()
    private val now = LocalDateTime.of(2026, 12, 30, 10, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
    private val tools = PhoneTools({ phone }, { now })

    @Test fun criaListaEApagaLembrete() {
        val o = JSONObject(tools.createReminder(JSONObject().put("texto", "Pagar a fatura").put("quando", "2026-12-31 09:00")))
        assertTrue(o.toString(), o.optBoolean("ok"))
        assertEquals("quinta-feira, 31/12/2026 às 09:00", o.getString("quando"))
        val list = JSONObject(tools.listReminders()).getJSONArray("lembretes")
        assertEquals("Pagar a fatura", list.getJSONObject(0).getString("texto"))
        assertEquals("Pagar a fatura", JSONObject(tools.deleteReminder(JSONObject().put("id", o.getString("id")))).getString("apagado"))
        assertTrue(phone.list.isEmpty())
    }

    @Test fun horarioPassadoRecusaOuPulaParaAProximaVez() {
        assertTrue(JSONObject(tools.createReminder(JSONObject().put("texto", "x").put("quando", "2026-12-29T08:00"))).getString("erro").contains("já passou"))
        val d = JSONObject(tools.createReminder(JSONObject().put("texto", "Remédio").put("quando", "2026-12-29T08:00").put("repetir", "diário")))
        assertEquals("quinta-feira, 31/12/2026 às 08:00", d.getString("quando"))
        assertTrue(JSONObject(tools.createReminder(JSONObject().put("texto", "x").put("quando", "amanhã"))).getString("erro").contains("formato"))
        // Dias úteis: de sexta 08:00 pula para segunda.
        val fri = LocalDateTime.of(2027, 1, 1, 8, 0).atZone(phone.zoneId).toInstant().toEpochMilli()
        assertEquals("segunda-feira, 04/01/2027 às 08:00", TimeText.show(TimeText.next(fri, "dias_uteis", phone.zoneId, fri)!!, phone.zoneId))
    }

    @Test fun alarmeETimer() {
        assertTrue(JSONObject(tools.alarm(JSONObject().put("hora", "6:30").put("dias", "seg,ter,qua").put("nome", "Academia"))).optBoolean("ok"))
        assertEquals("alarme 6:30 Academia [2, 3, 4]", phone.alarm)
        tools.alarm(JSONObject().put("timer_minutos", 25).put("nome", "Pomodoro"))
        assertEquals("timer 1500 Pomodoro", phone.alarm)
        assertTrue(JSONObject(tools.alarm(JSONObject().put("hora", "25:00"))).getString("erro").contains("inválida"))
    }

    @Test fun agendaVerCriarApagarEPermissao() {
        val c = JSONObject(tools.addEvent(JSONObject().put("titulo", "Dentista").put("inicio", "2026-12-31T14:00").put("local", "Centro")))
        assertTrue(c.toString(), c.optBoolean("ok")); assertEquals("quinta-feira, 31/12/2026 às 15:00", c.getString("fim"))
        val v = JSONObject(tools.listEvents(JSONObject()))
        assertEquals(1, v.getInt("total")); assertEquals("Dentista", v.getJSONArray("compromissos").getJSONObject(0).getString("titulo"))
        assertEquals("Dentista", JSONObject(tools.deleteEvent(JSONObject().put("id", 1))).getString("apagado"))
        phone.calendarAllowed = false
        assertTrue(JSONObject(tools.listEvents(JSONObject())).getString("erro").contains("aba Celular"))
        assertTrue(JSONObject(tools.addEvent(JSONObject().put("titulo", "x").put("inicio", "2026-12-31T14:00").put("fim", "2026-12-31T13:00"))).getString("erro").contains("depois do início"))
    }

    @Test fun mudarNoCelularSempreEsperaOSimEMostraOQueVaiFazer() {
        for (f in listOf("lembrete_criar", "lembrete_apagar", "alarme_criar", "agenda_criar", "agenda_apagar"))
            assertEquals(f, ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy(f, mapOf(ToolNames.CELULAR_MUDAR to ToolPolicy.LIBERADA)))
        assertEquals(ToolNames.CELULAR_LER, ToolNames.groupOf("agenda_ver"))
        assertEquals("Lembrete: Pagar\nQuando: 2026-12-31 09:00\nRepete: mensal",
            permissionPreview("lembrete_criar", JSONObject().put("texto", "Pagar").put("quando", "2026-12-31T09:00").put("repetir", "mensal").toString()))
        assertTrue(permissionPreview("alarme_criar", JSONObject().put("timer_minutos", 25).toString()).startsWith("Timer de 25 minutos"))
        assertTrue(phoneWorkflow(setOf("agenda_ver"), "2026-12-30T10:00").contains("2026-12-30T10:00"))
        assertEquals("", phoneWorkflow(setOf("calculadora"), "x"))
    }
}
