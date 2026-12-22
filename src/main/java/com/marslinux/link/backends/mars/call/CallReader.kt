package com.marslinux.link.backends.mars.call

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import androidx.core.os.BundleCompat
import com.marslinux.link.backends.mars.notify.NoteReader

object CallReader {
    private const val EXTRA_CALL_TYPE = "android.callType"
    private const val EXTRA_CALL_PERSON = "android.callPerson"
    private const val EXTRA_CALL_IS_VIDEO = "android.callIsVideo"
    private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
    private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"

    fun read(posted: StatusBarNotification, ranking: Ranking?, audioMode: Int, callApps: Set<String>, dialers: Set<String>): CallRecord? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val notification = posted.notification
        val extras = notification.extras
        val person = BundleCompat.getParcelable(extras, EXTRA_CALL_PERSON, Person::class.java)
        val secret = notification.visibility == Notification.VISIBILITY_SECRET || NoteReader.keptOffLockScreen(ranking)
        return CallRules.record(
            CallSeen(
                key = posted.key,
                template = extras.getString(Notification.EXTRA_TEMPLATE),
                category = notification.category,
                callType = callType(extras),
                title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                personName = person?.name?.toString(),
                personUri = person?.uri,
                video = extras.getBoolean(EXTRA_CALL_IS_VIDEO),
                canDecline = intent(notification, CallPress.DECLINE) != null,
                canHangUp = intent(notification, CallPress.HANG_UP) != null,
                secret = secret,
                audioMode = audioMode,
                packageName = posted.packageName,
                callApps = callApps,
                text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
                startedAt = notification.`when`.takeIf { it != 0L },
                dialers = dialers,
                chronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER),
            ),
        )
    }

    fun callType(extras: Bundle): Int? = extras.getInt(EXTRA_CALL_TYPE, 0).takeIf { extras.containsKey(EXTRA_CALL_TYPE) }

    fun isCall(posted: StatusBarNotification): Boolean {
        val extras = posted.notification.extras
        return CallRules.isCall(extras.getString(Notification.EXTRA_TEMPLATE), posted.notification.category, callType(extras))
    }

    fun intent(notification: Notification, press: CallPress): PendingIntent? {
        val extra = when (press) {
            CallPress.ANSWER -> EXTRA_ANSWER_INTENT
            CallPress.DECLINE -> EXTRA_DECLINE_INTENT
            CallPress.HANG_UP -> EXTRA_HANG_UP_INTENT
        }
        return BundleCompat.getParcelable(notification.extras, extra, PendingIntent::class.java)
    }

    fun intentToPress(notification: Notification, press: CallPress): PendingIntent? = intent(notification, press)
        ?: when (press) {
            CallPress.DECLINE -> intent(notification, CallPress.HANG_UP)
            CallPress.HANG_UP -> intent(notification, CallPress.DECLINE)
            CallPress.ANSWER -> null
        }
}
