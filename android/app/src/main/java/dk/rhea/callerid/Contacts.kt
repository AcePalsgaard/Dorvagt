package dk.rhea.callerid

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

/** On-device only: contact names are looked up locally and never sent to the server. */
object Contacts {
    fun allowed(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    // Without READ_CONTACTS, Telecom already excludes contacts from screening.
    // If contact lookup fails, err on the side of letting the call through.
    fun skipScreening(ctx: Context, number: String): Boolean {
        if (!allowed(ctx)) return false
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: true
        }.getOrDefault(true)
    }

    fun name(ctx: Context, number: String): String? {
        if (!allowed(ctx) || number.isBlank()) return null
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) { null }
    }
}
