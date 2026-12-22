package com.marslinux.link.backends.mars.call

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import com.marslinux.link.R
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.backends.mars.contacts.LaptopContacts
import com.marslinux.link.helpers.NotificationHelper
import java.util.concurrent.Executor

object CallAccess {
    private const val TAG = "MarsLink/Calls"
    private const val NOTIFICATION_TAG = "mars-link calls"
    private const val ASK_TIMEOUT_MS = 120_000L
    private const val PREFERENCES = "mars_calls"
    private const val ASKED_PREFIX = "asked:"
    private const val THE_LAPTOP = "the laptop"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    const val EXTRA_ASK = "com.marslinux.link.calls.ASK"
    private var lastAllowed = emptySet<String>()

    fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun allowed(context: Context, ask: CallAsk): Boolean = ask.permissions.all { granted(context, it) }

    @MainThread
    fun start(context: Context) {
        lastAllowed = allowedNow(context)
    }

    private fun allowedNow(context: Context): Set<String> =
        CallAsk.entries.flatMap { it.permissions.asList() }.filter { granted(context, it) }.toSet()

    @MainThread
    fun recheck(context: Context) {
        val allowed = allowedNow(context)
        if (allowed == lastAllowed) return
        lastAllowed = allowed
        LaptopCalls.allowedChanged()
        LaptopContacts.allowedChanged()
    }

    fun mayPress(context: Context): Boolean = granted(context, Manifest.permission.ANSWER_PHONE_CALLS)

    fun mayPlace(context: Context): Boolean =
        granted(context, Manifest.permission.CALL_PHONE) && granted(context, Manifest.permission.READ_PHONE_STATE)

    fun accounts(context: Context): List<PhoneAccountHandle> {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val telecom = context.getSystemService<TelecomManager>() ?: return emptyList()
        return runCatching { telecom.callCapablePhoneAccounts.orEmpty() }
            .onFailure { Log.w(TAG, "couldn't list the phone's SIMs", it) }
            .getOrDefault(emptyList())
    }

    fun sims(context: Context, accounts: List<PhoneAccountHandle>): SimList {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return CallSims.NONE
        val telecom = context.getSystemService<TelecomManager>() ?: return CallSims.NONE
        val sims = accounts.mapIndexed { index, account ->
            val label = runCatching { telecom.getPhoneAccount(account)?.label }.getOrNull()?.toString()?.trim()
            Sim(account.id, label?.takeIf { it.isNotEmpty() } ?: context.getString(R.string.mars_calls_sim, index + 1))
        }
        val default = runCatching { telecom.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL) }
            .onFailure { Log.w(TAG, "couldn't read the phone's SIM for calls", it) }
            .getOrNull()?.id
        return SimList(sims, default)
    }

    fun place(context: Context, number: String, account: PhoneAccountHandle): Boolean {
        if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return false
        val telecom = context.getSystemService<TelecomManager>() ?: return false
        val extras = Bundle().apply { putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account) }
        return runCatching { telecom.placeCall(Uri.fromParts(PhoneAccount.SCHEME_TEL, number, null), extras) }
            .onFailure { Log.w(TAG, "the phone call could not be placed", it) }
            .isSuccess
    }

    fun answer(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false
        val telecom = context.getSystemService<TelecomManager>() ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            telecom.acceptRingingCall()
        }.onFailure { Log.w(TAG, "the phone call could not be answered", it) }.isSuccess
    }

    fun endCall(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false
        val telecom = context.getSystemService<TelecomManager>() ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            telecom.endCall()
        }.onFailure { Log.w(TAG, "the phone call could not be ended", it) }.getOrDefault(false)
    }

    fun askOnce(context: Context, laptop: String, ask: CallAsk) {
        if (allowed(context, ask)) return
        val asked = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (asked.getBoolean(ASKED_PREFIX + ask.name, false)) return
        if (post(context, laptop, ask, null)) asked.edit { putBoolean(ASKED_PREFIX + ask.name, true) }
    }

    fun ask(context: Context, laptop: String, ask: CallAsk) {
        if (allowed(context, ask)) return
        post(context, laptop, ask, ASK_TIMEOUT_MS)
    }

    private fun post(context: Context, laptop: String, ask: CallAsk, timeoutMs: Long?): Boolean {
        val notifications = context.getSystemService<NotificationManager>()?.takeIf { it.areNotificationsEnabled() } ?: return false
        val name = runCatching { Core.laptops().firstOrNull { it.key == laptop }?.name }.getOrNull() ?: THE_LAPTOP
        val open = Intent(context, AllowCallsActivity::class.java)
            .putExtra(EXTRA_ASK, ask.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val allow = PendingIntent.getActivity(context, ask.notification, open, FLAGS)
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.SOUND)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(ask.title, name))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(allow)
            .setAutoCancel(true)
            .apply { timeoutMs?.let { setTimeoutAfter(it) } }
            .addAction(0, context.getString(R.string.mars_sound_allow), allow)
            .build()
        return runCatching { notifications.notify(NOTIFICATION_TAG, ask.notification, notification) }
            .onFailure { Log.w(TAG, "couldn't post the request for ${ask.name}", it) }
            .isSuccess
    }

    fun cancel(context: Context, ask: CallAsk) {
        context.getSystemService<NotificationManager>()?.cancel(NOTIFICATION_TAG, ask.notification)
    }
}

enum class CallAsk(val permissions: Array<String>, @StringRes val title: Int, val notification: Int) {
    PHONE_CALLS(
        arrayOf(Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE),
        R.string.mars_calls_ask,
        1,
    ),
    CONTACTS(arrayOf(Manifest.permission.READ_CONTACTS), R.string.mars_contacts_ask, 2),
    CALL_LOG(arrayOf(Manifest.permission.READ_CALL_LOG), R.string.mars_call_log_ask, 3),
}

class SimWatch(private val context: Context, private val worker: Executor, private val changed: () -> Unit) {
    private var listener: SubscriptionManager.OnSubscriptionsChangedListener? = null

    fun start() = context.mainExecutor.execute {
        if (listener != null) return@execute
        val subscriptions = context.getSystemService<SubscriptionManager>() ?: return@execute
        val watch = object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() = changed()
        }
        runCatching { subscriptions.addOnSubscriptionsChangedListener(worker, watch) }
            .onSuccess { listener = watch }
            .onFailure { Log.w(TAG, "couldn't watch the phone's SIMs", it) }
    }

    fun stop() = context.mainExecutor.execute {
        val watch = listener ?: return@execute
        listener = null
        context.getSystemService<SubscriptionManager>()?.removeOnSubscriptionsChangedListener(watch)
    }

    private companion object {
        const val TAG = "MarsLink/Calls"
    }
}

class AllowCallsActivity : ComponentActivity() {
    private val request = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        CallAccess.recheck(this)
        val refused = answers.filterValues { !it }.keys
        if (refused.isNotEmpty() && refused.none { shouldShowRequestPermissionRationale(it) }) openAppSettings() else finish()
    }
    private val settings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        CallAccess.recheck(this)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ask = CallAsk.entries.firstOrNull { it.name == intent.getStringExtra(CallAccess.EXTRA_ASK) }
        if (ask != null) CallAccess.cancel(this, ask)
        if (ask == null || CallAccess.allowed(this, ask)) {
            finish()
        } else if (savedInstanceState == null) {
            request.launch(ask.permissions)
        }
    }

    private fun openAppSettings() {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        runCatching { settings.launch(details) }.onFailure { finish() }
    }
}
