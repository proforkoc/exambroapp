package com.example.core.config

import android.content.Context
import android.content.SharedPreferences
import com.example.BuildConfig
import com.example.core.security.KeyStoreCrypto

/**
 * Penyimpanan sesi & keamanan lokal ExambroPro yang terenkripsi oleh AndroidKeyStore.
 * KEAMANAN SERVER: URL server ditanamkan permanen (SERVER_BASE_URL) tanpa opsi ubah
 * di SharedPreferences maupun UI sisi siswa.
 */
class AppConfigStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getClientKey(): String = BuildConfig.DEFAULT_CLIENT_KEY.trim()

    fun getSupervisorPin(): String {
        val encrypted = prefs.getString(KEY_SUPERVISOR_PIN_ENC, null)
        val decrypted = if (!encrypted.isNullOrBlank()) KeyStoreCrypto.decrypt(encrypted) else ""
        return decrypted.ifBlank { DEFAULT_SUPERVISOR_PIN }
    }

    fun saveSessionToken(token: String) {
        if (token.isBlank()) return
        prefs.edit().putString(KEY_SESSION_TOKEN_ENC, KeyStoreCrypto.encrypt(token.trim())).apply()
    }

    fun getSessionToken(): String {
        val encrypted = prefs.getString(KEY_SESSION_TOKEN_ENC, null) ?: return ""
        return KeyStoreCrypto.decrypt(encrypted)
    }

    fun clearSessionToken() {
        prefs.edit()
            .remove(KEY_SESSION_TOKEN_ENC)
            .remove(KEY_ACTIVE_EXAM_URL)
            .remove(KEY_ACTIVE_PACKAGE_NAME)
            .remove(KEY_ACTIVE_STUDENT_INFO)
            .remove(KEY_ACTIVE_EXAM_TOKEN)
            .remove(KEY_ACTIVE_STUDENT_NIS)
            .apply()
    }

    fun saveActiveExamMeta(
        examUrl: String,
        packageName: String,
        studentInfo: String,
        examToken: String = "",
        studentNis: String = ""
    ) {
        prefs.edit()
            .putString(KEY_ACTIVE_EXAM_URL, examUrl)
            .putString(KEY_ACTIVE_PACKAGE_NAME, packageName)
            .putString(KEY_ACTIVE_STUDENT_INFO, studentInfo)
            .putString(KEY_ACTIVE_EXAM_TOKEN, examToken)
            .putString(KEY_ACTIVE_STUDENT_NIS, studentNis)
            .apply()
    }

    fun getActiveExamUrl(): String =
        prefs.getString(KEY_ACTIVE_EXAM_URL, SERVER_BASE_URL).orEmpty().ifBlank { SERVER_BASE_URL }

    fun getActiveExamToken(): String =
        prefs.getString(KEY_ACTIVE_EXAM_TOKEN, "").orEmpty()

    fun getActiveStudentNis(): String =
        prefs.getString(KEY_ACTIVE_STUDENT_NIS, "").orEmpty()

    fun getViolationQueueJson(): String {
        val encrypted = prefs.getString(KEY_VIOLATION_QUEUE_ENC, null) ?: return "[]"
        return KeyStoreCrypto.decrypt(encrypted).ifBlank { "[]" }
    }

    fun saveViolationQueueJson(json: String) {
        prefs.edit().putString(KEY_VIOLATION_QUEUE_ENC, KeyStoreCrypto.encrypt(json)).apply()
    }

    companion object {
        const val SERVER_BASE_URL = BuildConfig.SERVER_BASE_URL
        const val DEFAULT_SUPERVISOR_PIN = "998877"

        private const val PREFS_NAME = "exambro_pro_secure_prefs"
        private const val KEY_SUPERVISOR_PIN_ENC = "supervisor_pin_enc"
        private const val KEY_SESSION_TOKEN_ENC = "session_token_enc"
        private const val KEY_ACTIVE_EXAM_URL = "active_exam_url"
        private const val KEY_ACTIVE_PACKAGE_NAME = "active_package_name"
        private const val KEY_ACTIVE_STUDENT_INFO = "active_student_info"
        private const val KEY_ACTIVE_EXAM_TOKEN = "active_exam_token"
        private const val KEY_ACTIVE_STUDENT_NIS = "active_student_nis"
        private const val KEY_VIOLATION_QUEUE_ENC = "violation_queue_enc"
    }
}
