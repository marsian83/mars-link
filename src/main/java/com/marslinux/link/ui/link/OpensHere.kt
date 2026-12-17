package com.marslinux.link.ui.link

import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.marslinux.link.R
import com.marslinux.link.backends.mars.BluetoothHid
import com.marslinux.link.backends.mars.Laptop
import com.marslinux.link.backends.mars.notify.LaptopNotifications
import com.marslinux.link.backends.mars.notify.NotifyChoices
import com.marslinux.link.backends.mars.notify.OpenHere

@Composable
fun OpensHere(laptop: Laptop) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
    OpensHereSwitch(laptop)
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
private fun OpensHereSwitch(laptop: Laptop) {
    val context = LocalContext.current
    var on by remember(laptop.key) {
        mutableStateOf(NotifyChoices.opensFrom(context, laptop.key) && OpenHere.granted(context))
    }
    var asking by remember(laptop.key) { mutableStateOf(false) }
    var trouble by remember(laptop.key) { mutableStateOf<Int?>(null) }
    val answered = { asked: OpenHere.Asked ->
        if (asking) {
            asking = false
            on = asked == OpenHere.Asked.ALLOWED
            NotifyChoices.setOpensFrom(context, laptop.key, on)
            trouble = if (asked == OpenHere.Asked.NOT_FOUND) R.string.link_can_open_not_found else null
        }
    }
    val prompt = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) answered(OpenHere.Asked.CLOSED)
    }
    val flip = flip@{ now: Boolean ->
        if (!now) {
            on = false
            trouble = null
            LaptopNotifications.stopOpening(context, laptop.key)
            return@flip
        }
        trouble = whyNot(laptop)
        if (trouble != null || asking) return@flip
        asking = true
        if (OpenHere.granted(context)) return@flip answered(OpenHere.Asked.ALLOWED)
        LaptopNotifications.askToShowMarker(laptop.key)
        OpenHere.ask(context, laptop.presence, BluetoothHid.bondedAddress(laptop.key), { prompt.launch(IntentSenderRequest.Builder(it).build()) }, answered)
    }
    ListRow(
        title = stringResource(R.string.link_can_open),
        subtitle = trouble?.let { stringResource(it, laptop.name) } ?: stringResource(R.string.link_can_open_why, laptop.name),
        wrap = true,
        onClick = { flip(!on) },
    ) {
        LinkSwitch(checked = on, onCheckedChange = flip)
    }
}

@StringRes
private fun whyNot(laptop: Laptop): Int? = when {
    !laptop.linked -> R.string.link_can_open_not_linked
    !LaptopNotifications.showsMarker(laptop.key) -> R.string.link_can_open_update
    else -> null
}
