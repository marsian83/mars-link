package org.kde.kdeconnect.ui.link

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
import org.kde.kdeconnect.backends.mars.clipboard.CopyWatch
import org.kde.kdeconnect_tp.R

@Composable
fun CopiesOnTheirOwn() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var on by remember { mutableStateOf(CopyWatch.on(context)) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { on = CopyWatch.on(context) }
    }
    LinkCard {
        ListRow(
            title = stringResource(R.string.link_copies),
            subtitle = stringResource(R.string.link_copies_why),
            wrap = true,
            onClick = { CopyWatch.openSwitch(context) },
        ) {
            LinkSwitch(checked = on, onCheckedChange = { CopyWatch.openSwitch(context) })
        }
        if (!on) {
            ListRow(
                title = stringResource(R.string.link_copies_restricted),
                subtitle = stringResource(R.string.link_copies_restricted_why),
                wrap = true,
                divider = true,
                onClick = { CopyWatch.openAppInfo(context) },
            )
        }
    }
}
