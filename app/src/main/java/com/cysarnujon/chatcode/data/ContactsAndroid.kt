package com.cysarnujon.chatcode.data

import android.Manifest
import android.content.Context
import android.provider.ContactsContract
import com.cysarnujon.chatcode.core.Contact
import com.cysarnujon.chatcode.core.ContactsSource
import java.time.MonthDay

/** Lê os contatos do celular (só depois de a pessoa permitir na aba Celular). Nunca muda nada. */
class AndroidContacts(private val context: Context) : ContactsSource {
    private fun allowed() = AndroidPhone.hasPermission(context, Manifest.permission.READ_CONTACTS)

    override fun search(query: String, limit: Int): List<Contact>? {
        if (!allowed()) return null
        val cr = context.contentResolver
        val ids = mutableListOf<Pair<Long, String>>()
        cr.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} LIKE ?", arrayOf("%$query%"),
            "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} ASC"
        )?.use { c -> while (c.moveToNext() && ids.size < limit) ids += c.getLong(0) to (c.getString(1) ?: "") }
        if (ids.isEmpty()) return emptyList()
        val birthdays = birthdayMap(ids.map { it.first })
        return ids.map { (id, name) ->
            Contact(id, name, data(id, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Phone.NUMBER),
                data(id, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Email.ADDRESS),
                birthdays[id]?.first, birthdays[id]?.second)
        }
    }

    private fun data(contactId: Long, mime: String, column: String): List<String> {
        val out = mutableListOf<String>()
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI, arrayOf(column),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?", arrayOf(contactId.toString(), mime), null
        )?.use { c -> while (c.moveToNext()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it !in out) out += it } }
        return out
    }

    /** Aniversário de cada contato: aceita "1990-03-15", "--03-15" e "15/03/1990". */
    private fun birthdayMap(onlyIds: List<Long>?): Map<Long, Pair<MonthDay, Int?>> {
        val out = mutableMapOf<Long, Pair<MonthDay, Int?>>()
        var sel = "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Event.TYPE} = ?"
        val selArgs = mutableListOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString())
        if (onlyIds != null) { sel += " AND ${ContactsContract.Data.CONTACT_ID} IN (${onlyIds.joinToString(",") { "?" }})"; selArgs += onlyIds.map { it.toString() } }
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.CommonDataKinds.Event.START_DATE),
            sel, selArgs.toTypedArray(), null
        )?.use { c -> while (c.moveToNext()) parse(c.getString(1))?.let { out[c.getLong(0)] = it } }
        return out
    }

    private fun parse(raw: String?): Pair<MonthDay, Int?>? {
        val t = raw?.trim() ?: return null
        Regex("""(\d{4})-(\d{2})-(\d{2}).*""").matchEntire(t)?.let { m -> return runCatching { MonthDay.of(m.groupValues[2].toInt(), m.groupValues[3].toInt()) to m.groupValues[1].toInt() }.getOrNull() }
        Regex("""--(\d{2})-?(\d{2})""").matchEntire(t)?.let { m -> return runCatching { MonthDay.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) to null }.getOrNull() }
        Regex("""(\d{1,2})/(\d{1,2})(?:/(\d{4}))?""").matchEntire(t)?.let { m -> return runCatching { MonthDay.of(m.groupValues[2].toInt(), m.groupValues[1].toInt()) to m.groupValues[3].toIntOrNull() }.getOrNull() }
        return null
    }

    override fun birthdays(): List<Contact>? {
        if (!allowed()) return null
        val map = birthdayMap(null)
        if (map.isEmpty()) return emptyList()
        val names = mutableMapOf<Long, String>()
        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            "${ContactsContract.Contacts._ID} IN (${map.keys.joinToString(",")})", null, null
        )?.use { c -> while (c.moveToNext()) names[c.getLong(0)] = c.getString(1) ?: "" }
        return map.map { (id, b) -> Contact(id, names[id] ?: "", data(id, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Phone.NUMBER), emptyList(), b.first, b.second) }
            .filter { it.name.isNotBlank() }
    }
}
