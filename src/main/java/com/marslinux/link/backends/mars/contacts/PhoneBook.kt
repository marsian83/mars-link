package com.marslinux.link.backends.mars.contacts

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.DeletedContacts
import android.util.LruCache
import androidx.annotation.WorkerThread
import androidx.core.graphics.scale
import com.marslinux.link.backends.mars.ShortHash
import java.io.ByteArrayOutputStream

class Thumbnail(val hash: String, val jpeg: ByteArray)

private data class PhoneRow(
    val contact: Long,
    val name: String?,
    val starred: Boolean,
    val photo: Long,
    val updated: Long,
    val number: String,
    val label: String,
)

private data class Stamped(val id: String, val at: Long)

object PhoneBook {
    private const val PICTURE_PX = 96
    private const val JPEG_QUALITY = 90
    private const val HASHES_KEPT = 2048
    private const val JPEG = "image/jpeg"
    private const val AFTER = "> ?"

    private val hashes = LruCache<Long, String>(HASHES_KEPT)

    @WorkerThread
    fun read(context: Context, since: Long): BookChanges {
        val full = ContactsPackets.fullSync(since, System.currentTimeMillis())
        val after = if (full) 0L else since
        val resolver = context.contentResolver
        val rows = phoneRows(context, after)
        val gone = if (full) emptyList() else deleted(resolver, after) + withoutNumbers(resolver, after)
        val upto = maxOf(after, rows.maxOfOrNull(PhoneRow::updated) ?: 0L, gone.maxOfOrNull(Stamped::at) ?: 0L)
        val people = rows.groupBy(PhoneRow::contact).map { (contact, numbers) -> person(context, contact, numbers) }
        return BookChanges(full, upto, people, gone.map(Stamped::id).distinct())
    }

    @WorkerThread
    fun thumbnail(context: Context, contact: Long): Thumbnail? {
        val uri = ContentUris.withAppendedId(Contacts.CONTENT_URI, contact)
        val stored = Contacts.openContactPhotoInputStream(context.contentResolver, uri, false)?.use { it.readBytes() } ?: return null
        val jpeg = fitted(stored) ?: return null
        return Thumbnail(ShortHash.of(jpeg), jpeg)
    }

    private fun person(context: Context, contact: Long, rows: List<PhoneRow>): Person {
        val first = rows.first()
        val numbers = rows.distinctBy { ContactsPackets.digitsOf(it.number) }.map { PhoneNumber(it.number, it.label) }
        return Person(
            id = contact.toString(),
            name = first.name?.takeIf(String::isNotBlank) ?: first.number,
            numbers = numbers,
            starred = first.starred,
            picture = pictureHash(context, contact, first.photo),
        )
    }

    private fun pictureHash(context: Context, contact: Long, photo: Long): String? {
        if (photo <= 0) return null
        return hashes[photo] ?: thumbnail(context, contact)?.hash?.also { hashes.put(photo, it) }
    }

    private fun phoneRows(context: Context, after: Long): List<PhoneRow> {
        val columns = arrayOf(
            Phone.CONTACT_ID,
            Phone.DISPLAY_NAME_PRIMARY,
            Phone.STARRED,
            Phone.PHOTO_ID,
            Phone.CONTACT_LAST_UPDATED_TIMESTAMP,
            Phone.NUMBER,
            Phone.TYPE,
            Phone.LABEL,
        )
        val resources = context.resources
        return context.contentResolver.rows(Phone.CONTENT_URI, columns, Phone.CONTACT_LAST_UPDATED_TIMESTAMP + AFTER, after) { cursor ->
            val number = cursor.getString(5)?.takeIf(String::isNotBlank) ?: return@rows null
            PhoneRow(
                contact = cursor.getLong(0),
                name = cursor.getString(1),
                starred = cursor.getInt(2) != 0,
                photo = if (cursor.isNull(3)) 0L else cursor.getLong(3),
                updated = cursor.getLong(4),
                number = number,
                label = Phone.getTypeLabel(resources, cursor.getInt(6), cursor.getString(7)).toString(),
            )
        }
    }

    private fun deleted(resolver: ContentResolver, after: Long): List<Stamped> {
        val columns = arrayOf(DeletedContacts.CONTACT_ID, DeletedContacts.CONTACT_DELETED_TIMESTAMP)
        return resolver.rows(DeletedContacts.CONTENT_URI, columns, DeletedContacts.CONTACT_DELETED_TIMESTAMP + AFTER, after) { cursor ->
            Stamped(cursor.getLong(0).toString(), cursor.getLong(1))
        }
    }

    private fun withoutNumbers(resolver: ContentResolver, after: Long): List<Stamped> {
        val columns = arrayOf(Contacts._ID, Contacts.CONTACT_LAST_UPDATED_TIMESTAMP)
        val selection = "${Contacts.HAS_PHONE_NUMBER} = 0 AND ${Contacts.CONTACT_LAST_UPDATED_TIMESTAMP}$AFTER"
        return resolver.rows(Contacts.CONTENT_URI, columns, selection, after) { cursor ->
            Stamped(cursor.getLong(0).toString(), cursor.getLong(1))
        }
    }

    private fun fitted(stored: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(stored, 0, stored.size, bounds)
        val side = maxOf(bounds.outWidth, bounds.outHeight)
        if (side <= 0) return null
        if (bounds.outMimeType == JPEG && side <= PICTURE_PX) return stored
        val bitmap = BitmapFactory.decodeByteArray(stored, 0, stored.size) ?: return null
        val ratio = minOf(1f, PICTURE_PX.toFloat() / side)
        val small = bitmap.scale((bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1))
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray()
    }
}

internal fun <T : Any> ContentResolver.rows(
    uri: Uri,
    columns: Array<String>,
    selection: String? = null,
    after: Long? = null,
    sort: String? = null,
    read: (Cursor) -> T?,
): List<T> =
    query(uri, columns, selection, after?.let { arrayOf(it.toString()) }, sort)?.use { cursor ->
        buildList { while (cursor.moveToNext()) read(cursor)?.let(::add) }
    }.orEmpty()
