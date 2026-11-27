package com.example.core.security

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/**
 * Pemutar nada peringatan singkat ketika terjadi pelanggaran fokus/keluar Lock Task.
 */
object ToneAlertPlayer {
    fun playViolationAlert() {
        runCatching {
            val toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 90)
            toneGen.startTone(ToneGenerator.TONE_SUP_ERROR, 420)
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { toneGen.release() }
            }, 550L)
        }
    }
}
