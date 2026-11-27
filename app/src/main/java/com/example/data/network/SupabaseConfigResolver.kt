package com.example.data.network

import android.util.Base64
import com.example.BuildConfig
import com.example.core.config.AppConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class WebSupabaseConfig(
    val supabaseUrl: String,
    val supabaseAnonKey: String,
    val studentRouteHint: String? = null
)

/**
 * Mengambil konfigurasi publik Supabase (URL & Anon Key) serta petunjuk rute siswa
 * dari BuildConfig (Secrets) atau langsung dari bundel web publik https://proforkoc.github.io/exambro.
 */
object SupabaseConfigResolver {

    private val mutex = Mutex()

    @Volatile
    private var cachedConfig: WebSupabaseConfig? = null

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun resolve(): WebSupabaseConfig? = withContext(Dispatchers.IO) {
        val envUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
        val envKey = BuildConfig.SUPABASE_ANON_KEY.trim()
        if (envUrl.startsWith("https://", ignoreCase = true) && envKey.isNotEmpty()) {
            val fromEnv = WebSupabaseConfig(
                supabaseUrl = envUrl,
                supabaseAnonKey = envKey,
                studentRouteHint = cachedConfig?.studentRouteHint
            )
            cachedConfig = fromEnv
            return@withContext fromEnv
        }

        cachedConfig?.let { return@withContext it }

        mutex.withLock {
            cachedConfig?.let { return@withLock it }
            val discovered = discoverFromWebPortal()
            if (discovered != null) {
                cachedConfig = discovered
            }
            discovered
        }
    }

    private fun discoverFromWebPortal(): WebSupabaseConfig? {
        val portalRoot = AppConfigStore.SERVER_BASE_URL.trimEnd('/') + "/"
        val html = fetchText(portalRoot) ?: return null

        val combinedTexts = mutableListOf(html)

        // Cari skrip JS bundel utama & modulepreload di halaman web (maksimal 8 berkas same-origin)
        val scriptRegex = Regex("""<script[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val moduleLinkRegex = Regex("""<link[^>]+href=["']([^"']+\.js(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE)
        val scriptUrls = (scriptRegex.findAll(html).map { it.groupValues[1] } +
            moduleLinkRegex.findAll(html).map { it.groupValues[1] })
            .filter { src -> !src.startsWith("http") || src.contains("proforkoc.github.io") }
            .distinct()
            .take(8)
            .toList()

        for (src in scriptUrls) {
            val resolvedSrc = resolveScriptUrl(portalRoot, src)
            fetchText(resolvedSrc)?.let { combinedTexts.add(it) }
        }

        val allContent = combinedTexts.joinToString("\n")
        val supabaseUrl = extractSupabaseUrl(allContent) ?: return null
        val supabaseAnonKey = extractSupabaseAnonJwt(allContent) ?: return null
        val routeHint = detectStudentRouteHint(allContent)

        return WebSupabaseConfig(
            supabaseUrl = supabaseUrl,
            supabaseAnonKey = supabaseAnonKey,
            studentRouteHint = routeHint
        )
    }

    private fun fetchText(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header(ExambroHeaderInterceptor.HEADER_CLIENT, BuildConfig.EXAMBRO_CLIENT_VERSION)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }

    private fun resolveScriptUrl(baseWithSlash: String, src: String): String {
        return when {
            src.startsWith("http://", ignoreCase = true) ||
                src.startsWith("https://", ignoreCase = true) -> src
            src.startsWith("/") -> "https://proforkoc.github.io$src"
            else -> "$baseWithSlash${src.removePrefix("./")}"
        }
    }

    private fun extractSupabaseUrl(content: String): String? {
        val urlRegex = Regex("""https://[a-zA-Z0-9-]+\.supabase\.co""")
        return urlRegex.find(content)?.value?.trimEnd('/')
    }

    private fun extractSupabaseAnonJwt(content: String): String? {
        val jwtRegex = Regex("""eyJ[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{15,}""")
        for (match in jwtRegex.findAll(content)) {
            val candidate = match.value
            if (isSupabaseAnonJwt(candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun isSupabaseAnonJwt(jwt: String): Boolean {
        return runCatching {
            val parts = jwt.split(".")
            if (parts.size != 3) return false
            val payloadBytes = Base64.decode(
                parts[1],
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            val json = JSONObject(String(payloadBytes, StandardCharsets.UTF_8))
            val role = json.optString("role")
            val iss = json.optString("iss")
            role == "anon" || iss.contains("supabase", ignoreCase = true)
        }.getOrDefault(false)
    }

    private fun detectStudentRouteHint(content: String): String? {
        return when {
            content.contains("#/student", ignoreCase = true) -> "#/student"
            content.contains("#/ujian", ignoreCase = true) -> "#/ujian"
            content.contains("#/exam", ignoreCase = true) -> "#/exam"
            content.contains("#/siswa", ignoreCase = true) -> "#/siswa"
            else -> null
        }
    }
}
