package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.example.core.config.AppConfigStore
import com.example.core.config.DeviceIdentityProvider
import com.example.data.model.ApiErrorResponse
import com.example.data.model.ApiResult
import com.example.data.model.DecodeQrRequest
import com.example.data.model.DecodedExamPackage
import com.example.data.model.SessionStatusResponse
import com.example.data.model.SubmitExamRequest
import com.example.data.model.VerifiedExamSession
import com.example.data.model.VerifyRequest
import com.example.data.model.ViolationRequest
import com.example.data.model.ViolationResponse
import com.example.data.network.NetworkModule
import com.example.data.network.SupabaseConfigResolver
import com.example.data.network.SupabaseExamService
import com.example.data.network.ViolationQueueManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import retrofit2.Response
import java.io.IOException
import java.nio.charset.StandardCharsets

class ExamRepository(
    context: Context,
    private val configStore: AppConfigStore = AppConfigStore(context),
    private val violationQueue: ViolationQueueManager = ViolationQueueManager(configStore),
    private val supabaseService: SupabaseExamService = SupabaseExamService()
) {
    private val appContext = context.applicationContext
    private val errorAdapter = NetworkModule.moshi.adapter(ApiErrorResponse::class.java)

    fun getDeviceId(): String = DeviceIdentityProvider.getDeviceId(appContext)

    /**
     * Mengekstrak payload QR Code paket ujian (teks token langsung, URL berparameter/hash,
     * JSON/Base64 JSON, atau payload terenkripsi via POST /api/exambro/decode-qr).
     * Bila token langsung terbaca dari QR, detail paket juga diperkaya dari Supabase bila tersedia.
     */
    suspend fun decodeQrPayload(rawQrPayload: String): ApiResult<DecodedExamPackage> =
        withContext(Dispatchers.IO) {
            val cleaned = rawQrPayload.trim()
            if (cleaned.isEmpty()) {
                return@withContext ApiResult.Error("Isi QR Code kosong.")
            }

            // 1. Coba ekstraksi token langsung (teks token, URL query/hash, JSON, key=value)
            val localPkg = extractLocalPackageFromQr(cleaned)
            val localToken = localPkg?.examToken?.trim().orEmpty()
            if (localPkg != null && localToken.isNotEmpty()) {
                val enriched = runCatching { supabaseService.lookupPackageByToken(localToken) }.getOrNull()
                if (enriched != null) {
                    return@withContext ApiResult.Success(enriched)
                }
                return@withContext ApiResult.Success(localPkg)
            }

            // 2. Jika payload berupa ciphertext terenkripsi atau tidak memiliki token terbaca,
            // kirim ke backend /api/exambro/decode-qr
            try {
                val api = NetworkModule.getApiService(configStore)
                val response = api.decodeQr(DecodeQrRequest(qrPayload = cleaned))
                if (response.isSuccessful) {
                    val body = response.body()
                    if (body == null) {
                        return@withContext ApiResult.Error("Respons decode QR kosong dari server.")
                    }
                    val status = body.status?.uppercase() ?: "READY"
                    if (!body.error.isNullOrBlank()) {
                        return@withContext ApiResult.Error(body.error, statusCode = status)
                    }
                    val resolvedToken = body.examToken?.trim()?.takeIf { it.isNotEmpty() }
                        ?: body.token?.trim()?.takeIf { it.isNotEmpty() }
                        ?: localPkg?.examToken

                    val pkg = DecodedExamPackage(
                        packageId = body.packageId ?: "",
                        packageName = body.packageName ?: body.title ?: "Paket Ujian Terverifikasi",
                        subject = body.subject ?: "Universal Semua Mata Pelajaran",
                        className = body.className ?: body.classroom ?: "Semua Kelas",
                        examToken = resolvedToken?.uppercase(),
                        status = status,
                        examUrl = resolveExamUrl(body.examUrl),
                        maxViolations = body.maxViolations ?: 3,
                        durationMinutes = body.durationMinutes ?: 90
                    )
                    ApiResult.Success(pkg)
                } else if (response.code() == 405 || response.code() == 404) {
                    if (localPkg != null) {
                        ApiResult.Success(localPkg)
                    } else {
                        ApiResult.Error(
                            "Format QR tidak mengandung Token Ujian yang terbaca dan endpoint dekripsi tidak tersedia (HTTP ${response.code()}). Ketik Token Ujian secara manual."
                        )
                    }
                } else {
                    parseHttpError(
                        response,
                        defaultMsg = "QR Code paket ujian tidak valid atau gagal didekode server."
                    )
                }
            } catch (e: IOException) {
                if (localPkg != null) {
                    ApiResult.Success(localPkg)
                } else {
                    ApiResult.Error("Gagal terhubung ke ${AppConfigStore.SERVER_BASE_URL}: ${e.localizedMessage ?: "cek jaringan"}")
                }
            } catch (e: Exception) {
                ApiResult.Error("Kesalahan memproses QR Code: ${e.localizedMessage ?: "tidak diketahui"}")
            }
        }

    /**
     * Memverifikasi Token Ujian, NIS, PIN Semester, dan device_id ke /api/exambro/verify.
     * Bila server utama berupa static hosting (HTTP 404/405), verifikasi dilakukan secara ketat
     * terhadap database Supabase (token aktif, NIS & PIN cocok, dan bukan LOCKED_VIOLATION).
     * Tidak pernah membuka WebView jika verifikasi gagal.
     */
    suspend fun verifyParticipant(
        examToken: String,
        nis: String,
        semesterPin: String,
        packageId: String?,
        decodedPackage: DecodedExamPackage? = null
    ): ApiResult<VerifiedExamSession> = withContext(Dispatchers.IO) {
        val cleanToken = examToken.trim().uppercase()
        val cleanNis = nis.trim()
        val cleanPin = semesterPin.trim()
        val deviceId = getDeviceId()

        try {
            val api = NetworkModule.getApiService(configStore)
            val request = VerifyRequest(
                examToken = cleanToken,
                nis = cleanNis,
                semesterPin = cleanPin,
                deviceId = deviceId,
                packageId = packageId?.takeIf { it.isNotBlank() }
            )
            val response = api.verifyParticipant(request)
            if (response.isSuccessful) {
                val body = response.body()
                if (body == null) {
                    return@withContext ApiResult.Error("Respons verifikasi kosong dari server.")
                }
                val status = body.status?.uppercase() ?: "ACTIVE"
                if (status == "LOCKED_VIOLATION") {
                    return@withContext ApiResult.Error(
                        message = body.message ?: body.error
                            ?: "Sesi peserta berstatus LOCKED_VIOLATION. Hubungi pengawas untuk Buka Kunci.",
                        statusCode = "LOCKED_VIOLATION",
                        isLockedViolation = true
                    )
                }
                val token = body.sessionToken?.trim().orEmpty()
                if (token.isEmpty()) {
                    return@withContext ApiResult.Error(
                        body.error ?: body.message ?: "Server tidak mengembalikan session_token."
                    )
                }

                val cfgHint = runCatching { SupabaseConfigResolver.resolve()?.studentRouteHint }.getOrNull()
                val rawExamUrl = body.examUrl ?: body.sessionUrl
                val resolvedExamUrl = if (rawExamUrl.isNullOrBlank()) {
                    supabaseService.buildStudentExamUrl(
                        explicitUrl = decodedPackage?.examUrl,
                        routeHint = cfgHint,
                        examToken = cleanToken,
                        nis = cleanNis,
                        semesterPin = cleanPin,
                        sessionToken = token,
                        deviceId = deviceId
                    )
                } else {
                    supabaseService.buildStudentExamUrl(
                        explicitUrl = resolveExamUrl(rawExamUrl),
                        routeHint = cfgHint,
                        examToken = cleanToken,
                        nis = cleanNis,
                        semesterPin = cleanPin,
                        sessionToken = token,
                        deviceId = deviceId
                    )
                }
                val studentLabel = body.studentName ?: "NIS ${body.nis ?: cleanNis}"
                val pkgName = body.packageName ?: decodedPackage?.packageName ?: "Ujian ExambroPro"

                configStore.saveSessionToken(token)
                configStore.saveActiveExamMeta(
                    examUrl = resolvedExamUrl,
                    packageName = pkgName,
                    studentInfo = studentLabel,
                    examToken = cleanToken,
                    studentNis = body.nis ?: cleanNis
                )

                ApiResult.Success(
                    VerifiedExamSession(
                        sessionToken = token,
                        examUrl = resolvedExamUrl,
                        studentName = body.studentName ?: "Peserta Ujian",
                        nis = body.nis ?: cleanNis,
                        className = body.className ?: decodedPackage?.className ?: "-",
                        packageName = pkgName,
                        status = status,
                        violationCount = body.violationCount ?: 0,
                        maxViolations = body.maxViolations ?: decodedPackage?.maxViolations ?: 3,
                        supervisorPinOverride = body.supervisorPin?.takeIf { it.isNotBlank() }
                    )
                )
            } else if (response.code() == 405 || response.code() == 404) {
                // Static hosting (GitHub Pages): verifikasi ketat langsung ke Supabase
                supabaseService.verifyParticipant(
                    examToken = cleanToken,
                    nis = cleanNis,
                    semesterPin = cleanPin,
                    deviceId = deviceId,
                    configStore = configStore
                )
            } else {
                parseHttpError(
                    response,
                    defaultMsg = "Verifikasi gagal. Periksa Token Ujian, NIS, dan PIN Semester."
                )
            }
        } catch (e: IOException) {
            ApiResult.Error("Koneksi ke ${AppConfigStore.SERVER_BASE_URL} gagal: ${e.localizedMessage ?: "jaringan terputus"}")
        } catch (e: Exception) {
            ApiResult.Error("Gagal memverifikasi peserta: ${e.localizedMessage ?: "tidak diketahui"}")
        }
    }

    suspend fun fetchSessionStatus(): ApiResult<SessionStatusResponse> = withContext(Dispatchers.IO) {
        val token = configStore.getSessionToken()
        if (token.isBlank()) {
            return@withContext ApiResult.Error("Session token tidak tersedia.")
        }
        try {
            flushViolationQueue()
            val api = NetworkModule.getApiService(configStore)
            val response = api.getExamSession("Bearer $token")
            if (response.isSuccessful) {
                val body = response.body() ?: SessionStatusResponse()
                ApiResult.Success(body)
            } else if (response.code() == 405 || response.code() == 404) {
                val nis = configStore.getActiveStudentNis()
                val examToken = configStore.getActiveExamToken()
                if (nis.isNotBlank() && examToken.isNotBlank()) {
                    supabaseService.fetchSessionStatus(nis = nis, examToken = examToken)
                } else {
                    ApiResult.Error(
                        "Endpoint buka kunci jarak jauh tidak tersedia (HTTP ${response.code()}). Gunakan tombol 'Keluar Khusus Pengawas' dengan PIN pengawas."
                    )
                }
            } else {
                parseHttpError(response, defaultMsg = "Gagal memeriksa status sesi ujian.")
            }
        } catch (_: IOException) {
            ApiResult.Error("Jaringan terputus saat mengecek status buka kunci.")
        } catch (e: Exception) {
            ApiResult.Error("Gagal memuat status sesi: ${e.localizedMessage ?: "error"}")
        }
    }

    suspend fun reportViolation(
        type: String,
        reason: String,
        localViolationCount: Int
    ): ApiResult<ViolationResponse> = withContext(Dispatchers.IO) {
        val token = configStore.getSessionToken()
        val deviceId = getDeviceId()
        val request = ViolationRequest(
            type = type,
            reason = reason,
            violationCount = localViolationCount,
            timestamp = System.currentTimeMillis(),
            deviceId = deviceId
        )
        if (token.isBlank()) {
            return@withContext ApiResult.Error("Token sesi kosong.")
        }

        try {
            val api = NetworkModule.getApiService(configStore)
            val response = api.reportViolation("Bearer $token", request)
            if (response.isSuccessful) {
                val body = response.body() ?: ViolationResponse()
                flushViolationQueue()
                ApiResult.Success(body)
            } else if (response.code() == 405 || response.code() == 404) {
                val nis = configStore.getActiveStudentNis()
                val examToken = configStore.getActiveExamToken()
                val sbResp = if (nis.isNotBlank() && examToken.isNotBlank()) {
                    supabaseService.reportViolation(
                        nis = nis,
                        examToken = examToken,
                        type = type,
                        reason = reason,
                        violationCount = localViolationCount,
                        deviceId = deviceId
                    )
                } else {
                    null
                }
                ApiResult.Success(
                    sbResp ?: ViolationResponse(
                        status = "ACTIVE",
                        locked = false,
                        violationCount = localViolationCount
                    )
                )
            } else {
                val err = parseHttpError(response, defaultMsg = "Gagal melaporkan pelanggaran.")
                if (err.isLockedViolation) {
                    return@withContext ApiResult.Success(
                        ViolationResponse(
                            status = "LOCKED_VIOLATION",
                            locked = true,
                            violationCount = localViolationCount,
                            message = err.message
                        )
                    )
                }
                violationQueue.enqueue(request)
                err
            }
        } catch (_: IOException) {
            violationQueue.enqueue(request)
            ApiResult.Error("Offline: laporan pelanggaran dimasukkan ke antrean retry.")
        } catch (e: Exception) {
            violationQueue.enqueue(request)
            ApiResult.Error("Gagal mengirim pelanggaran: ${e.localizedMessage ?: "antrean retry"}")
        }
    }

    suspend fun flushViolationQueue(): Int = withContext(Dispatchers.IO) {
        val token = configStore.getSessionToken()
        if (token.isBlank()) return@withContext 0
        val api = NetworkModule.getApiService(configStore)
        violationQueue.drainAndProcess { queued ->
            val resp = api.reportViolation("Bearer $token", queued)
            resp.isSuccessful || resp.code() == 409 || resp.code() == 423 ||
                resp.code() == 405 || resp.code() == 404
        }
    }

    suspend fun getPendingViolationCount(): Int = withContext(Dispatchers.IO) {
        violationQueue.pendingCount()
    }

    suspend fun submitExam(reason: String = "BRIDGE_SUBMIT"): ApiResult<Boolean> =
        withContext(Dispatchers.IO) {
            val token = configStore.getSessionToken()
            if (token.isBlank()) {
                violationQueue.clear()
                configStore.clearSessionToken()
                return@withContext ApiResult.Success(true)
            }
            return@withContext try {
                flushViolationQueue()
                val api = NetworkModule.getApiService(configStore)
                api.submitExam(
                    bearerToken = "Bearer $token",
                    request = SubmitExamRequest(
                        deviceId = getDeviceId(),
                        reason = reason,
                        timestamp = System.currentTimeMillis()
                    )
                )
                violationQueue.clear()
                configStore.clearSessionToken()
                ApiResult.Success(true)
            } catch (_: Exception) {
                violationQueue.clear()
                configStore.clearSessionToken()
                ApiResult.Success(true)
            }
        }

    /**
     * KEAMANAN DOMAIN UJIAN:
     * Mengunci URL halaman ujian agar selalu berada di bawah server permanen
     * https://proforkoc.github.io/exambro
     */
    fun resolveExamUrl(rawUrl: String?): String {
        val base = AppConfigStore.SERVER_BASE_URL.trimEnd('/')
        if (rawUrl.isNullOrBlank()) {
            return base
        }
        return if (rawUrl.startsWith("http://", ignoreCase = true) ||
            rawUrl.startsWith("https://", ignoreCase = true)
        ) {
            val allowedHost = Uri.parse(base).host?.lowercase().orEmpty()
            val targetHost = Uri.parse(rawUrl).host?.lowercase().orEmpty()
            if (targetHost == allowedHost) rawUrl else base
        } else {
            "$base/${rawUrl.trimStart('/')}"
        }
    }

    internal fun extractLocalPackageFromQr(raw: String): DecodedExamPackage? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        // 1. Format JSON langsung atau Base64-encoded JSON (termasuk objek nested data/payload)
        val jsonStr = when {
            trimmed.startsWith("{") -> trimmed
            else -> tryDecodeBase64Json(trimmed)
        }
        if (!jsonStr.isNullOrBlank()) {
            val rootObj = runCatching { JSONObject(jsonStr) }.getOrNull()
            if (rootObj != null) {
                val obj = rootObj.optJSONObject("data")
                    ?: rootObj.optJSONObject("payload")
                    ?: rootObj
                val token = listOf("exam_token", "examToken", "token", "kode_ujian", "kode", "code", "access_token")
                    .firstNotNullOfOrNull { key ->
                        obj.optString(key).takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    }
                    ?: listOf("exam_token", "examToken", "token", "kode_ujian", "kode", "code")
                        .firstNotNullOfOrNull { key ->
                            rootObj.optString(key).takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                        }

                if (!token.isNullOrBlank() || obj.has("package_name") || obj.has("title")) {
                    return DecodedExamPackage(
                        packageId = obj.optString("package_id", obj.optString("id", "")),
                        packageName = obj.optString("package_name")
                            .ifBlank { obj.optString("title", "Paket Ujian QR") },
                        subject = obj.optString("subject", "Universal Semua Mata Pelajaran"),
                        className = obj.optString("class_name")
                            .ifBlank { obj.optString("classroom", "Semua Kelas") },
                        examToken = token?.trim()?.uppercase(),
                        status = obj.optString("status", "READY").uppercase(),
                        examUrl = resolveExamUrl(obj.optString("exam_url").takeIf { it.isNotBlank() }),
                        maxViolations = obj.optInt("max_violations", 3).coerceAtLeast(1),
                        durationMinutes = obj.optInt("duration_minutes", 90)
                    )
                }
            }
        }

        // 2. Format URL (termasuk query parameter, fragment #/?token=..., atau segmen path)
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("exambro://", ignoreCase = true)
        ) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            val queryToken = uri?.let {
                it.getQueryParameter("token")
                    ?: it.getQueryParameter("exam_token")
                    ?: it.getQueryParameter("examToken")
                    ?: it.getQueryParameter("kode_ujian")
                    ?: it.getQueryParameter("code")
                    ?: it.getQueryParameter("kode")
                    ?: it.getQueryParameter("t")
                    ?: extractTokenFromFragment(it.fragment)
                    ?: extractTokenFromPath(it.pathSegments)
            }
            val safeUrl = resolveExamUrl(trimmed)
            if (!queryToken.isNullOrBlank()) {
                return DecodedExamPackage(
                    packageId = "",
                    packageName = "Paket Ujian Web",
                    subject = "Universal Semua Mata Pelajaran",
                    className = "Semua Kelas",
                    examToken = queryToken.trim().uppercase(),
                    status = "READY",
                    examUrl = safeUrl,
                    maxViolations = 3,
                    durationMinutes = 90
                )
            }
        }

        // 3. Format key-value / label (mis. "TOKEN: MTK8B2", "exam_token=MTK8B2", "Kode Ujian: MTK8B2")
        val kvRegex = Regex(
            """(?:exam_?token|token|kode_?ujian|kode|code)\s*[:=]\s*([A-Za-z0-9_-]{3,24})""",
            RegexOption.IGNORE_CASE
        )
        val kvMatch = kvRegex.find(trimmed)
        if (kvMatch != null) {
            val extracted = kvMatch.groupValues[1].trim().uppercase()
            return DecodedExamPackage(
                packageId = "",
                packageName = "Paket Ujian ($extracted)",
                subject = "Universal Semua Mata Pelajaran",
                className = "Semua Kelas",
                examToken = extracted,
                status = "READY",
                examUrl = AppConfigStore.SERVER_BASE_URL,
                maxViolations = 3,
                durationMinutes = 90
            )
        }

        // 4. Format delimiter pipa (mis. EXAMBRO|MTK8B2|Matematika|VIII-A)
        if (trimmed.contains("|")) {
            val parts = trimmed.split("|").map { it.trim() }.filter { it.isNotEmpty() }
            val candidate = parts.firstOrNull {
                !it.equals("EXAMBRO", ignoreCase = true) && it.length in 3..24 &&
                    it.all { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' }
            }
            if (!candidate.isNullOrBlank()) {
                return DecodedExamPackage(
                    packageId = "",
                    packageName = parts.getOrNull(2) ?: "Paket Ujian QR",
                    subject = "Universal Semua Mata Pelajaran",
                    className = parts.getOrNull(3) ?: "Semua Kelas",
                    examToken = candidate.uppercase(),
                    status = "READY",
                    examUrl = AppConfigStore.SERVER_BASE_URL,
                    maxViolations = 3,
                    durationMinutes = 90
                )
            }
        }

        // 5. Token polos langsung (contoh: MTK8B2 atau MTK8A1)
        if (trimmed.length in 3..24 &&
            trimmed.all { it.isLetterOrDigit() || it == '-' || it == '_' }
        ) {
            return DecodedExamPackage(
                packageId = "",
                packageName = "Paket Ujian ($trimmed)",
                subject = "Universal Semua Mata Pelajaran",
                className = "Semua Kelas",
                examToken = trimmed.uppercase(),
                status = "READY",
                examUrl = AppConfigStore.SERVER_BASE_URL,
                maxViolations = 3,
                durationMinutes = 90
            )
        }

        return null
    }

    private fun extractTokenFromFragment(fragment: String?): String? {
        if (fragment.isNullOrBlank()) return null
        if (fragment.contains("?")) {
            val pseudoUri = runCatching { Uri.parse("https://dummy.local/?${fragment.substringAfter("?")}") }
                .getOrNull() ?: return null
            return pseudoUri.getQueryParameter("token")
                ?: pseudoUri.getQueryParameter("exam_token")
                ?: pseudoUri.getQueryParameter("examToken")
                ?: pseudoUri.getQueryParameter("kode_ujian")
                ?: pseudoUri.getQueryParameter("code")
                ?: pseudoUri.getQueryParameter("kode")
                ?: pseudoUri.getQueryParameter("t")
        }
        val segment = fragment.trim('/').substringAfterLast('/')
        return if (segment.length in 4..24 &&
            segment.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
            segment.lowercase() !in setOf("student", "siswa", "exam", "ujian", "login")
        ) {
            segment
        } else {
            null
        }
    }

    private fun extractTokenFromPath(pathSegments: List<String>?): String? {
        if (pathSegments.isNullOrEmpty()) return null
        val triggerIndex = pathSegments.indexOfLast {
            it.lowercase() in setOf("exam", "ujian", "token", "paket", "join")
        }
        if (triggerIndex >= 0 && triggerIndex + 1 < pathSegments.size) {
            val candidate = pathSegments[triggerIndex + 1].trim()
            if (candidate.length in 3..24 && candidate.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                return candidate
            }
        }
        return null
    }

    private fun tryDecodeBase64Json(input: String): String? {
        return runCatching {
            val decoded = String(Base64.decode(input, Base64.DEFAULT), StandardCharsets.UTF_8).trim()
            if (decoded.startsWith("{") && decoded.endsWith("}")) decoded else null
        }.getOrNull()
    }

    private fun parseHttpError(response: Response<*>, defaultMsg: String): ApiResult.Error {
        val rawBody = runCatching { response.errorBody()?.string() }.getOrNull()
        val parsed = if (!rawBody.isNullOrBlank()) {
            runCatching { errorAdapter.fromJson(rawBody) }.getOrNull()
        } else {
            null
        }
        val statusCode = parsed?.status?.uppercase() ?: parsed?.code?.uppercase()
        val isLocked = statusCode == "LOCKED_VIOLATION" ||
            rawBody?.contains("LOCKED_VIOLATION", ignoreCase = true) == true
        val msg = parsed?.message?.takeIf { it.isNotBlank() }
            ?: parsed?.error?.takeIf { it.isNotBlank() }
            ?: when (response.code()) {
                401 -> "Token ujian atau PIN semester salah, atau sesi telah berakhir."
                403 -> if (isLocked) {
                    "Sesi dikunci karena pelanggaran (LOCKED_VIOLATION). Minta pengawas untuk Buka Kunci."
                } else {
                    "Akses ditolak: NIS tidak terdaftar pada kelas/paket ini."
                }
                423 -> "Sesi berstatus LOCKED_VIOLATION. Hubungi pengawas untuk Buka Kunci."
                else -> "$defaultMsg (HTTP ${response.code()})"
            }
        return ApiResult.Error(message = msg, statusCode = statusCode, isLockedViolation = isLocked)
    }
}
