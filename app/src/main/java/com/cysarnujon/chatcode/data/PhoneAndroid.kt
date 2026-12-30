package com.cysarnujon.chatcode.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cysarnujon.chatcode.MainActivity
import com.cysarnujon.chatcode.R
import com.cysarnujon.chatcode.core.CalendarEvent
import com.cysarnujon.chatcode.core.PhoneActions
import com.cysarnujon.chatcode.core.Reminder
import com.cysarnujon.chatcode.core.TimeText
import java.time.ZoneId
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject

/** Lembretes com notificação, alarmes pelo relógio do celular e a agenda do Android. */
class AndroidPhone(context: Context) : PhoneActions {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("chatcode", Context.MODE_PRIVATE)

    companion object {
        const val CHANNEL = "lembretes"
        const val EXTRA_ID = "lembrete_id"

        fun hasPermission(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 || hasPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
        fun canExact(ctx: Context) = Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

        fun ensureChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) ctx.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Lembretes", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    override fun zone(): ZoneId = ZoneId.systemDefault()

    override fun reminders(): List<Reminder> = runCatching {
        val arr = JSONArray(prefs.getString("lembretes", "[]"))
        (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Reminder(o.getString("id"), o.getString("texto"), o.getLong("quando"), o.optString("repetir", "nenhum")) } }
    }.getOrDefault(emptyList())

    private fun store(list: List<Reminder>) {
        prefs.edit().putString("lembretes", JSONArray(list.map {
            JSONObject().put("id", it.id).put("texto", it.text).put("quando", it.at).put("repetir", it.repeat)
        }).toString()).commit()
    }

    override fun saveReminder(r: Reminder) {
        store(reminders().filterNot { it.id == r.id } + r)
        schedule(r)
    }

    override fun deleteReminder(id: String): Boolean {
        val list = reminders()
        if (list.none { it.id == id }) return false
        store(list.filterNot { it.id == id })
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(id))
        return true
    }

    private fun pending(id: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, id.hashCode(), Intent(ctx, ReminderReceiver::class.java).putExtra(EXTRA_ID, id).setAction("com.cysarnujon.chatcode.LEMBRETE.$id"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun schedule(r: Reminder) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending(r.id))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending(r.id))
    }

    fun rescheduleAll() { reminders().forEach { schedule(it) } }

    /** Chamado na hora do lembrete: mostra a notificação e marca a próxima vez, se repete. */
    fun fire(id: String) {
        val r = reminders().firstOrNull { it.id == id } ?: return
        ensureChannel(ctx)
        if (canNotify(ctx)) {
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Lembrete").setContentText(r.text).setStyle(NotificationCompat.BigTextStyle().bigText(r.text))
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(open).build()
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(r.id.hashCode(), n) }
        }
        val next = TimeText.next(r.at, r.repeat, zone(), System.currentTimeMillis())
        if (next == null) store(reminders().filterNot { it.id == id }) else saveReminder(r.copy(at = next))
    }

    override fun setAlarm(hour: Int, minute: Int, label: String, days: List<Int>): String? {
        val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "ChatCode" }).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (days.isNotEmpty()) i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        return start(i)
    }

    override fun setTimer(seconds: Int, label: String): String? = start(
        Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "ChatCode" })
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    private fun start(i: Intent): String? {
        if (i.resolveActivity(ctx.packageManager) == null) return "O celular não tem um app de relógio que aceite alarmes de outros apps."
        return runCatching { ctx.startActivity(i) }.exceptionOrNull()?.let { "O relógio não abriu: ${it.message}" }
    }

    override fun events(from: Long, to: Long): List<CalendarEvent>? {
        if (!hasPermission(ctx, Manifest.permission.READ_CALENDAR)) return null
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, from); android.content.ContentUris.appendId(it, to)
        }.build()
        val cols = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.DESCRIPTION, CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
        val out = mutableListOf<CalendarEvent>()
        ctx.contentResolver.query(uri, cols, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
            while (c.moveToNext()) out += CalendarEvent(c.getLong(0), c.getString(1).orEmpty(), c.getLong(2), c.getLong(3), c.getInt(4) == 1,
                c.getString(5).orEmpty(), c.getString(6).orEmpty(), c.getString(7).orEmpty())
        }
        return out
    }

    /** A agenda onde gravar: a principal da conta; sem nenhuma, cria uma agenda "ChatCode" só no celular. */
    private fun writableCalendar(): Pair<Long, String> {
        val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.VISIBLE)
        val found = mutableListOf<Triple<Long, String, Int>>()
        ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(4) < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR || c.getInt(5) == 0) continue
                val score = (if (c.getInt(2) == 1) 2 else 0) + (if (c.getString(3) != CalendarContract.ACCOUNT_TYPE_LOCAL) 1 else 0)
                found += Triple(c.getLong(0), c.getString(1).orEmpty(), score)
            }
        }
        found.maxByOrNull { it.third }?.let { return it.first to it.second }
        val v = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, "ChatCode"); put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, "ChatCode"); put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "ChatCode")
            put(CalendarContract.Calendars.CALENDAR_COLOR, 0xFFE879F9.toInt()); put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, "ChatCode"); put(CalendarContract.Calendars.VISIBLE, 1); put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
        }
        val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, "ChatCode").appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        val created = ctx.contentResolver.insert(uri, v) ?: throw IllegalStateException("O celular não tem agenda e não deixou criar uma.")
        return android.content.ContentUris.parseId(created) to "ChatCode (só neste celular)"
    }

    override fun addEvent(title: String, start: Long, end: Long, allDay: Boolean, location: String, description: String, remindMinutes: Int?): Result<Pair<Long, String>> = runCatching {
        if (!hasPermission(ctx, Manifest.permission.WRITE_CALENDAR)) throw IllegalStateException("Falta permitir o acesso à agenda: abra o menu lateral, aba Celular, e toque em Permitir agenda.")
        val (calId, calName) = writableCalendar()
        val v = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calId); put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description); put(CalendarContract.Events.EVENT_LOCATION, location)
            if (allDay) {
                val day = java.time.Instant.ofEpochMilli(start).atZone(zone()).toLocalDate()
                put(CalendarContract.Events.DTSTART, day.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND, day.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli())
                put(CalendarContract.Events.ALL_DAY, 1); put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                put(CalendarContract.Events.DTSTART, start); put(CalendarContract.Events.DTEND, end)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
        }
        val uri = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: throw IllegalStateException("A agenda não aceitou o compromisso.")
        val id = android.content.ContentUris.parseId(uri)
        if (remindMinutes != null && remindMinutes >= 0) ctx.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, id); put(CalendarContract.Reminders.MINUTES, remindMinutes)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        })
        id to calName
    }

    override fun deleteEvent(id: Long): Result<String> = runCatching {
        if (!hasPermission(ctx, Manifest.permission.WRITE_CALENDAR)) throw IllegalStateException("Falta permitir o acesso à agenda: aba Celular, Permitir agenda.")
        val uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        val title = ctx.contentResolver.query(uri, arrayOf(CalendarContract.Events.TITLE), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: throw IllegalStateException("Não achei o compromisso $id.")
        if (ctx.contentResolver.delete(uri, null, null) < 1) throw IllegalStateException("A agenda não deixou apagar \"$title\".")
        title
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(AndroidPhone.EXTRA_ID)?.let { AndroidPhone(context).fire(it) }
    }
}

/** Depois de reiniciar o celular, marca de novo os lembretes. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.MY_PACKAGE_REPLACED") AndroidPhone(context).rescheduleAll()
    }
}

/** Os dados do Assessor num arquivo do app (só neste celular). */
class FileAdvisorStore(private val file: java.io.File) : com.cysarnujon.chatcode.core.AdvisorStore {
    @Synchronized override fun load(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    @Synchronized override fun save(data: JSONObject) {
        val tmp = java.io.File(file.parentFile, file.name + ".tmp")
        tmp.writeText(data.toString()); if (!tmp.renameTo(file)) { file.writeText(data.toString()); tmp.delete() }
    }
}
