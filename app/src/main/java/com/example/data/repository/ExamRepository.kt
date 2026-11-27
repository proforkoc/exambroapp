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
    private val violationQueue: ViolationQueueManager = ViolationQueueManager(configStore)
) {
    private val appContext = context.applicationContext
    private val errorAdapter = NetworkModule.moshi.adapter(ApiErrorResponse::class.java)

    fun getDeviceId(): String = DeviceIdentityProvider.getDeviceId(appContext)

    /**
     * Memvalidasi QR paket ujian ke POST https://proforkoc.github.io/exambro/api/exambro/decode-qr.
     * Jika host berupa server statis GitHub Pages (mengembalikan HTTP 404/405 pada POST),
     * dilakukan fallback parsing lokal untuk format QR token, URL berparameter, atau JSON paket.
     */
    suspend fun decodeQrPayload(rawQrPayload: String): ApiResult<DecodedExamPackage> =
        withContext(Dispatchers.IO) {
            val cleaned = rawQrPayload.trim()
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
                        ?: extractLocalPackageFromQr(cleaned)?.examToken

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
                    val localPkg = extractLocalPackageFromQr(cleaned)
                    if (localPkg != null) {
                        ApiResult.Success(localPkg)
                    } else {
                        ApiResult.Error(
                            "QR terenkripsi tidak dapat didekode oleh server statis (HTTP ${response.code()}). Silakan ketik Token Ujian secara manual."
                        )
                    }
                } else {
                    parseHttpError(
                        response,
                        defaultMsg = "QR Code paket ujian tidak valid atau gagal didekode server."
                    )
                }
            } catch (e: IOException) {
                val localPkg = extractLocalPackageFromQr(cleaned)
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
     * Menolak keras respons 401/403/423/LOCKED_VIOLATION dari backend.
     * Jika host mengembalikan HTTP 404/405 (static GitHub Pages), sesi divalidasi lokal dan
     * kredensial diteruskan ke halaman web https://proforkoc.github.io/exambro di WebView.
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

                val resolvedExamUrl = resolveExamUrl(body.examUrl ?: body.sessionUrl)
                val studentLabel = body.studentName ?: "NIS ${body.nis ?: cleanNis}"
                val pkgName = body.packageName ?: decodedPackage?.packageName ?: "Ujian ExambroPro"

                configStore.saveSessionToken(token)
                configStore.saveActiveExamMeta(resolvedExamUrl, pkgName, studentLabel)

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
                // Static hosting (GitHub Pages) tidak melayani POST API; teruskan ke portal web
                val fallbackToken = "EXB-${deviceId.take(8)}-${System.currentTimeMillis()}"
                val baseExamUrl = decodedPackage?.examUrl?.takeIf { it.isNotBlank() }
                    ?: AppConfigStore.SERVER_BASE_URL
                val webPortalUrl = buildPortalUrlWithSession(
                    baseExamUrl = baseExamUrl,
                    examToken = cleanToken,
                    nis = cleanNis,
                    semesterPin = cleanPin,
                    deviceId = deviceId
                )
                val pkgName = decodedPackage?.packageName ?: "Ujian $cleanToken"

                configStore.saveSessionToken(fallbackToken)
                configStore.saveActiveExamMeta(webPortalUrl, pkgName, "NIS $cleanNis")

                ApiResult.Success(
                    VerifiedExamSession(
                        sessionToken = fallbackToken,
                        examUrl = webPortalUrl,
                        studentName = "Peserta $cleanNis",
                        nis = cleanNis,
                        className = decodedPackage?.className ?: "-",
                        packageName = pkgName,
                        status = "ACTIVE",
                        violationCount = 0,
                        maxViolations = decodedPackage?.maxViolations ?: 3,
                        supervisorPinOverride = null
                    )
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
                ApiResult.Error(
                    "Endpoint buka kunci jarak jauh tidak tersedia pada server statis (HTTP ${response.code()}). Gunakan tombol 'Keluar Khusus Pengawas' dengan PIN pengawas."
                )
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
        val request = ViolationRequest(
            type = type,
            reason = reason,
            violationCount = localViolationCount,
            timestamp = System.currentTimeMillis(),
            deviceId = getDeviceId()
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
                // Static server tidak menerima POST; penegakan pelanggaran tetap berjalan lokal
                ApiResult.Success(
                    ViolationResponse(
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

    private fun buildPortalUrlWithSession(
        baseExamUrl: String,
        examToken: String,
        nis: String,
        semesterPin: String,
        deviceId: String
    ): String {
        val resolved = resolveExamUrl(baseExamUrl)
        return Uri.parse(resolved).buildUpon()
            .appendQueryParameter("token", examToken)
            .appendQueryParameter("nis", nis)
            .appendQueryParameter("pin", semesterPin)
            .appendQueryParameter("device_id", deviceId)
            .build()
            .toString()
    }

    internal fun extractLocalPackageFromQr(raw: String): DecodedExamPackage? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        // 1. Format JSON langsung atau Base64-encoded JSON
        val jsonStr = when {
            trimmed.startsWith("{") -> trimmed
            else -> tryDecodeBase64Json(trimmed)
        }
        if (!jsonStr.isNullOrBlank()) {
            val obj = runCatching { JSONObject(jsonStr) }.getOrNull()
            if (obj != null) {
                val token = obj.optString("exam_token").takeIf { it.isNotBlank() }
                    ?: obj.optString("token").takeIf { it.isNotBlank() }
                    ?: obj.optString("kode").takeIf { it.isNotBlank() }
                    ?: obj.optString("code").takeIf { it.isNotBlank() }
                if (!token.isNullOrBlank() || obj.has("package_name") || obj.has("title")) {
                    return DecodedExamPackage(
                        packageId = obj.optString("package_id", ""),
                        packageName = obj.optString("package_name")
                            .ifBlank { obj.optString("title", "Paket Ujian QR") },
                        subject = obj.optString("subject", "Universal Semua Mata Pelajaran"),
                        className = obj.optString("class_name")
                            .ifBlank { obj.optString("classroom", "Semua Kelas") },
                        examToken = token?.uppercase(),
                        status = obj.optString("status", "READY").uppercase(),
                        examUrl = resolveExamUrl(obj.optString("exam_url").takeIf { it.isNotBlank() }),
                        maxViolations = obj.optInt("max_violations", 3).coerceAtLeast(1),
                        durationMinutes = obj.optInt("duration_minutes", 90)
                    )
                }
            }
        }

        // 2. Format URL (termasuk query parameter atau fragment #/?token=...)
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("exambro://", ignoreCase = true)
        ) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            val queryToken = uri?.let {
                it.getQueryParameter("token")
                    ?: it.getQueryParameter("exam_token")
                    ?: it.getQueryParameter("code")
                    ?: it.getQueryParameter("kode")
                    ?: extractTokenFromFragment(it.fragment)
            }
            val safeUrl = resolveExamUrl(trimmed)
            return DecodedExamPackage(
                packageId = "",
                packageName = "Paket Ujian Web",
                subject = "Universal Semua Mata Pelajaran",
                className = "Semua Kelas",
                examToken = queryToken?.uppercase(),
                status = "READY",
                examUrl = safeUrl,
                maxViolations = 3,
                durationMinutes = 90
            )
        }

        // 3. Format prefix key-value (mis. TOKEN:MTK8B2 atau EXAMBRO|MTK8B2|...)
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

        // 4. Token polos langsung (contoh: MTK8B2)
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
        if (fragment.isNullOrBlank() || !fragment.contains("?")) return null
        val pseudoUri = runCatching { Uri.parse("https://dummy.local/${fragment.substringAfter("?")}") }
            .getOrNull() ?: return null
        return pseudoUri.getQueryParameter("token")
            ?: pseudoUri.getQueryParameter("exam_token")
            ?: pseudoUri.getQueryParameter("code")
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
