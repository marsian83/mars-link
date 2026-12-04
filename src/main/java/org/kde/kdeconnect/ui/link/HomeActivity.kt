package org.kde.kdeconnect.ui.link

import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.backends.mars.Files
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect.backends.mars.clipboard.Clip
import org.kde.kdeconnect.backends.mars.clipboard.DeviceClip
import org.kde.kdeconnect.ui.PairWithLaptopActivity
import org.kde.kdeconnect_tp.R

class HomeActivity : ComponentActivity() {
    private var clip by mutableStateOf<Clip>(Clip.Empty)
    private var clipStamp = -1L
    private var sendingTo: String? = null

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val laptop = sendingTo
        if (laptop != null && uris.isNotEmpty()) Files.send(this, laptop, uris)
    }

    private val clipChanged = ClipboardManager.OnPrimaryClipChangedListener { readClip() }

    private val askNearby = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    private var askedNearby = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        BackgroundService.Start(this)
        sendingTo = savedInstanceState?.getString(SENDING_TO)
        askedNearby = savedInstanceState != null
        setContent {
            LinkTheme {
                val laptops = rememberLaptops()
                val looks = rememberLooks()
                var picks by remember { mutableIntStateOf(0) }
                LaunchedEffect(laptops) { laptops?.let(Looks::laptopsChanged) }
                when {
                    laptops == null -> Box(Modifier.fillMaxSize())
                    laptops.isEmpty() -> Welcome(::pair)
                    else -> {
                        LaunchedEffect(Unit) { askMissingNearby() }
                        HomeScreen(
                            laptops = laptops,
                            target = remember(laptops, picks) { Laptops.target(this, laptops) } ?: laptops.first(),
                            clip = clip,
                            looks = looks,
                            onLook = { Looks.start(this, it) },
                            onChoose = {
                                Laptops.choose(this, it)
                                picks++
                            },
                            onSettings = ::openSettings,
                            onSendFiles = ::sendFiles,
                            onSendClipboard = ::sendClipboard,
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SENDING_TO, sendingTo)
    }

    override fun onResume() {
        super.onResume()
        getSystemService<ClipboardManager>()?.addPrimaryClipChangedListener(clipChanged)
    }

    override fun onPause() {
        getSystemService<ClipboardManager>()?.removePrimaryClipChangedListener(clipChanged)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) readClip()
    }

    private fun readClip() {
        if (!hasWindowFocus()) return
        val manager = getSystemService<ClipboardManager>() ?: return
        val stamp = manager.primaryClipDescription?.timestamp ?: 0L
        if (stamp == clipStamp && stamp != 0L) return
        clipStamp = stamp
        clip = DeviceClip.read(this)
    }

    private fun askMissingNearby() {
        if (askedNearby) return
        askedNearby = true
        val missing = LaptopPairing.NEARBY.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) askNearby.launch(missing.toTypedArray())
    }

    private fun pair() = startActivity(Intent(this, PairWithLaptopActivity::class.java))

    private fun openSettings() = startActivity(Intent(this, LinkSettingsActivity::class.java))

    private fun sendClipboard(laptop: Laptop) {
        val clip = DeviceClip.read(this)
        lifecycleScope.launch { Clipboard.send(this@HomeActivity, laptop, clip) }
    }

    private fun sendFiles(laptop: Laptop) {
        sendingTo = laptop.key
        pickFiles.launch(arrayOf("*/*"))
    }

    private companion object {
        const val SENDING_TO = "sendingTo"
    }
}

@Composable
fun HomeScreen(
    laptops: List<Laptop>,
    target: Laptop,
    clip: Clip,
    looks: Map<String, Look>,
    onLook: (Laptop) -> Unit,
    onChoose: (Laptop) -> Unit,
    onSettings: () -> Unit,
    onSendFiles: (Laptop) -> Unit,
    onSendClipboard: (Laptop) -> Unit,
) {
    val actions = @Composable { modifier: Modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(
                text = stringResource(R.string.link_send_files),
                onClick = { onSendFiles(target) },
                icon = R.drawable.ic_link_photo,
            )
            ClipButton(clip) { onSendClipboard(target) }
            Footnote(
                text = if (laptops.size == 1) {
                    stringResource(R.string.link_files_saved, target.name)
                } else {
                    stringResource(R.string.link_files_saved_many)
                },
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        Column(Modifier.fillMaxSize()) {
            TopBar {
                IconButton(onClick = onSettings) {
                    Icon(painterResource(R.drawable.ic_link_gear), stringResource(R.string.link_settings), tint = link.ink)
                }
            }
            if (wide) {
                Row(Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        LaptopChoice(laptops, target, looks, onLook, onChoose)
                    }
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        actions(Modifier.widthIn(max = 440.dp))
                    }
                }
            } else {
                Column(Modifier.weight(1f).widthIn(max = 520.dp).align(Alignment.CenterHorizontally)) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        LaptopChoice(laptops, target, looks, onLook, onChoose)
                    }
                    actions(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 22.dp))
                }
            }
        }
    }
}

@Composable
private fun ClipButton(clip: Clip, onClick: () -> Unit) {
    val shown = when (clip) {
        Clip.Empty -> stringResource(R.string.link_clipboard_empty)
        Clip.Hidden -> stringResource(R.string.link_clipboard_hidden)
        is Clip.Text -> clip.text.lineSequence().map(String::trim).filter(String::isNotEmpty).joinToString(" ")
        is Clip.Picture -> stringResource(R.string.link_clipboard_picture)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(link.tonal)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
    ) {
        Text(stringResource(R.string.link_send_clipboard), style = MaterialTheme.typography.labelLarge, color = link.onTonal)
        Text(
            shown,
            style = MaterialTheme.typography.bodySmall,
            color = link.onTonal.copy(alpha = 0.75f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LaptopChoice(
    laptops: List<Laptop>,
    target: Laptop,
    looks: Map<String, Look>,
    onLook: (Laptop) -> Unit,
    choose: (Laptop) -> Unit,
) {
    if (laptops.size == 1) {
        val laptop = laptops.single()
        LaptopCard(laptop, looks[laptop.key]) { onLook(laptop) }
        return
    }
    LinkCard(Modifier.widthIn(max = 480.dp)) {
        laptops.forEachIndexed { index, laptop ->
            ListRow(
                title = laptop.name,
                subtitle = lookText(laptop, looks[laptop.key]),
                lead = R.drawable.ic_link_laptop,
                divider = index > 0,
                onClick = { choose(laptop) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!laptop.linked) LookButton(laptop, looks[laptop.key]) { onLook(laptop) }
                    if (laptop.key == target.key) Glyph(R.drawable.ic_link_check, link.accent)
                }
            }
        }
    }
}

@Composable
private fun LaptopCard(laptop: Laptop, look: Look?, onLook: () -> Unit) {
    Column(
        modifier = Modifier.padding(vertical = 24.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LookableCircle(laptop, look, onLook)
        Spacer(Modifier.height(10.dp))
        Text(laptop.name, style = MaterialTheme.typography.headlineMedium, color = link.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(laptop.linked)
            Text(lookText(laptop, look), style = MaterialTheme.typography.bodyMedium, color = link.muted)
        }
    }
}

@Composable
fun Welcome(onPair: () -> Unit) {
    Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxHeight().widthIn(max = 520.dp)) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    Modifier.padding(start = 10.dp, end = 10.dp, top = 56.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.link_welcome_title), style = MaterialTheme.typography.displaySmall, color = link.ink)
                    Text(stringResource(R.string.link_welcome_text), style = MaterialTheme.typography.bodyMedium, color = link.muted)
                }
                SectionLabel(stringResource(R.string.link_asks))
                LinkCard(Modifier.padding(vertical = 4.dp)) {
                    Spacer(Modifier.height(6.dp))
                    Ask(R.drawable.ic_link_camera, R.string.link_ask_camera, R.string.link_ask_camera_why)
                    Ask(R.drawable.ic_link_near, R.string.link_ask_nearby, R.string.link_ask_nearby_why)
                    Ask(R.drawable.ic_link_bell, R.string.link_ask_notifications, R.string.link_ask_notifications_why)
                    Ask(R.drawable.ic_link_mic, R.string.link_ask_microphone, R.string.link_ask_microphone_why)
                    Ask(R.drawable.ic_link_batt, R.string.link_ask_background, R.string.link_ask_background_why)
                    Ask(R.drawable.ic_link_copy, R.string.link_ask_copies, R.string.link_ask_copies_why)
                    if (!LocalContext.current.packageManager.canRequestPackageInstalls()) {
                        Ask(R.drawable.ic_link_update, R.string.link_ask_updates, R.string.link_ask_updates_why)
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            PrimaryButton(
                text = stringResource(R.string.link_pair),
                onClick = onPair,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 22.dp),
            )
        }
    }
}

@Composable
private fun Ask(@DrawableRes icon: Int, @StringRes title: Int, @StringRes why: Int) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Glyph(icon, link.accent, 22.dp, Modifier.padding(top = 1.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = link.ink)
            Text(stringResource(why), style = MaterialTheme.typography.bodySmall, color = link.muted)
        }
    }
}
