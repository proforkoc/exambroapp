package com.example.data.network

import android.net.Uri
import com.example.BuildConfig
import com.example.core.config.AppConfigStore
import com.example.data.model.ApiResult
import com.example.data.model.DecodedExamPackage
import com.example.data.model.SessionStatusResponse
import com.example.data.model.VerifiedExamSession
import com.example.data.model.ViolationResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Layanan validasi langsung terhadap database Supabase ExamFlow Pro.
 * Memverifikasi paket ujian (Token Ujian & status aktif), kredensial peserta (NIS & PIN Semester),
 * serta status penguncian pelanggaran (LOCKED_VIOLATION) sebelum membuka WebView siswa.
 */
class SupabaseExamService {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun lookupPackageByToken(token: String): DecodedExamPackage? =
        withContext(Dispatchers.IO) {
            val cfg = SupabaseConfigResolver.resolve() ?: return@withContext null
            val cleanToken = token.trim().uppercase()
            if (cleanToken.isEmpty()) return@withContext null

            val packageTables = listOf("exam_packages", "packages", "exams", "ujian")
            val tokenColumns = listOf("token", "exam_token", "access_token", "code")

            for (table in packageTables) {
                for (col in tokenColumns) {
                    val encodedVal = Uri.encode(cleanToken)
                    val url = "${cfg.supabaseUrl}/rest/v1/$table?$col=ilike.$encodedVal&select=*&limit=5"
                    val resp = executeGet(url, cfg) ?: continue
                    if (resp.code in 200..299) {
                        val arr = runCatching { JSONArray(resp.body) }.getOrNull() ?: continue
                        if (arr.length() > 0) {
                            val row = arr.getJSONObject(0)
                            return@withContext mapPackageRow(row, cleanToken, cfg.studentRouteHint)
                        }
                    } else if (resp.code == 400) {
                        // Kolom tidak ada di tabel ini, lanjut coba kolom berikutnya
                        continue
                    } else if (resp.code == 404) {
                        // Tabel tidak ada, lanjut coba tabel berikutnya
                        break
                    }
                }
            }
            null
        }

    suspend fun verifyParticipant(
        examToken: String,
        nis: String,
        semesterPin: String,
        deviceId: String,
        configStore: AppConfigStore
    ): ApiResult<VerifiedExamSession> = withContext(Dispatchers.IO) {
        val cfg = SupabaseConfigResolver.resolve()
            ?: return@withContext ApiResult.Error(
                "Tidak dapat memuat konfigurasi database Supabase dari ${AppConfigStore.SERVER_BASE_URL}. Periksa koneksi internet Anda."
            )

        val cleanToken = examToken.trim().uppercase()
        val cleanNis = nis.trim()
        val cleanPin = semesterPin.trim()

        // 1. Coba RPC terpadu bila tersedia di Supabase
        val rpcResult = tryVerifyViaRpc(cfg, cleanToken, cleanNis, cleanPin, deviceId, configStore)
        if (rpcResult != null) {
            return@withContext rpcResult
        }

        // 2. Validasi langsung tabel paket ujian (Token Ujian & status aktif)
        val pkgLookup = findExamPackageRow(cfg, cleanToken)
        if (pkgLookup is PackageLookupResult.TableAccessError) {
            return@withContext ApiResult.Error(pkgLookup.message)
        }
        val pkgRow = (pkgLookup as? PackageLookupResult.Found)?.row
            ?: return@withContext ApiResult.Error(
                "Token Ujian '$cleanToken' tidak ditemukan. Pastikan QR atau Token Ujian dari guru benar."
            )

        val pkgStatus = pkgRow.optString("status", "").uppercase()
        val hasIsActive = pkgRow.has("is_active")
        val isActiveBool = if (hasIsActive) pkgRow.optBoolean("is_active", true) else true
        val activeFlag = if (pkgRow.has("active")) pkgRow.optBoolean("active", true) else true

        val inactiveStatuses = setOf("CLOSED", "INACTIVE", "DRAFT", "FINISHED", "ENDED", "EXPIRED", "LOCKED")
        if (!isActiveBool || !activeFlag || pkgStatus in inactiveStatuses) {
            return@withContext ApiResult.Error(
                "Paket ujian untuk token '$cleanToken' saat ini tidak aktif (status: ${pkgStatus.ifBlank { "NONAKTIF" }})."
            )
        }

        val packageName = pkgRow.optFirstString("package_name", "title", "name", "judul")
            .ifBlank { "Ujian $cleanToken" }
        val packageClass = pkgRow.optFirstString("class_name", "classroom", "kelas", "target_class")
        val maxViolations = pkgRow.optInt("max_violations", 3).coerceAtLeast(1)
        val supervisorPin = pkgRow.optFirstString("supervisor_pin", "proctor_pin")
            .takeIf { it.isNotBlank() }

        // 3. Validasi NIS & PIN Semester terhadap tabel peserta di Supabase
        val studentLookup = findStudentByNis(cfg, cleanNis)
        if (studentLookup is StudentLookupResult.AccessError) {
            return@withContext ApiResult.Error(studentLookup.message)
        }
        val studentRow = (studentLookup as? StudentLookupResult.Found)?.row
            ?: return@withContext ApiResult.Error(
                "NIS '$cleanNis' tidak terdaftar sebagai peserta ujian."
            )

        val studentStatus = studentRow.optString("status", "").uppercase()
        val studentActive = if (studentRow.has("is_active")) {
            studentRow.optBoolean("is_active", true)
        } else {
            true
        }
        if (!studentActive || studentStatus in setOf("INACTIVE", "BLOCKED", "SUSPENDED")) {
            return@withContext ApiResult.Error(
                "Akun peserta NIS $cleanNis sedang dinonaktifkan (status: ${studentStatus.ifBlank { "NONAKTIF" }})."
            )
        }

        val storedPin = studentRow.optFirstString("semester_pin", "pin_semester", "pin")
        if (storedPin.isNotBlank() && storedPin != cleanPin) {
            return@withContext ApiResult.Error(
                "PIN Semester salah untuk NIS $cleanNis."
            )
        }
        if (storedPin.isBlank()) {
            return@withContext ApiResult.Error(
                "PIN Semester peserta belum valid atau tidak cocok untuk NIS $cleanNis."
            )
        }

        val studentName = studentRow.optFirstString("name", "full_name", "student_name", "nama")
            .ifBlank { "Peserta $cleanNis" }
        val studentClass = studentRow.optFirstString("class_name", "classroom", "kelas")

        // Validasi kesesuaian kelas bila paket ujian khusus kelas tertentu (bukan universal)
        if (packageClass.isNotBlank() &&
            !packageClass.equals("ALL", ignoreCase = true) &&
            !packageClass.equals("SEMUA", ignoreCase = true) &&
            !packageClass.equals("UNIVERSAL", ignoreCase = true) &&
            studentClass.isNotBlank() &&
            !studentClass.equals(packageClass, ignoreCase = true)
        ) {
            return@withContext ApiResult.Error(
                "NIS $cleanNis (kelas $studentClass) tidak sesuai dengan paket kelas $packageClass."
            )
        }

        // 4. Periksa apakah peserta sedang terkunci (LOCKED_VIOLATION) di tabel sesi ujian
        val sessionRow = findExistingExamSession(cfg, cleanNis, cleanToken)
        if (sessionRow != null) {
            val sessionStatus = sessionRow.optString("status", "").uppercase()
            val isLocked = sessionRow.optBoolean("is_locked", false) ||
                sessionRow.optBoolean("locked", false) ||
                sessionStatus == "LOCKED_VIOLATION"
            if (isLocked) {
                return@withContext ApiResult.Error(
                    message = "Sesi peserta $cleanNis berstatus LOCKED_VIOLATION. Hubungi guru pengawas untuk Buka Kunci.",
                    statusCode = "LOCKED_VIOLATION",
                    isLockedViolation = true
                )
            }
        }

        val sessionToken = "SB-${deviceId.take(8)}-${System.currentTimeMillis()}"
        val studentExamUrl = buildStudentExamUrl(
            explicitUrl = pkgRow.optFirstString("exam_url", "url").takeIf { it.isNotBlank() },
            routeHint = cfg.studentRouteHint,
            examToken = cleanToken,
            nis = cleanNis,
            semesterPin = cleanPin,
            sessionToken = sessionToken,
            deviceId = deviceId
        )

        configStore.saveSessionToken(sessionToken)
        configStore.saveActiveExamMeta(
            examUrl = studentExamUrl,
            packageName = packageName,
            studentInfo = "$studentName ($cleanNis)",
            examToken = cleanToken,
            studentNis = cleanNis
        )

        ApiResult.Success(
            VerifiedExamSession(
                sessionToken = sessionToken,
                examUrl = studentExamUrl,
                studentName = studentName,
                nis = cleanNis,
                className = studentClass.ifBlank { packageClass.ifBlank { "-" } },
                packageName = packageName,
                status = "ACTIVE",
                violationCount = sessionRow?.optInt("violation_count", 0) ?: 0,
                maxViolations = maxViolations,
                supervisorPinOverride = supervisorPin
            )
        )
    }

    suspend fun fetchSessionStatus(
        nis: String,
        examToken: String
    ): ApiResult<SessionStatusResponse> = withContext(Dispatchers.IO) {
        val cfg = SupabaseConfigResolver.resolve()
            ?: return@withContext ApiResult.Error("Konfigurasi Supabase tidak tersedia.")
        val row = findExistingExamSession(cfg, nis, examToken)
            ?: return@withContext ApiResult.Error("Data sesi di Supabase belum ditemukan.")
        val status = row.optString("status", "ACTIVE").uppercase()
        val locked = row.optBoolean("is_locked", false) ||
            row.optBoolean("locked", false) ||
            status == "LOCKED_VIOLATION"
        ApiResult.Success(
            SessionStatusResponse(
                status = status,
                locked = locked,
                violationCount = row.optInt("violation_count", 0),
                maxViolations = row.optInt("max_violations", 3),
                message = if (locked) "Masih dikunci oleh pengawas (LOCKED_VIOLATION)." else "Sesi telah dibuka."
            )
        )
    }

    suspend fun reportViolation(
        nis: String,
        examToken: String,
        type: String,
        reason: String,
        violationCount: Int,
        deviceId: String
    ): ViolationResponse? = withContext(Dispatchers.IO) {
        val cfg = SupabaseConfigResolver.resolve() ?: return@withContext null
        val payload = JSONObject().apply {
            put("nis", nis)
            put("exam_token", examToken)
            put("type", type)
            put("reason", reason)
            put("violation_count", violationCount)
            put("device_id", deviceId)
        }
        for (table in listOf("exam_violations", "violations")) {
            val resp = executePost("${cfg.supabaseUrl}/rest/v1/$table", payload.toString(), cfg)
            if (resp != null && resp.code in 200..299) {
                return@withContext ViolationResponse(
                    status = "ACTIVE",
                    locked = false,
                    violationCount = violationCount
                )
            }
        }
        null
    }

    private fun tryVerifyViaRpc(
        cfg: WebSupabaseConfig,
        examToken: String,
        nis: String,
        semesterPin: String,
        deviceId: String,
        configStore: AppConfigStore
    ): ApiResult<VerifiedExamSession>? {
        val body = JSONObject().apply {
            put("p_exam_token", examToken)
            put("p_token", examToken)
            put("p_nis", nis)
            put("p_semester_pin", semesterPin)
            put("p_device_id", deviceId)
        }
        val rpcNames = listOf("verify_exambro_participant", "verify_student_exam")
        for (rpc in rpcNames) {
            val resp = executePost("${cfg.supabaseUrl}/rest/v1/rpc/$rpc", body.toString(), cfg) ?: continue
            if (resp.code in 200..299) {
                val obj = runCatching { JSONObject(resp.body) }.getOrNull() ?: continue
                val ok = obj.optBoolean("ok", true) && obj.optBoolean("valid", true)
                val status = obj.optString("status", "ACTIVE").uppercase()
                if (!ok || status == "LOCKED_VIOLATION") {
                    val msg = obj.optFirstString("message", "error").ifBlank {
                        "Verifikasi peserta ditolak ($status)."
                    }
                    return ApiResult.Error(
                        message = msg,
                        statusCode = status,
                        isLockedViolation = status == "LOCKED_VIOLATION"
                    )
                }
                val sessionToken = obj.optFirstString("session_token", "token")
                    .ifBlank { "SB-${deviceId.take(8)}-${System.currentTimeMillis()}" }
                val examUrl = buildStudentExamUrl(
                    explicitUrl = obj.optFirstString("exam_url").takeIf { it.isNotBlank() },
                    routeHint = cfg.studentRouteHint,
                    examToken = examToken,
                    nis = nis,
                    semesterPin = semesterPin,
                    sessionToken = sessionToken,
                    deviceId = deviceId
                )
                val pkgName = obj.optFirstString("package_name").ifBlank { "Ujian $examToken" }
                val studentName = obj.optFirstString("student_name").ifBlank { "Peserta $nis" }
                configStore.saveSessionToken(sessionToken)
                configStore.saveActiveExamMeta(
                    examUrl = examUrl,
                    packageName = pkgName,
                    studentInfo = "$studentName ($nis)",
                    examToken = examToken,
                    studentNis = nis
                )
                return ApiResult.Success(
                    VerifiedExamSession(
                        sessionToken = sessionToken,
                        examUrl = examUrl,
                        studentName = studentName,
                        nis = nis,
                        className = obj.optFirstString("class_name").ifBlank { "-" },
                        packageName = pkgName,
                        status = status,
                        violationCount = obj.optInt("violation_count", 0),
                        maxViolations = obj.optInt("max_violations", 3).coerceAtLeast(1),
                        supervisorPinOverride = obj.optFirstString("supervisor_pin").takeIf { it.isNotBlank() }
                    )
                )
            } else if (resp.code == 400 || resp.code == 401 || resp.code == 403) {
                // RPC exists and explicitly rejected credentials
                val errObj = runCatching { JSONObject(resp.body) }.getOrNull()
                val msg = errObj?.optFirstString("message", "error", "hint")
                if (!msg.isNullOrBlank() && !msg.contains("function", ignoreCase = true)) {
                    return ApiResult.Error(msg)
                }
            }
        }
        return null
    }

    private sealed interface PackageLookupResult {
        data class Found(val row: JSONObject) : PackageLookupResult
        data object NotFound : PackageLookupResult
        data class TableAccessError(val message: String) : PackageLookupResult
    }

    private fun findExamPackageRow(cfg: WebSupabaseConfig, token: String): PackageLookupResult {
        val packageTables = listOf("exam_packages", "packages", "exams", "ujian")
        val tokenColumns = listOf("token", "exam_token", "access_token", "code")
        var anyTableMatched = false

        for (table in packageTables) {
            for (col in tokenColumns) {
                val encodedVal = Uri.encode(token)
                val url = "${cfg.supabaseUrl}/rest/v1/$table?$col=ilike.$encodedVal&select=*&limit=5"
                val resp = executeGet(url, cfg) ?: continue
                when (resp.code) {
                    in 200..299 -> {
                        anyTableMatched = true
                        val arr = runCatching { JSONArray(resp.body) }.getOrNull() ?: continue
                        if (arr.length() > 0) {
                            return PackageLookupResult.Found(arr.getJSONObject(0))
                        }
                    }
                    401, 403 -> {
                        return PackageLookupResult.TableAccessError(
                            "Akses validasi Supabase ditolak (HTTP ${resp.code}). Periksa kebijakan RLS atau API Key."
                        )
                    }
                    404 -> break // Tabel tidak ditemukan, coba tabel berikutnya
                }
            }
        }
        return if (anyTableMatched) {
            PackageLookupResult.NotFound
        } else {
            PackageLookupResult.TableAccessError(
                "Tabel paket ujian di Supabase belum dapat diakses atau tidak ditemukan."
            )
        }
    }

    private sealed interface StudentLookupResult {
        data class Found(val row: JSONObject) : StudentLookupResult
        data object NotFound : StudentLookupResult
        data class AccessError(val message: String) : StudentLookupResult
    }

    private fun findStudentByNis(cfg: WebSupabaseConfig, nis: String): StudentLookupResult {
        val studentTables = listOf("students", "peserta", "siswa")
        val nisColumns = listOf("nis", "student_id", "nomor_induk")
        var anyTableMatched = false

        for (table in studentTables) {
            for (col in nisColumns) {
                val encodedNis = Uri.encode(nis)
                val url = "${cfg.supabaseUrl}/rest/v1/$table?$col=eq.$encodedNis&select=*&limit=5"
                val resp = executeGet(url, cfg) ?: continue
                when (resp.code) {
                    in 200..299 -> {
                        anyTableMatched = true
                        val arr = runCatching { JSONArray(resp.body) }.getOrNull() ?: continue
                        if (arr.length() > 0) {
                            return StudentLookupResult.Found(arr.getJSONObject(0))
                        }
                    }
                    401, 403 -> {
                        return StudentLookupResult.AccessError(
                            "Akses validasi peserta di Supabase ditolak (HTTP ${resp.code})."
                        )
                    }
                    404 -> break
                }
            }
        }
        return if (anyTableMatched) {
            StudentLookupResult.NotFound
        } else {
            StudentLookupResult.AccessError(
                "Tabel peserta (students) di Supabase tidak ditemukan atau belum diizinkan."
            )
        }
    }

    private fun findExistingExamSession(
        cfg: WebSupabaseConfig,
        nis: String,
        examToken: String
    ): JSONObject? {
        val encodedNis = Uri.encode(nis)
        val encodedToken = Uri.encode(examToken)
        for (table in listOf("exam_sessions", "sessions")) {
            val url = "${cfg.supabaseUrl}/rest/v1/$table?nis=eq.$encodedNis&exam_token=ilike.$encodedToken&order=created_at.desc&limit=1"
            val resp = executeGet(url, cfg) ?: continue
            if (resp.code in 200..299) {
                val arr = runCatching { JSONArray(resp.body) }.getOrNull() ?: continue
                if (arr.length() > 0) return arr.getJSONObject(0)
            }
        }
        return null
    }

    private fun mapPackageRow(
        row: JSONObject,
        token: String,
        routeHint: String?
    ): DecodedExamPackage {
        val status = row.optFirstString("status").ifBlank {
            if (row.optBoolean("is_active", true)) "ACTIVE" else "INACTIVE"
        }.uppercase()
        return DecodedExamPackage(
            packageId = row.optFirstString("id", "package_id"),
            packageName = row.optFirstString("package_name", "title", "name", "judul")
                .ifBlank { "Paket Ujian $token" },
            subject = row.optFirstString("subject", "mapel", "mata_pelajaran")
                .ifBlank { "Universal Semua Mata Pelajaran" },
            className = row.optFirstString("class_name", "classroom", "kelas")
                .ifBlank { "Semua Kelas" },
            examToken = token,
            status = status,
            examUrl = buildStudentExamUrl(
                explicitUrl = row.optFirstString("exam_url", "url").takeIf { it.isNotBlank() },
                routeHint = routeHint,
                examToken = token,
                nis = "",
                semesterPin = "",
                sessionToken = "",
                deviceId = ""
            ),
            maxViolations = row.optInt("max_violations", 3).coerceAtLeast(1),
            durationMinutes = row.optInt("duration_minutes", 90)
        )
    }

    /**
     * Membangun URL tujuan khusus mode Ujian Siswa pada https://proforkoc.github.io/exambro/
     * (tidak memuat root login guru secara polos).
     */
    fun buildStudentExamUrl(
        explicitUrl: String?,
        routeHint: String?,
        examToken: String,
        nis: String,
        semesterPin: String,
        sessionToken: String,
        deviceId: String
    ): String {
        val baseWithSlash = AppConfigStore.SERVER_BASE_URL.trimEnd('/') + "/"
        val targetBase = when {
            !explicitUrl.isNullOrBlank() && explicitUrl.startsWith("https://proforkoc.github.io", ignoreCase = true) -> explicitUrl
            !explicitUrl.isNullOrBlank() && !explicitUrl.startsWith("http", ignoreCase = true) -> "$baseWithSlash${explicitUrl.trimStart('/')}"
            else -> baseWithSlash
        }

        val builder = Uri.parse(targetBase).buildUpon()
            .appendQueryParameter("mode", "student")
            .appendQueryParameter("role", "student")
            .appendQueryParameter("view", "exam")
            .appendQueryParameter("portal", "siswa")
            .appendQueryParameter("client", BuildConfig.EXAMBRO_CLIENT_VERSION)

        if (examToken.isNotBlank()) {
            builder.appendQueryParameter("token", examToken)
            builder.appendQueryParameter("exam_token", examToken)
        }
        if (nis.isNotBlank()) {
            builder.appendQueryParameter("nis", nis)
        }
        if (semesterPin.isNotBlank()) {
            builder.appendQueryParameter("pin", semesterPin)
        }
        if (sessionToken.isNotBlank()) {
            builder.appendQueryParameter("session_token", sessionToken)
        }
        if (deviceId.isNotBlank()) {
            builder.appendQueryParameter("device_id", deviceId)
        }

        val built = builder.build().toString()
        if (!routeHint.isNullOrBlank() && !built.contains("#")) {
            val hashParams = Uri.Builder()
                .appendQueryParameter("mode", "student")
                .apply {
                    if (examToken.isNotBlank()) appendQueryParameter("token", examToken)
                    if (nis.isNotBlank()) appendQueryParameter("nis", nis)
                    if (semesterPin.isNotBlank()) appendQueryParameter("pin", semesterPin)
                }
                .build()
                .encodedQuery
            return if (!hashParams.isNullOrBlank()) "$built$routeHint?$hashParams" else "$built$routeHint"
        }
        return built
    }

    private data class RawHttpResponse(val code: Int, val body: String)

    private fun executeGet(url: String, cfg: WebSupabaseConfig): RawHttpResponse? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("apikey", cfg.supabaseAnonKey)
                .header("Authorization", "Bearer ${cfg.supabaseAnonKey}")
                .header(ExambroHeaderInterceptor.HEADER_CLIENT, BuildConfig.EXAMBRO_CLIENT_VERSION)
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                RawHttpResponse(resp.code, resp.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun executePost(url: String, jsonBody: String, cfg: WebSupabaseConfig): RawHttpResponse? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("apikey", cfg.supabaseAnonKey)
                .header("Authorization", "Bearer ${cfg.supabaseAnonKey}")
                .header(ExambroHeaderInterceptor.HEADER_CLIENT, BuildConfig.EXAMBRO_CLIENT_VERSION)
                .header("Accept", "application/json")
                .header("Prefer", "return=representation")
                .post(jsonBody.toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                RawHttpResponse(resp.code, resp.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun JSONObject.optFirstString(vararg keys: String): String {
        for (key in keys) {
            if (has(key) && !isNull(key)) {
                val value = optString(key, "").trim()
                if (value.isNotBlank() && !value.equals("null", ignoreCase = true)) {
                    return value
                }
            }
        }
        return ""
    }
}
