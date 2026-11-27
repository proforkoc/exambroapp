package com.example.core.security

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

data class IntegrityCheckItem(
    val id: String,
    val title: String,
    val passed: Boolean,
    val detail: String
)

data class DeviceIntegrityReport(
    val isDeviceSecure: Boolean,
    val isRooted: Boolean,
    val isEmulator: Boolean,
    val isMultiWindow: Boolean,
    val checks: List<IntegrityCheckItem>,
    val blockingReasons: List<String>
)

/**
 * PEMERIKSAAN INTEGRITAS PERANGKAT (Android 10+):
 * 1. Deteksi Root: Memeriksa binary `su`, jejak Magisk, paket superuser, dan Build.TAGS "test-keys".
 * 2. Deteksi Emulator: Memeriksa Build.FINGERPRINT, MODEL, MANUFACTURER, HARDWARE, PRODUCT, BRAND.
 * 3. Deteksi Multi-Window / Split-Screen: Memeriksa activity.isInMultiWindowMode & Picture-in-Picture.
 * Jika salah satu indikasi kecurangan terdeteksi, akses masuk ke QR Scanner & Ruang Ujian diblokir.
 */
object DeviceIntegrityChecker {

    private val suBinaryPaths = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/system/sd/xbin/su",
        "/system/bin/failsafe/su",
        "/data/local/xbin/su",
        "/data/local/bin/su",
        "/data/local/su",
        "/su/bin/su",
        "/system/app/Superuser.apk",
        "/sbin/.magisk",
        "/data/adb/magisk",
        "/data/adb/ksu"
    )

    private val rootManagementPackages = listOf(
        "com.topjohnwu.magisk",
        "io.github.vvb2060.magisk",
        "eu.chainfire.supersu",
        "com.koushikdutta.superuser",
        "com.noshufou.android.su",
        "com.thirdparty.superuser",
        "me.weishu.kernelsu"
    )

    fun evaluate(activity: Activity): DeviceIntegrityReport {
        val rootFindings = detectRootIndicators(activity)
        val emulatorFindings = detectEmulatorIndicators()
        val isMultiWindow = activity.isInMultiWindowMode || activity.isInPictureInPictureMode

        val isRooted = rootFindings.isNotEmpty()
        val isEmulator = emulatorFindings.isNotEmpty()

        val checks = listOf(
            IntegrityCheckItem(
                id = "root",
                title = "Integritas Sistem (Anti-Root & Magisk)",
                passed = !isRooted,
                detail = if (!isRooted) {
                    "Tidak ditemukan binary su, Magisk, atau build test-keys."
                } else {
                    "Terdeteksi: ${rootFindings.joinToString(", ")}"
                }
            ),
            IntegrityCheckItem(
                id = "emulator",
                title = "Perangkat Fisik Asli (Anti-Emulator)",
                passed = !isEmulator,
                detail = if (!isEmulator) {
                    "Hardware terverifikasi (${Build.MANUFACTURER} ${Build.MODEL})."
                } else {
                    "Indikasi emulator: ${emulatorFindings.joinToString(", ")}"
                }
            ),
            IntegrityCheckItem(
                id = "multiwindow",
                title = "Mode Layar Penuh (Anti Split-Screen)",
                passed = !isMultiWindow,
                detail = if (!isMultiWindow) {
                    "Aplikasi berjalan di mode layar penuh tunggal."
                } else {
                    "Terdeteksi mode Multi-Window / Split-Screen aktif."
                }
            )
        )

        val blockingReasons = buildList {
            if (isRooted) add("Perangkat terindikasi Root/Magisk (${rootFindings.first()})")
            if (isEmulator) add("Perangkat berjalan di Emulator (${emulatorFindings.first()})")
            if (isMultiWindow) add("Aplikasi tidak diizinkan dalam mode Split-Screen / Multi-Window")
        }

        return DeviceIntegrityReport(
            isDeviceSecure = !isRooted && !isEmulator && !isMultiWindow,
            isRooted = isRooted,
            isEmulator = isEmulator,
            isMultiWindow = isMultiWindow,
            checks = checks,
            blockingReasons = blockingReasons
        )
    }

    internal fun detectRootIndicators(context: Context): List<String> {
        val findings = mutableListOf<String>()

        val tags = Build.TAGS
        if (!tags.isNullOrBlank() && tags.contains("test-keys", ignoreCase = true)) {
            findings.add("Build.TAGS=test-keys")
        }

        for (path in suBinaryPaths) {
            if (runCatching { File(path).exists() }.getOrDefault(false)) {
                findings.add("Binary/Path: $path")
                break
            }
        }

        val pathEnv = System.getenv("PATH") ?: ""
        for (dir in pathEnv.split(":")) {
            if (dir.isNotBlank() && runCatching { File(dir, "su").exists() }.getOrDefault(false)) {
                findings.add("PATH su: $dir/su")
                break
            }
        }

        val pm = context.packageManager
        for (pkg in rootManagementPackages) {
            val installed = runCatching {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0)
                true
            }.getOrDefault(false)
            if (installed) {
                findings.add("Paket Root: $pkg")
                break
            }
        }

        if (isSuExecutableInPath()) {
            findings.add("which su positif")
        }

        return findings
    }

    private fun isSuExecutableInPath(): Boolean {
        return runCatching {
            val process = Runtime.getRuntime().exec(arrayOf("/system/xbin/which", "su"))
            val result = process.inputStream.bufferedReader().readLine()
            process.destroy()
            !result.isNullOrBlank()
        }.getOrDefault(false)
    }

    internal fun detectEmulatorIndicators(): List<String> {
        val findings = mutableListOf<String>()
        val fingerprint = Build.FINGERPRINT.lowercase()
        val model = Build.MODEL.lowercase()
        val manufacturer = Build.MANUFACTURER.lowercase()
        val hardware = Build.HARDWARE.lowercase()
        val product = Build.PRODUCT.lowercase()
        val brand = Build.BRAND.lowercase()
        val device = Build.DEVICE.lowercase()

        if (fingerprint.startsWith("generic") ||
            fingerprint.startsWith("unknown") ||
            fingerprint.contains("sdk_gphone") ||
            fingerprint.contains("emulator") ||
            fingerprint.contains("vbox") ||
            fingerprint.contains("test-keys")
        ) {
            findings.add("FINGERPRINT (${Build.FINGERPRINT})")
        }

        if (model.contains("google_sdk") ||
            model.contains("emulator") ||
            model.contains("android sdk built for x86") ||
            model.contains("sdk_gphone") ||
            model.contains("droid4x") ||
            model.contains("bluestacks")
        ) {
            findings.add("MODEL (${Build.MODEL})")
        }

        if (manufacturer.contains("genymotion") ||
            manufacturer == "unknown" ||
            manufacturer.contains("nox") ||
            (manufacturer == "google" && (hardware.contains("ranchu") || hardware.contains("goldfish")))
        ) {
            findings.add("MANUFACTURER (${Build.MANUFACTURER})")
        }

        if (hardware.contains("goldfish") ||
            hardware.contains("ranchu") ||
            hardware.contains("vbox86") ||
            hardware.contains("nox")
        ) {
            findings.add("HARDWARE (${Build.HARDWARE})")
        }

        if (product.contains("sdk") ||
            product.contains("emulator") ||
            product.contains("simulator") ||
            product.contains("vbox86p") ||
            (brand.startsWith("generic") && device.startsWith("generic"))
        ) {
            findings.add("PRODUCT/BRAND (${Build.PRODUCT})")
        }

        return findings
    }
}
