package org.kde.kdeconnect.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.getSystemService
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.ui.link.FailedScreen
import org.kde.kdeconnect.ui.link.HomeActivity
import org.kde.kdeconnect.ui.link.LaptopPairing
import org.kde.kdeconnect.ui.link.LaptopPairing.Step
import org.kde.kdeconnect.ui.link.Laptops
import org.kde.kdeconnect.ui.link.LinkedScreen
import org.kde.kdeconnect.ui.link.LinkTheme
import org.kde.kdeconnect.ui.link.ScanScreen
import org.kde.kdeconnect.ui.link.WaitingScreen

class PairWithLaptopActivity : ComponentActivity() {
    private val pairing: LaptopPairing by viewModels()
    private var cameraAllowed by mutableStateOf(false)

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { cameraAllowed = it }
    private val askNearby = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { pairing.pair(pairing.pending) }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askMicrophone() }
    private val askMicrophoneUse = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askBackground() }
    private val askBackgroundUse = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { askInstalls() }
    private val askInstallsUse = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { done() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        BackgroundService.Start(this)
        cameraAllowed = allowed(Manifest.permission.CAMERA)
        if (!cameraAllowed && savedInstanceState == null) askCamera.launch(Manifest.permission.CAMERA)
        offerLink(intent)
        setContent {
            LinkTheme {
                when (pairing.step) {
                    Step.Scan -> ScanScreen(
                        camera = cameraAllowed,
                        locked = pairing.pending.isNotEmpty(),
                        linkOffered = pairing.linkCode != null,
                        onBack = ::finish,
                        onScanned = ::scanned,
                        onPairLink = { pairing.linkCode?.let(::start) },
                        onAllowCamera = ::allowCamera,
                    )
                    Step.Waiting -> {
                        BackHandler(onBack = pairing::backToScan)
                        WaitingScreen(Laptops.thisDevice(this), pairing.reaching, pairing::backToScan)
                    }
                    Step.Linked -> {
                        BackHandler(onBack = ::askNotifications)
                        LinkedScreen(pairing.laptopName, ::askNotifications)
                    }
                    Step.Failed -> {
                        BackHandler(onBack = pairing::backToScan)
                        FailedScreen(pairing.failure, pairing::backToScan)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        cameraAllowed = allowed(Manifest.permission.CAMERA)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (pairing.step == Step.Scan && pairing.pending.isEmpty()) offerLink(intent)
    }

    private fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun offerLink(intent: Intent) = pairing.offerLink(intent.dataString?.trim().orEmpty())

    private fun scanned(text: String) {
        if (pairing.step != Step.Scan || pairing.pending.isNotEmpty() || !text.startsWith(CODE_PREFIX)) return
        start(text.trim())
    }

    private fun start(code: String) {
        pairing.hold(code)
        val missing = LaptopPairing.NEARBY.filterNot(::allowed)
        if (missing.isEmpty()) pairing.pair(code) else askNearby.launch(missing.toTypedArray())
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !allowed(Manifest.permission.POST_NOTIFICATIONS)) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askMicrophone()
        }
    }

    private fun askMicrophone() {
        if (allowed(Manifest.permission.RECORD_AUDIO)) {
            askBackground()
        } else {
            askMicrophoneUse.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun askBackground() {
        val power = getSystemService<PowerManager>()
        if (power == null || power.isIgnoringBatteryOptimizations(packageName)) {
            askInstalls()
            return
        }
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        runCatching { askBackgroundUse.launch(request) }.onFailure { askInstalls() }
    }

    private fun askInstalls() {
        if (packageManager.canRequestPackageInstalls()) {
            done()
            return
        }
        val request = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
        runCatching { askInstallsUse.launch(request) }.onFailure { done() }
    }

    private fun done() {
        if (isTaskRoot) startActivity(Intent(this, HomeActivity::class.java))
        finish()
    }

    private fun allowCamera() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            askCamera.launch(Manifest.permission.CAMERA)
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    companion object {
        private const val CODE_PREFIX = "mars-link:"
    }
}
