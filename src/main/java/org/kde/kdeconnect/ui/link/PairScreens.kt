package org.kde.kdeconnect.ui.link

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.kde.kdeconnect_tp.R

@Composable
fun ScanScreen(
    camera: Boolean,
    locked: Boolean,
    linkOffered: Boolean,
    onBack: () -> Unit,
    onScanned: (String) -> Unit,
    onPairLink: () -> Unit,
    onAllowCamera: () -> Unit,
    viewfinder: @Composable () -> Unit = { CameraScanner(onScanned, Modifier.fillMaxSize()) },
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (camera) viewfinder()
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            TopBar(title = stringResource(R.string.link_scan_title), onBack = onBack, tint = Color.White)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (camera) {
                    ScanCorners(locked = locked)
                } else {
                    Column(
                        Modifier.widthIn(max = 360.dp).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            stringResource(R.string.link_camera_off),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        PrimaryButton(stringResource(R.string.link_camera_allow), onAllowCamera)
                    }
                }
            }
            if (linkOffered) {
                LinkCard(Modifier.padding(16.dp).widthIn(max = 520.dp).align(Alignment.CenterHorizontally)) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.link_code_from_link), style = MaterialTheme.typography.titleMedium, color = link.ink)
                        Text(stringResource(R.string.link_code_from_link_why), style = MaterialTheme.typography.bodySmall, color = link.muted)
                        PrimaryButton(
                            text = stringResource(R.string.link_pair_button),
                            onClick = onPairLink,
                            modifier = Modifier.padding(top = 10.dp),
                            enabled = !locked,
                        )
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().padding(start = 26.dp, end = 26.dp, top = 18.dp, bottom = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(stringResource(R.string.link_scan_tip), style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        stringResource(R.string.link_scan_where),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.75f),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
fun WaitingScreen(thisDevice: String, reaching: Boolean, onCancel: () -> Unit) {
    Centred(
        icon = R.drawable.ic_link_laptop,
        title = stringResource(R.string.link_your_laptop),
        text = stringResource(R.string.link_waiting_text, thisDevice),
        extra = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = link.accent, strokeWidth = 2.5.dp, trackColor = link.faint)
                Text(
                    stringResource(if (reaching) R.string.link_reaching else R.string.link_waiting),
                    style = MaterialTheme.typography.bodySmall,
                    color = link.muted,
                )
            }
        },
    ) {
        QuietButton(stringResource(R.string.link_cancel), onCancel)
    }
}

@Composable
fun LinkedScreen(laptop: String, onDone: () -> Unit) {
    Centred(
        icon = R.drawable.ic_link_check,
        title = stringResource(R.string.link_linked_title, laptop),
        text = stringResource(R.string.link_linked_text, laptop),
    ) {
        PrimaryButton(stringResource(R.string.link_done), onDone)
    }
}

@Composable
fun FailedScreen(reason: String, onRetry: () -> Unit) {
    Centred(
        icon = R.drawable.ic_link_laptop,
        title = stringResource(R.string.link_pair_failed),
        text = reason,
    ) {
        PrimaryButton(stringResource(R.string.link_try_again), onRetry)
    }
}

@Composable
private fun Centred(
    @DrawableRes icon: Int,
    title: String,
    text: String,
    extra: @Composable () -> Unit = {},
    bottom: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxHeight().widthIn(max = 520.dp)) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            ) {
                TonalCircle(icon, 80.dp, 38.dp)
                Text(title, style = MaterialTheme.typography.headlineMedium, color = link.ink, textAlign = TextAlign.Center)
                if (text.isNotEmpty()) {
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = link.muted, textAlign = TextAlign.Center)
                }
                extra()
            }
            Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 34.dp)) { bottom() }
        }
    }
}
