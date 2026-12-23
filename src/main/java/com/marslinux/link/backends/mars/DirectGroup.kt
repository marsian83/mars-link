package com.marslinux.link.backends.mars

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.marslinux.link.helpers.ThreadHelper
import kotlin.time.Duration

object DirectGroup {
    private const val CHECK_AGAIN_MS = 5_000L

    private lateinit var appContext: Context
    private var p2p: WifiP2pManager? = null
    private val current = MutableStateFlow("")
    private val main = Handler(Looper.getMainLooper())
    private val rejoin = Rejoin()
    private val joinBackoff = JoinBackoff()
    private val tick = Runnable { ThreadHelper.runOnNewThread(::evaluate) }
    private var target: Laptop? = null
    private var told: Map<String, String?> = emptyMap()

    @Volatile
    private var channel: WifiP2pManager.Channel? = null

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val group = IntentCompat.getParcelableExtra(intent, WifiP2pManager.EXTRA_WIFI_P2P_GROUP, WifiP2pGroup::class.java)
            val info = IntentCompat.getParcelableExtra(intent, WifiP2pManager.EXTRA_WIFI_P2P_INFO, WifiP2pInfo::class.java)
            val formed = info?.groupFormed ?: (group != null)
            changed(if (formed) group?.networkName.orEmpty() else "", "broadcast")
            ThreadHelper.runOnNewThread { Core.networksChanged() }
        }
    }

    private val lost = WifiP2pManager.ChannelListener {
        LinkLog.add("p2p", "the Wi-Fi Direct channel was lost; opening it again")
        changed("", "channel lost")
        open()
    }

    fun start(context: Context) {
        appContext = context
        Hotspot.start(context)
        p2p = context.getSystemService<WifiP2pManager>()
        open()
        ContextCompat.registerReceiver(
            context,
            changes,
            IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun open() {
        channel = runCatching { p2p?.initialize(appContext, Looper.getMainLooper(), lost) }.getOrNull()
    }

    fun reachable(): Boolean =
        !Hotspot.on && appContext.getSystemService<WifiManager>()?.isWifiEnabled == true

    fun wifiChanged() = joinBackoff.reset()

    fun mayJoin(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun join(group: Group) {
        val manager = p2p ?: return
        val channel = channel ?: return
        if (!mayJoin() || joinBackoff.waits(group.name, SystemClock.elapsedRealtime())) return
        val asked = runCatching {
            manager.requestGroupInfo(channel) { info ->
                val name = info?.networkName.orEmpty()
                if (name != current.value) changed(name, "group info")
                if (name != group.name) connect(group, "marker")
            }
        }
        if (asked.isFailure && current.value != group.name) connect(group, "marker")
    }

    fun follow(laptops: List<Laptop>) {
        synchronized(this) {
            val now = laptops.associate { it.key to it.via }
            laptops.filter { told[it.key] != it.via || it.key !in told }.forEach { laptop ->
                LinkLog.add("link", if (laptop.linked) "linked by ${laptop.via}" else "unlinked")
            }
            told = now
            target = laptops.firstOrNull { it.group != null }
        }
        ThreadHelper.runOnNewThread(::evaluate)
    }

    fun lookNow(laptop: Laptop) {
        val group = laptop.group ?: return
        if (laptop.linked || Hotspot.on) return
        synchronized(this) { rejoin.reset() }
        joinBackoff.reset()
        LinkLog.add("p2p", "looking again: joining ${group.name}")
        leaveAndJoin(group)
    }

    @Synchronized
    private fun evaluate() {
        val laptop = target ?: return
        val group = laptop.group ?: return
        main.removeCallbacks(tick)
        if (Hotspot.on) return
        when (val verdict = rejoin.check(SystemClock.elapsedRealtime(), laptop.linked && !laptop.onBluetooth, current.value == group.name)) {
            Rejoin.Verdict.Idle -> Unit
            is Rejoin.Verdict.Wait -> main.postDelayed(tick, verdict.ms)
            Rejoin.Verdict.Now -> {
                LinkLog.add("p2p", "no link through the group; rejoining (try ${rejoin.attempts})")
                leaveAndJoin(group)
                main.postDelayed(tick, CHECK_AGAIN_MS)
            }
        }
    }

    private fun leaveAndJoin(group: Group) {
        val manager = p2p ?: return
        val channel = channel ?: return
        if (!mayJoin()) return
        if (current.value != group.name) {
            connect(group, "rejoin")
            return
        }
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                LinkLog.add("p2p", "left the group")
                connect(group, "rejoin")
            }

            override fun onFailure(reason: Int) {
                LinkLog.add("p2p", "leaving the group failed: ${reason(reason)}")
                connect(group, "rejoin")
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun connect(group: Group, why: String) {
        val manager = p2p ?: return
        val channel = channel ?: return
        if (!mayJoin()) return
        val config = WifiP2pConfig.Builder()
            .setNetworkName(group.name)
            .setPassphrase(group.passphrase)
            .enablePersistentMode(false)
            .build()
        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                LinkLog.add("p2p", "joining ${group.name} ($why)")
            }

            override fun onFailure(reason: Int) {
                LinkLog.add("p2p", "joining ${group.name} failed ($why): ${reason(reason)}")
                joinBackoff.failed(group.name, SystemClock.elapsedRealtime())
            }
        })
    }

    private fun changed(name: String, why: String) {
        val before = current.value
        current.value = name
        if (name.isNotEmpty()) joinBackoff.reset()
        if (before == name) return
        val known = synchronized(this) { target?.group?.name }
        val shown = when {
            name.isEmpty() -> "none"
            name == known -> name
            else -> "another group"
        }
        LinkLog.add("p2p", "group: $shown ($why)")
        ThreadHelper.runOnNewThread(::evaluate)
    }

    private fun reason(code: Int) = when (code) {
        WifiP2pManager.ERROR -> "error"
        WifiP2pManager.P2P_UNSUPPORTED -> "unsupported"
        WifiP2pManager.BUSY -> "busy"
        WifiP2pManager.NO_SERVICE_REQUESTS -> "no service requests"
        else -> "code $code"
    }

    suspend fun joinAndWait(group: Group, longest: Duration): Boolean {
        join(group)
        return withTimeoutOrNull(longest) { current.first { it == group.name } } != null
    }
}
