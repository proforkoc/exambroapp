package com.example.data.network

import com.example.BuildConfig
import com.example.core.config.AppConfigStore
import okhttp3.Interceptor
import okhttp3.Response

/**
 * KEAMANAN HEADER KLIEN:
 * Menyisipkan header wajib `X-Exambro-Client: ExambroPro-Android-v1` pada seluruh request API
 * serta header opsional `X-Exambro-Key: <clientKey>` apabila dikonfigurasi oleh sekolah/admin.
 */
class ExambroHeaderInterceptor(
    private val configStore: AppConfigStore
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val builder = original.newBuilder()
            .header(HEADER_CLIENT, BuildConfig.EXAMBRO_CLIENT_VERSION)
            .header("Accept", "application/json")

        val clientKey = configStore.getClientKey()
        if (clientKey.isNotBlank()) {
            builder.header(HEADER_KEY, clientKey)
        }

        return chain.proceed(builder.build())
    }

    companion object {
        const val HEADER_CLIENT = "X-Exambro-Client"
        const val HEADER_KEY = "X-Exambro-Key"
    }
}
