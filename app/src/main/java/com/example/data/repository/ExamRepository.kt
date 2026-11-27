package com.example.data.repository

import android.content.Context
import android.net.Uri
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

class ExamRepository(
    context: Context,
    private val configStore: AppConfigStore = AppConfigStore(context),
    private val violationQueue: ViolationQueueManager = ViolationQueueManager(configStore)
) {
    private val appContext = context.applicationContext
    private val errorAdapter = NetworkModule.moshi.adapter(ApiErrorResponse::class.java)

    fun getDeviceId(): String = DeviceIdentityProvider.getDeviceId(appContext)

    /**
     * Meneruskan payload QR terenkripsi AES-256-GCM mentah ke
     * POST https://proforkoc.github.io/exambro/api/exambro/decode-qr
     * dengan header X-Exambro-Client.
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
                        ?: extractTokenIfPlainOrStructured(cleaned)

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
                } else {
                    parseHttpError(
                        response,
                        defaultMsg = "QR Code paket ujian tidak valid atau gagal didekode server."
                    )
                }
            } catch (e: IOException) {
                ApiResult.Error("Gagal terhubung ke ${AppConfigStore.SERVER_BASE_URL}: ${e.localizedMessage ?: "cek jaringan"}")
            } catch (e: Exception) {
                ApiResult.Error("Kesalahan memproses QR Code: ${e.localizedMessage ?: "tidak diketahui"}")
            }
        }

    suspend fun verifyParticipant(
        examToken: String,
        nis: String,
        semesterPin: String,
        packageId: String?
    ): ApiResult<VerifiedExamSession> = withContext(Dispatchers.IO) {
        try {
            val api = NetworkModule.getApiService(configStore)
            val request = VerifyRequest(
                examToken = examToken.trim().uppercase(),
                nis = nis.trim(),
                semesterPin = semesterPin.trim(),
                deviceId = getDeviceId(),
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
                val studentLabel = body.studentName ?: "NIS ${body.nis ?: nis}"
                val pkgName = body.packageName ?: "Ujian ExambroPro"

                configStore.saveSessionToken(token)
                configStore.saveActiveExamMeta(resolvedExamUrl, pkgName, studentLabel)

                ApiResult.Success(
                    VerifiedExamSession(
                        sessionToken = token,
                        examUrl = resolvedExamUrl,
                        studentName = body.studentName ?: "Peserta Ujian",
                        nis = body.nis ?: nis.trim(),
                        className = body.className ?: "-",
                        packageName = pkgName,
                        status = status,
                        violationCount = body.violationCount ?: 0,
                        maxViolations = body.maxViolations ?: 3,
                        supervisorPinOverride = body.supervisorPin?.takeIf { it.isNotBlank() }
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
            resp.isSuccessful || resp.code() == 409 || resp.code() == 423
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

    private fun extractTokenIfPlainOrStructured(raw: String): String? {
        if (raw.startsWith("{")) {
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            val jsonToken = obj?.optString("exam_token")?.takeIf { it.isNotBlank() }
                ?: obj?.optString("token")?.takeIf { it.isNotBlank() }
            if (!jsonToken.isNullOrBlank()) return jsonToken
        }
        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            val queryToken = runCatching { Uri.parse(raw).getQueryParameter("token") }.getOrNull()
                ?: runCatching { Uri.parse(raw).getQueryParameter("exam_token") }.getOrNull()
            if (!queryToken.isNullOrBlank()) return queryToken
        }
        if (raw.length in 4..20 && raw.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
            return raw
        }
        return null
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
