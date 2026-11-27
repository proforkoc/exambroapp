package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.core.config.AppConfigStore
import com.example.data.model.DecodeQrRequest
import com.example.data.model.VerifyRequest
import com.example.data.network.NetworkModule
import com.example.data.network.SupabaseExamService
import com.example.data.repository.ExamRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("ExambroPro", appName)
    }

    @Test
    fun `server base url is permanently hardcoded without trailing slash`() {
        assertEquals("https://proforkoc.github.io/exambro", AppConfigStore.SERVER_BASE_URL)
        assertEquals("https://proforkoc.github.io/exambro", BuildConfig.SERVER_BASE_URL)
    }

    @Test
    fun `resolveExamUrl locks exam url to hardcoded server`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ExamRepository(context)
        assertEquals("https://proforkoc.github.io/exambro", repo.resolveExamUrl(null))
        assertEquals("https://proforkoc.github.io/exambro", repo.resolveExamUrl("https://evil.example.com/phish"))
        assertEquals("https://proforkoc.github.io/exambro/sesi", repo.resolveExamUrl("/sesi"))
    }

    @Test
    fun `extractLocalPackageFromQr parses token from plain text, JSON, Base64, key-value, URL query, hash fragment, and path`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ExamRepository(context)

        assertEquals("MTK8B2", repo.extractLocalPackageFromQr("MTK8B2")?.examToken)
        assertEquals("MTK8A1", repo.extractLocalPackageFromQr("TOKEN: mtk8a1")?.examToken)
        assertEquals(
            "MTK8B2",
            repo.extractLocalPackageFromQr("""{"exam_token":"mtk8b2","package_name":"Matematika"}""")?.examToken
        )
        val b64 = Base64.encodeToString(
            """{"data":{"token":"IPA9C3","package_name":"IPA Terpadu"}}""".toByteArray(StandardCharsets.UTF_8),
            Base64.NO_WRAP
        )
        assertEquals("IPA9C3", repo.extractLocalPackageFromQr(b64)?.examToken)
        assertEquals(
            "MTK8B2",
            repo.extractLocalPackageFromQr("https://proforkoc.github.io/exambro/?token=MTK8B2")?.examToken
        )
        assertEquals(
            "MTK8B2",
            repo.extractLocalPackageFromQr("https://proforkoc.github.io/exambro/#/student?token=mtk8b2")?.examToken
        )
        assertEquals(
            "FIS7D4",
            repo.extractLocalPackageFromQr("https://proforkoc.github.io/exambro/exam/fis7d4")?.examToken
        )
    }

    @Test
    fun `buildStudentExamUrl includes student mode params and avoids bare teacher login root`() {
        val service = SupabaseExamService()
        val url = service.buildStudentExamUrl(
            explicitUrl = null,
            routeHint = "#/student",
            examToken = "MTK8A1",
            nis = "20260801",
            semesterPin = "123456",
            sessionToken = "SB-DEV-123",
            deviceId = "dev-xyz"
        )
        assertTrue(url.startsWith("https://proforkoc.github.io/exambro/"))
        assertTrue(url.contains("mode=student"))
        assertTrue(url.contains("role=student"))
        assertTrue(url.contains("view=exam"))
        assertTrue(url.contains("token=MTK8A1"))
        assertTrue(url.contains("nis=20260801"))
        assertTrue(url.contains("device_id=dev-xyz"))
        assertTrue(url.contains("#/student"))
        assertFalse(url == "https://proforkoc.github.io/exambro")
        assertFalse(url == "https://proforkoc.github.io/exambro/")
    }

    @Test
    fun `moshi serializes decode qr and verify requests with snake case`() {
        val decodeAdapter = NetworkModule.moshi.adapter(DecodeQrRequest::class.java)
        val decodeJson = decodeAdapter.toJson(DecodeQrRequest("AES_GCM_PAYLOAD_RAW"))
        assertTrue(decodeJson.contains("\"qr_payload\":\"AES_GCM_PAYLOAD_RAW\""))

        val verifyAdapter = NetworkModule.moshi.adapter(VerifyRequest::class.java)
        val verifyJson = verifyAdapter.toJson(
            VerifyRequest(
                examToken = "MTK8A1",
                nis = "20260801",
                semesterPin = "123456",
                deviceId = "dev-123",
                packageId = "pkg-1"
            )
        )
        assertTrue(verifyJson.contains("\"exam_token\":\"MTK8A1\""))
        assertTrue(verifyJson.contains("\"semester_pin\":\"123456\""))
        assertTrue(verifyJson.contains("\"device_id\":\"dev-123\""))
    }
}
