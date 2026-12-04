package org.kde.kdeconnect.ui.link

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.kde.kdeconnect.backends.mars.notify.LaptopNotifications
import org.kde.kdeconnect.backends.mars.notify.NotificationsListener
import org.kde.kdeconnect.backends.mars.notify.NotifyChoices
import org.kde.kdeconnect.backends.mars.notify.PostingApp
import org.kde.kdeconnect_tp.R

@Composable
fun NotificationsOnLaptop() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var on by remember { mutableStateOf(NotifyChoices.on(context)) }
    var granted by remember { mutableStateOf(NotificationsListener.granted(context)) }
    var apps by remember { mutableStateOf(emptyList<PostingApp>()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            granted = NotificationsListener.granted(context)
            apps = NotifyChoices.apps(context)
        }
    }
    val flip = { now: Boolean ->
        on = now
        LaptopNotifications.turnOn(context, now)
        if (now && !granted) openAccess(context)
    }
    SectionLabel(stringResource(R.string.link_notify_section))
    LinkCard {
        ListRow(
            title = stringResource(R.string.link_notify_show),
            subtitle = stringResource(R.string.link_notify_show_why),
            wrap = true,
            onClick = { flip(!on) },
        ) {
            LinkSwitch(checked = on, onCheckedChange = flip)
        }
        if (on && !granted) {
            ListRow(
                title = stringResource(R.string.link_notify_allow),
                subtitle = stringResource(R.string.link_notify_allow_why),
                titleColor = link.accent,
                lead = R.drawable.ic_link_bell,
                wrap = true,
                divider = true,
                onClick = { openAccess(context) },
            )
            ListRow(
                title = stringResource(R.string.link_notify_restricted),
                subtitle = stringResource(R.string.link_notify_restricted_why),
                wrap = true,
                divider = true,
                onClick = { openAppInfo(context) },
            )
        }
        if (on && granted) {
            if (apps.isEmpty()) ListRow(title = stringResource(R.string.link_notify_no_apps), wrap = true, divider = true)
            apps.forEach { AppSwitch(it) }
        }
    }
}

@Composable
private fun AppSwitch(app: PostingApp) {
    val context = LocalContext.current
    var allowed by remember(app.packageName) { mutableStateOf(app.on) }
    val flip = { now: Boolean ->
        allowed = now
        LaptopNotifications.appTurned(context, app.packageName, now)
    }
    ListRow(title = app.label, divider = true, onClick = { flip(!allowed) }) {
        LinkSwitch(checked = allowed, onCheckedChange = flip)
    }
}

private fun openAccess(context: Context) {
    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NotificationsListener.component(context).flattenToString())
    try {
        context.startActivity(detail)
    } catch (_: ActivityNotFoundException) {
        runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }
}

private fun openAppInfo(context: Context) {
    val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(info) }
}
