package org.kde.kdeconnect.ui.link

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.backends.mars.AppUpdates
import org.kde.kdeconnect.backends.mars.Core
import org.kde.kdeconnect.backends.mars.Face
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect.backends.mars.Reach
import org.kde.kdeconnect.backends.mars.UpdateCheck
import org.kde.kdeconnect.backends.mars.clipboard.ClipSync
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.mpris.MprisPlugin
import org.kde.kdeconnect.ui.PairWithLaptopActivity
import org.kde.kdeconnect_tp.BuildConfig
import org.kde.kdeconnect_tp.R
import java.util.Date
import java.util.Locale

class LinkSettingsActivity : ComponentActivity() {
    private var updatesAllowed by mutableStateOf(true)
    private var wallpaperShown by mutableStateOf(false)
    private var askedForFiles = false

    override fun onResume() {
        super.onResume()
        updatesAllowed = packageManager.canRequestPackageInstalls()
        if (askedForFiles && Environment.isExternalStorageManager()) Face.showPicture(this, true)
        askedForFiles = false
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
                    copies = { CopiesOnTheirOwn() },
                )
            }
        }
    }

    private fun allowUpdates() {
        val request = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
        runCatching { startActivity(request) }
    }

    private fun showWallpaper(show: Boolean) {
        if (show && !Environment.isExternalStorageManager()) {
            askedForFiles = true
            val request = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            runCatching { startActivity(request) }
            return
        }
        Face.showPicture(this, show)
        wallpaperShown = show
    }

    private fun checkUpdates() {
        val app = applicationContext
        ThreadHelper.runOnNewThread { AppUpdates.check(app) }
    }

    private fun unpair(laptop: Laptop) {
        val app = applicationContext
        Laptops.forget(app, laptop.key)
        val device = KdeConnect.getInstance().getDevice(laptop.key)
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
    copies: @Composable () -> Unit = {},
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
                copies()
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
                Footnote(stringResource(R.string.link_version, BuildConfig.VERSION_NAME), Modifier.padding(vertical = 12.dp))
                Spacer(Modifier.height(8.dp))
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
