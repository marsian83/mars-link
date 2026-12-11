package com.marslinux.link.ui.link

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.marslinux.link.LinkApp
import com.marslinux.link.backends.mars.AppUpdates
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.backends.mars.Face
import com.marslinux.link.backends.mars.Laptop
import com.marslinux.link.backends.mars.Reach
import com.marslinux.link.backends.mars.UpdateCheck
import com.marslinux.link.backends.mars.clipboard.ClipSync
import com.marslinux.link.helpers.ThreadHelper
import com.marslinux.link.plugins.Plugin
import com.marslinux.link.plugins.mpris.MprisPlugin
import com.marslinux.link.ui.PairWithLaptopActivity
import com.marslinux.link.BuildConfig
import com.marslinux.link.R
import java.util.Date
import java.util.Locale

class LinkSettingsActivity : ComponentActivity() {
    private var updatesAllowed by mutableStateOf(true)
    private var wallpaperShown by mutableStateOf(false)
    private val pickPicture = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::picked) }

    override fun onResume() {
        super.onResume()
        updatesAllowed = packageManager.canRequestPackageInstalls()
        wallpaperShown = Face.pictureShown(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LinkTheme {
                val laptops = rememberLaptops()
                LaunchedEffect(laptops) {
                    if (laptops?.isEmpty() == true) finish()
                }
                SettingsScreen(
                    laptops = laptops.orEmpty(),
                    switches = Switches(
                        can = { laptop, plugin -> Laptops.can(this, laptop.key, plugin) },
                        allow = { laptop, plugin, allowed -> Laptops.allow(this, laptop.key, plugin, allowed) },
                        copies = { laptop -> ClipSync.allowed(this, laptop.key) },
                        allowCopies = { laptop, allowed -> ClipSync.allow(this, laptop.key, allowed) },
                    ),
                    pairedAt = { Laptops.pairedAt(this, it.key) },
                    onBack = ::finish,
                    onPairAnother = { startActivity(Intent(this, PairWithLaptopActivity::class.java)) },
                    onUnpair = ::unpair,
                    onAllowUpdates = if (updatesAllowed) null else ::allowUpdates,
                    updateCheck = AppUpdates.checked.collectAsState().value,
                    onCheckUpdates = ::checkUpdates,
                    wallpaperShown = wallpaperShown,
                    onShowWallpaper = ::showWallpaper,
                    notifications = { NotificationsOnLaptop() },
                    onAbout = { startActivity(Intent(this, AboutActivity::class.java)) },
                )
            }
        }
    }

    private fun allowUpdates() {
        val request = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
        runCatching { startActivity(request) }
    }

    private fun showWallpaper(show: Boolean) {
        if (show) {
            pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            return
        }
        wallpaperShown = false
        val app = applicationContext
        ThreadHelper.runOnNewThread { Face.hidePicture(app) }
    }

    private fun picked(picture: Uri) {
        val app = applicationContext
        lifecycleScope.launch {
            val shown = withContext(Dispatchers.IO) { Face.showPicture(app, picture) }
            if (!shown) Toast.makeText(app, R.string.link_picture_failed, Toast.LENGTH_SHORT).show()
            wallpaperShown = Face.pictureShown(app)
        }
    }

    private fun checkUpdates() {
        val app = applicationContext
        ThreadHelper.runOnNewThread { AppUpdates.check(app) }
    }

    private fun unpair(laptop: Laptop) {
        val app = applicationContext
        Laptops.forget(app, laptop.key)
        val device = LinkApp.getInstance().getDevice(laptop.key)
        if (device != null) {
            device.unpair()
            return
        }
        ThreadHelper.runOnNewThread {
            Reach.start(app)
            runCatching { Core.ask("forget", "device" to laptop.key) }
        }
    }
}

class Switches(
    val can: (Laptop, Class<out Plugin>) -> Boolean,
    val allow: (Laptop, Class<out Plugin>, Boolean) -> Unit,
    val copies: (Laptop) -> Boolean = { true },
    val allowCopies: (Laptop, Boolean) -> Unit = { _, _ -> },
)

@Composable
fun SettingsScreen(
    laptops: List<Laptop>,
    switches: Switches,
    pairedAt: (Laptop) -> Long?,
    onBack: () -> Unit,
    onPairAnother: () -> Unit,
    onUnpair: (Laptop) -> Unit,
    asking: Laptop? = null,
    onAllowUpdates: (() -> Unit)? = null,
    updateCheck: UpdateCheck = UpdateCheck.IDLE,
    onCheckUpdates: () -> Unit = {},
    wallpaperShown: Boolean = false,
    onShowWallpaper: (Boolean) -> Unit = {},
    notifications: @Composable () -> Unit = {},
    onAbout: () -> Unit = {},
) {
    var unpairing by remember { mutableStateOf(asking) }
    Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxHeight().widthIn(max = 560.dp)) {
            TopBar(title = stringResource(R.string.link_settings), onBack = onBack)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                laptops.forEach { laptop -> LaptopSettings(laptop, switches, pairedAt(laptop)) }
                notifications()
                LinkCard {
                    ListRow(
                        title = stringResource(R.string.link_show_wallpaper),
                        subtitle = stringResource(R.string.link_show_wallpaper_why),
                        wrap = true,
                        onClick = { onShowWallpaper(!wallpaperShown) },
                    ) {
                        LinkSwitch(checked = wallpaperShown, onCheckedChange = onShowWallpaper)
                    }
                }
                onAllowUpdates?.let { allow ->
                    LinkCard {
                        ListRow(
                            title = stringResource(R.string.link_allow_updates),
                            subtitle = stringResource(R.string.link_ask_updates_why),
                            titleColor = link.accent,
                            lead = R.drawable.ic_link_update,
                            wrap = true,
                            onClick = allow,
                        )
                    }
                }
                LinkCard {
                    val busy = updateCheck in setOf(UpdateCheck.CHECKING, UpdateCheck.DOWNLOADING, UpdateCheck.INSTALLING)
                    ListRow(
                        title = stringResource(R.string.link_check_updates),
                        subtitle = checkText(updateCheck)?.let { stringResource(it) },
                        titleColor = link.accent,
                        lead = R.drawable.ic_link_update,
                        wrap = true,
                        onClick = if (busy) null else onCheckUpdates,
                    )
                }
                LinkCard {
                    ListRow(
                        title = stringResource(R.string.link_pair_another),
                        titleColor = link.accent,
                        onClick = onPairAnother,
                    )
                    laptops.forEach { laptop ->
                        ListRow(
                            title = stringResource(R.string.link_unpair, laptop.name),
                            titleColor = link.red,
                            divider = true,
                            onClick = { unpairing = laptop },
                        )
                    }
                }
                LinkCard {
                    ListRow(
                        title = stringResource(R.string.link_about),
                        subtitle = stringResource(R.string.link_about_version, BuildConfig.VERSION_NAME),
                        onClick = onAbout,
                    )
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
    unpairing?.let { laptop ->
        AlertDialog(
            onDismissRequest = { unpairing = null },
            containerColor = link.card,
            title = { Text(stringResource(R.string.link_unpair_title, laptop.name)) },
            text = { Text(stringResource(R.string.link_unpair_text, laptop.name)) },
            dismissButton = {
                TextButton(onClick = { unpairing = null }) { Text(stringResource(R.string.link_cancel)) }
            },
            confirmButton = {
                TextButton(onClick = {
                    unpairing = null
                    onUnpair(laptop)
                }) { Text(stringResource(R.string.link_unpair_button), color = link.red) }
            },
        )
    }
}

@Composable
private fun LaptopSettings(laptop: Laptop, switches: Switches, pairedAt: Long?) {
    val context = LocalContext.current
    val how = linkedText(laptop)
    LinkCard {
        ListRow(
            title = laptop.name,
            subtitle = pairedAt?.let { "$how · ${stringResource(R.string.link_paired_on, shortDate(context, it))}" } ?: how,
            lead = R.drawable.ic_link_laptop,
        )
    }
    SectionLabel(stringResource(R.string.link_can, laptop.name))
    LinkCard {
        Can(
            remember(laptop.key) { switches.copies(laptop) },
            { switches.allowCopies(laptop, it) },
            R.string.link_can_clipboard,
            stringResource(R.string.link_can_clipboard_why),
            false,
        )
        Can(
            remember(laptop.key) { switches.can(laptop, MprisPlugin::class.java) },
            { switches.allow(laptop, MprisPlugin::class.java, it) },
            R.string.link_can_music,
            stringResource(R.string.link_can_music_why, laptop.name),
            false,
        )
    }
}

@Composable
private fun Can(allowedAtFirst: Boolean, onFlip: (Boolean) -> Unit, @StringRes title: Int, why: String, divider: Boolean) {
    var allowed by remember(allowedAtFirst) { mutableStateOf(allowedAtFirst) }
    val flip = { now: Boolean ->
        allowed = now
        onFlip(now)
    }
    ListRow(
        title = stringResource(title),
        subtitle = why,
        wrap = true,
        divider = divider,
        onClick = { flip(!allowed) },
    ) {
        LinkSwitch(checked = allowed, onCheckedChange = flip)
    }
}

@StringRes
private fun checkText(check: UpdateCheck): Int? = when (check) {
    UpdateCheck.IDLE -> null
    UpdateCheck.CHECKING -> R.string.link_check_asking
    UpdateCheck.NO_LAPTOP -> R.string.link_check_no_laptop
    UpdateCheck.NO_ANSWER -> R.string.link_check_no_answer
    UpdateCheck.UP_TO_DATE -> R.string.link_check_up_to_date
    UpdateCheck.DOWNLOADING -> R.string.link_check_downloading
    UpdateCheck.WAITING -> R.string.link_check_waiting
    UpdateCheck.INSTALLING -> R.string.link_check_installing
    UpdateCheck.FAILED -> R.string.link_check_failed
}

private fun shortDate(context: Context, at: Long): String {
    val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
    return DateFormat.format(DateFormat.getBestDateTimePattern(locale, "dMMM"), Date(at)).toString()
}
