package com.marslinux.link.helpers

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.content.SharedPreferences
import androidx.core.content.edit

object TrustedDevices {

    fun addTrustedDevice(context: Context, deviceId: String) {
        val preferences = context.getSharedPreferences("trusted_devices", MODE_PRIVATE)
        preferences.edit { putBoolean(deviceId, true) }
    }

    fun removeTrustedDevice(context: Context, deviceId: String) {
        val preferences = context.getSharedPreferences("trusted_devices", MODE_PRIVATE)
        preferences.edit { remove(deviceId) }
        val deviceSettings = context.getSharedPreferences(deviceId, MODE_PRIVATE)
        deviceSettings.edit { clear() }
    }

    fun getAllTrustedDevices(context: Context): List<String> {
        val preferences = context.getSharedPreferences("trusted_devices", MODE_PRIVATE)
        return preferences.all.keys.filter { preferences.getBoolean(it, false) }
    }

    fun getDeviceSettings(context: Context, deviceId: String): SharedPreferences {
        return context.getSharedPreferences(deviceId, MODE_PRIVATE)
    }
}
