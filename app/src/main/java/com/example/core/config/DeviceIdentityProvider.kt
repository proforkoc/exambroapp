package com.example.core.config

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.security.MessageDigest
import java.util.UUID

/**
 * Menghasilkan device_id yang konsisten untuk mengikat sesi ujian ke satu perangkat fisik.
 * Menggunakan SHA-256(ANDROID_ID + packageName) dengan fallback UUID terpersisten jika ANDROID_ID kosong.
 */
object DeviceIdentityProvider {
    private const val PREFS_ID = "exambro_device_identity"
    private const val KEY_FALLBACK_ID = "fallback_device_uuid"

    @SuppressLint("HardwareIds")
    fun getDeviceId(context: Context): String {
        val appContext = context.applicationContext
        val androidId = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ANDROID_ID
        )
        val rawSeed = if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            "$androidId:${appContext.packageName}"
        } else {
            val prefs = appContext.getSharedPreferences(PREFS_ID, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_FALLBACK_ID, null)
            if (!existing.isNullOrBlank()) {
                existing
            } else {
                val created = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_FALLBACK_ID, created).apply()
                created
            }
        }
        return sha256Short(rawSeed)
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
