package org.kde.kdeconnect.ui.link

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.kde.kdeconnect.backends.mars.BluetoothChannel
import org.kde.kdeconnect.backends.mars.Core
import org.kde.kdeconnect.backends.mars.DirectGroup
import org.kde.kdeconnect.backends.mars.Group
import org.kde.kdeconnect.backends.mars.Reach
import org.kde.kdeconnect.backends.mars.Screen
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds

class LaptopPairing(application: Application) : AndroidViewModel(application) {
    enum class Step { Scan, Waiting, Linked, Failed }

    var step by mutableStateOf(Step.Scan)
        private set
    var linkCode by mutableStateOf<String?>(null)
        private set
    var reaching by mutableStateOf(false)
        private set
    var laptopName by mutableStateOf("")
        private set
    var failure by mutableStateOf("")
        private set
    var pending by mutableStateOf("")
        private set

    private var attempt = 0
    private var offered: String? = null

    fun offerLink(code: String) {
        if (code.isEmpty() || code == offered) return
        offered = code
        val app = getApplication<Application>()
        viewModelScope.launch {
            val valid = withContext(Dispatchers.IO) {
                try {
                    Reach.start(app)
                    Core.ask("readCode", "code" to code)
                    true
                } catch (failed: Exception) {
                    false
                }
            }
            linkCode = code.takeIf { valid }
        }
    }

    private var pairing: Job? = null

    fun hold(code: String) {
        pending = code
    }

    fun pair(code: String) {
        if (code.isEmpty()) return
        val mine = ++attempt
        step = Step.Waiting
        val app = getApplication<Application>()
        pairing?.cancel()
        pairing = viewModelScope.launch {
            val result = try {
                Result.success(withContext(Dispatchers.IO) { pairWith(app, code) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Result.failure(failed)
            }
            if (mine != attempt) return@launch
            pending = ""
            reaching = false
            result.fold(
                onSuccess = { (key, name) ->
                    Laptops.rememberPaired(app, key)
                    laptopName = name
                    step = Step.Linked
                },
                onFailure = {
                    failure = it.message.orEmpty()
                    step = Step.Failed
                },
            )
        }
    }

    fun backToScan() {
        attempt++
        pairing?.cancel()
        pairing = null
        pending = ""
        reaching = false
        step = Step.Scan
    }

    private suspend fun pairWith(app: Application, code: String): Pair<String, String> {
        Reach.start(app)
        val read = Core.ask("readCode", "code" to code) as JSONObject
        read.optJSONObject("directGroup")?.let { group ->
            withContext(Dispatchers.Main) { reaching = true }
            if (DirectGroup.joinAndWait(Group.from(group), GROUP_WAIT)) Core.networksChanged()
            withContext(Dispatchers.Main) { reaching = false }
        }
        val description = JSONObject(Screen.description(app).toString())
        val presence = read.optString("presence")
        val nearby = presence.isNotEmpty()
        val device = AtomicReference<BluetoothDevice?>()
        val laptop = coroutineScope {
            val bluetooth = if (nearby) launch { BluetoothChannel.carryJoin(app, presence, device::set) } else null
            try {
                Core.ask("join", "code" to code, "description" to description) as JSONObject
            } finally {
                bluetooth?.cancel()
            }
        }
        val key = laptop.optString("key", read.getString("laptop"))
        if (nearby && laptop.has("address") && laptop.optString("address").isEmpty()) {
            BluetoothChannel.link(app, key, presence, device.get())
        }
        return key to laptop.getString("name")
    }

    companion object {
        private val GROUP_WAIT = 15.seconds

        val NEARBY = buildList {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }
}
