package com.example.data.network

import com.example.BuildConfig
import com.example.core.config.AppConfigStore
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

object NetworkModule {

    val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    @Volatile
    private var cachedService: ExambroApiService? = null

    fun getApiService(configStore: AppConfigStore): ExambroApiService {
        val existing = cachedService
        if (existing != null) return existing

        synchronized(this) {
            val doubleCheck = cachedService
            if (doubleCheck != null) return doubleCheck

            val logging = HttpLoggingInterceptor().apply {
                level = if (BuildConfig.DEBUG) {
                    HttpLoggingInterceptor.Level.BASIC
                } else {
                    HttpLoggingInterceptor.Level.NONE
                }
            }

            val okHttpClient = OkHttpClient.Builder()
                .addInterceptor(ExambroHeaderInterceptor(configStore))
                .addInterceptor(logging)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build()

            // Retrofit mewajibkan trailing slash pada baseUrl untuk resolusi path relatif endpoint
            val retrofitBaseUrl = AppConfigStore.SERVER_BASE_URL.trimEnd('/') + "/"

            val retrofit = Retrofit.Builder()
                .baseUrl(retrofitBaseUrl)
                .client(okHttpClient)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()

            val service = retrofit.create(ExambroApiService::class.java)
            cachedService = service
            return service
        }
    }
}
