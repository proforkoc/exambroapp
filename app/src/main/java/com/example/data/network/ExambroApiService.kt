package com.example.data.network

import com.example.data.model.DecodeQrRequest
import com.example.data.model.DecodeQrResponse
import com.example.data.model.SessionStatusResponse
import com.example.data.model.SubmitExamRequest
import com.example.data.model.SubmitExamResponse
import com.example.data.model.VerifyRequest
import com.example.data.model.VerifyResponse
import com.example.data.model.ViolationRequest
import com.example.data.model.ViolationResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

interface ExambroApiService {

    @POST("api/exambro/decode-qr")
    suspend fun decodeQr(
        @Body request: DecodeQrRequest
    ): Response<DecodeQrResponse>

    @POST("api/exambro/verify")
    suspend fun verifyParticipant(
        @Body request: VerifyRequest
    ): Response<VerifyResponse>

    @GET("api/exam/session")
    suspend fun getExamSession(
        @Header("Authorization") bearerToken: String
    ): Response<SessionStatusResponse>

    @POST("api/exam/violation")
    suspend fun reportViolation(
        @Header("Authorization") bearerToken: String,
        @Body request: ViolationRequest
    ): Response<ViolationResponse>

    @POST("api/exam/submit")
    suspend fun submitExam(
        @Header("Authorization") bearerToken: String,
        @Body request: SubmitExamRequest
    ): Response<SubmitExamResponse>
}
