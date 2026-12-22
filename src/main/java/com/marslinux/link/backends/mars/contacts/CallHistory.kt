package com.marslinux.link.backends.mars.contacts

import android.content.Context
import android.provider.CallLog.Calls
import androidx.annotation.WorkerThread

object CallHistory {
    @WorkerThread
    fun read(context: Context): List<PastCall> {
        val newest = Calls.CONTENT_URI.buildUpon()
            .appendQueryParameter(Calls.LIMIT_PARAM_KEY, ContactsPackets.HISTORY_MOST.toString())
            .build()
        val columns = arrayOf(Calls._ID, Calls.NUMBER, Calls.CACHED_NAME, Calls.TYPE, Calls.DATE, Calls.DURATION, Calls.PHONE_ACCOUNT_ID)
        return context.contentResolver.rows(newest, columns, sort = "${Calls.DATE} DESC") { cursor ->
            val kind = ContactsPackets.callKind(cursor.getInt(3)) ?: return@rows null
            PastCall(
                id = cursor.getLong(0).toString(),
                number = cursor.getString(1).orEmpty(),
                name = cursor.getString(2)?.takeIf(String::isNotBlank),
                kind = kind,
                whenMs = cursor.getLong(4),
                seconds = cursor.getLong(5),
                sim = cursor.getString(6)?.takeIf(String::isNotBlank),
            )
        }
    }
}
