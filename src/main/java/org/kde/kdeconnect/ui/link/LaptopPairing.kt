package org.kde.kdeconnect.ui.link

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.kde.kdeconnect.backends.mars.Core
import org.kde.kdeconnect.backends.mars.DirectGroup
import org.kde.kdeconnect.backends.mars.Group
import org.kde.kdeconnect.backends.mars.Reach
import org.kde.kdeconnect.backends.mars.Screen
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

    fun hold(code: String) {
        pending = code
    }

    fun pair(code: String) {
        if (code.isEmpty()) return
        val mine = ++attempt
        step = Step.Waiting
        val app = getApplication<Application>()
        viewModelScope.launch {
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
        pending = ""
        reaching = false
        step = Step.Scan
    }

    private suspend fun pairWith(app: Application, code: String): Pair<String, String> {
        Reach.start(app)
        val read = Core.ask("readCode", "code" to code) as JSONObject
        read.optJSONObject("directGroup")?.let { group ->
            withContext(Dispatchers.Main) { reaching = true }
            if (DirectGroup.joinAndWait(Group.from(group), GROUP_WAIT)) Core.ask("networksChanged")
            withContext(Dispatchers.Main) { reaching = false }
        }
        val description = JSONObject(Screen.description(app).toString())
        val laptop = Core.ask("join", "code" to code, "description" to description) as JSONObject
        return laptop.optString("key", read.getString("laptop")) to laptop.getString("name")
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
