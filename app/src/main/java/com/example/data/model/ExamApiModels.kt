package com.example.data.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class DecodeQrRequest(
    @Json(name = "qr_payload") val qrPayload: String
)

@JsonClass(generateAdapter = true)
data class DecodeQrResponse(
    @Json(name = "package_id") val packageId: String? = null,
    @Json(name = "package_name") val packageName: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "subject") val subject: String? = null,
    @Json(name = "class_name") val className: String? = null,
    @Json(name = "classroom") val classroom: String? = null,
    @Json(name = "exam_token") val examToken: String? = null,
    @Json(name = "token") val token: String? = null,
    @Json(name = "status") val status: String? = null,
    @Json(name = "exam_url") val examUrl: String? = null,
    @Json(name = "max_violations") val maxViolations: Int? = null,
    @Json(name = "duration_minutes") val durationMinutes: Int? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "error") val error: String? = null
)

@JsonClass(generateAdapter = true)
data class VerifyRequest(
    @Json(name = "exam_token") val examToken: String,
    @Json(name = "nis") val nis: String,
    @Json(name = "semester_pin") val semesterPin: String,
    @Json(name = "device_id") val deviceId: String,
    @Json(name = "package_id") val packageId: String? = null
)

@JsonClass(generateAdapter = true)
data class VerifyResponse(
    @Json(name = "session_token") val sessionToken: String? = null,
    @Json(name = "exam_url") val examUrl: String? = null,
    @Json(name = "session_url") val sessionUrl: String? = null,
    @Json(name = "status") val status: String? = null,
    @Json(name = "student_name") val studentName: String? = null,
    @Json(name = "nis") val nis: String? = null,
    @Json(name = "class_name") val className: String? = null,
    @Json(name = "package_name") val packageName: String? = null,
    @Json(name = "max_violations") val maxViolations: Int? = null,
    @Json(name = "violation_count") val violationCount: Int? = null,
    @Json(name = "supervisor_pin") val supervisorPin: String? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "error") val error: String? = null
)

@JsonClass(generateAdapter = true)
data class SessionStatusResponse(
    @Json(name = "status") val status: String? = null,
    @Json(name = "locked") val locked: Boolean? = null,
    @Json(name = "violation_count") val violationCount: Int? = null,
    @Json(name = "max_violations") val maxViolations: Int? = null,
    @Json(name = "exam_url") val examUrl: String? = null,
    @Json(name = "student_name") val studentName: String? = null,
    @Json(name = "package_name") val packageName: String? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "error") val error: String? = null
)

@JsonClass(generateAdapter = true)
data class ViolationRequest(
    @Json(name = "type") val type: String,
    @Json(name = "reason") val reason: String,
    @Json(name = "violation_count") val violationCount: Int,
    @Json(name = "timestamp") val timestamp: Long,
    @Json(name = "device_id") val deviceId: String
)

@JsonClass(generateAdapter = true)
data class ViolationResponse(
    @Json(name = "status") val status: String? = null,
    @Json(name = "locked") val locked: Boolean? = null,
    @Json(name = "violation_count") val violationCount: Int? = null,
    @Json(name = "max_violations") val maxViolations: Int? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "error") val error: String? = null
)

@JsonClass(generateAdapter = true)
data class SubmitExamRequest(
    @Json(name = "device_id") val deviceId: String,
    @Json(name = "reason") val reason: String,
    @Json(name = "timestamp") val timestamp: Long
)

@JsonClass(generateAdapter = true)
data class SubmitExamResponse(
    @Json(name = "status") val status: String? = null,
    @Json(name = "submitted") val submitted: Boolean? = null,
    @Json(name = "message") val message: String? = null
)

@JsonClass(generateAdapter = true)
data class ApiErrorResponse(
    @Json(name = "status") val status: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "error") val error: String? = null,
    @Json(name = "message") val message: String? = null
)

data class DecodedExamPackage(
    val packageId: String,
    val packageName: String,
    val subject: String,
    val className: String,
    val examToken: String?,
    val status: String,
    val examUrl: String,
    val maxViolations: Int,
    val durationMinutes: Int
)

data class VerifiedExamSession(
    val sessionToken: String,
    val examUrl: String,
    val studentName: String,
    val nis: String,
    val className: String,
    val packageName: String,
    val status: String,
    val violationCount: Int,
    val maxViolations: Int,
    val supervisorPinOverride: String?
)

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(
        val message: String,
        val statusCode: String? = null,
        val isLockedViolation: Boolean = false
    ) : ApiResult<Nothing>()
}
