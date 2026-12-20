package com.marslinux.link.backends.mars.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.marslinux.link.R
import com.marslinux.link.backends.mars.call.CallReader
import com.marslinux.link.backends.mars.call.CallRules

object NoteReader {
    private const val MEDIA_TEMPLATE = "Media"
    private const val MESSAGING_TEMPLATE = "MessagingStyle"
    private const val LONGEST_TITLE = 300
    private const val LONGEST_TEXT = 4000

    fun keptOffLockScreen(ranking: Ranking?): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ranking?.lockscreenVisibilityOverride == Notification.VISIBILITY_SECRET

    fun read(context: Context, posted: StatusBarNotification, ranking: Ranking?, update: Boolean): Note? {
        val notification = posted.notification
        val extras = notification.extras
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val title = (extras.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: extras.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString().orEmpty().take(LONGEST_TITLE)
        val text = text(notification).take(LONGEST_TEXT)
        if (CallRules.isCall(template, notification.category, CallReader.callType(extras))) return null
        val importance = ranking?.importance ?: NotificationManager.IMPORTANCE_UNSPECIFIED
        val seen = Seen(
            ownApp = posted.packageName == context.packageName,
            ongoing = posted.isOngoing || notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            groupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            media = extras.containsKey(Notification.EXTRA_MEDIA_SESSION) || MEDIA_TEMPLATE in template,
            importance = importance,
            hasWords = title.isNotBlank() || text.isNotBlank(),
        )
        if (!NotifyRules.travels(seen)) return null
        val appName = PostingApps.label(context, posted.packageName)
        NotifyChoices.saw(context, posted.packageName, appName)
        if (!NotifyChoices.appOn(context, posted.packageName)) return null
        val secret = notification.visibility == Notification.VISIBILITY_SECRET || keptOffLockScreen(ranking)
        val picked = if (secret) {
            Picked(emptyList(), emptyList(), null)
        } else {
            NotifyRules.pick(choices(notification), withScreens = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        }
        val alertsOnce = notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        return Note(
            key = posted.key,
            app = posted.packageName,
            appName = appName,
            title = if (secret) "" else title,
            text = if (secret) context.getString(R.string.link_notify_hidden) else text,
            icon = PostingApps.icon(context, posted.packageName)?.hash,
            actions = picked.buttons,
            screens = picked.screens,
            reply = picked.reply,
            chat = notification.category == Notification.CATEGORY_MESSAGE || MESSAGING_TEMPLATE in template,
            silent = NotifyRules.quiet(importance) || (update && alertsOnce),
            clearable = posted.isClearable,
            opens = !secret && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                notification.contentIntent?.isActivity == true,
            posted = posted.postTime,
        )
    }

    fun endsWithOwnMessage(notification: Notification): Boolean {
        val style = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) }.getOrNull()
            ?: return false
        val sender = style.messages.lastOrNull()?.person ?: return style.messages.isNotEmpty()
        val user = style.user
        if (sender.key != null) return sender.key == user.key
        return sender.name != null && sender.name.toString() == user.name?.toString()
    }

    fun actionLabels(notification: Notification): List<String> =
        notification.actions.orEmpty().map { NotifyRules.label(it.title) }

    private fun text(notification: Notification): String {
        val extras = notification.extras
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { return it.toString() }
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.takeIf { it.isNotEmpty() }?.let { lines ->
            return lines.joinToString("\n")
        }
        return extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
    }

    private fun choices(notification: Notification): List<Choice> =
        notification.actions.orEmpty().mapIndexed { index, action ->
            Choice(
                index = index,
                label = NotifyRules.label(action.title),
                takesText = action.remoteInputs.orEmpty().any { it.allowFreeFormInput },
                opensScreen = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && action.actionIntent?.isActivity == true,
                suggested = action.isContextual,
                firesSomething = action.actionIntent != null,
            )
        }
}
