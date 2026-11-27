package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.config.AppConfigStore
import com.example.data.model.DecodeQrRequest
import com.example.data.model.VerifyRequest
import com.example.data.network.NetworkModule
import com.example.data.repository.ExamRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
    fun `extractLocalPackageFromQr parses token from plain text, JSON, and URL`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ExamRepository(context)

        assertEquals("MTK8B2", repo.extractLocalPackageFromQr("MTK8B2")?.examToken)
        assertEquals(
            "MTK8B2",
            repo.extractLocalPackageFromQr("""{"exam_token":"mtk8b2","package_name":"Matematika"}""")?.examToken
        )
        assertEquals(
            "MTK8B2",
            repo.extractLocalPackageFromQr("https://proforkoc.github.io/exambro/?token=MTK8B2")?.examToken
        )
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
