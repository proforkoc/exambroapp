package com.example.ui.exam

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ActionMode
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.BuildConfig
import com.example.data.network.ExambroHeaderInterceptor
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.BrandPrimary
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonDanger
import com.example.ui.theme.CrimsonDark
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.LightBackground
import com.example.ui.theme.LightBorder
import com.example.ui.theme.LightSurface
import com.example.ui.theme.LightSurfaceVariant
import com.example.ui.theme.OnBrandPrimary
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

import org.json.JSONObject

/**
 * Bridge JavaScript resmi bernama "AndroidExamBridge" untuk menerima notifikasi
 * penyelesaian ujian maupun pelaporan pelanggaran dari halaman web ExamFlow Pro,
 * sekaligus menyediakan info sesi siswa terverifikasi bagi portal ujian.
 */
class AndroidExamBridge(
    private val sessionJson: String,
    private val onSubmitted: (String?) -> Unit,
    private val onJsViolation: (String) -> Unit
) {
    @JavascriptInterface
    fun onExamSubmitted(payload: String?) {
        onSubmitted(payload)
    }

    @JavascriptInterface
    fun onExamCompleted() {
        onSubmitted(null)
    }

    @JavascriptInterface
    fun reportViolation(reason: String?) {
        onJsViolation(reason?.takeIf { it.isNotBlank() } ?: "Pelanggaran terdeteksi oleh halaman web ujian")
    }

    @JavascriptInterface
    fun getClientVersion(): String = BuildConfig.EXAMBRO_CLIENT_VERSION

    @JavascriptInterface
    fun getSessionJson(): String = sessionJson
}

@Composable
fun ExamScreen(
    state: ExamUiState,
    onOpenSupervisorDialog: () -> Unit,
    onDismissSupervisorDialog: () -> Unit,
    onVerifySupervisorPin: (String) -> Unit,
    onCheckUnlockStatus: () -> Unit,
    onDismissWarning: () -> Unit,
    onBridgeSubmitted: (String?) -> Unit,
    onBridgeViolation: (String) -> Unit,
    onBlockedNavigation: (String) -> Unit
) {
    var pageProgress by remember { mutableIntStateOf(0) }
    var isPageLoading by remember { mutableStateOf(true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LightBackground)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Proctoring HUD Bar
            ExamHudBar(
                state = state,
                onOpenSupervisorDialog = onOpenSupervisorDialog
            )

            if (isPageLoading && !state.isLockedViolation) {
                LinearProgressIndicator(
                    progress = { (pageProgress / 100f).coerceIn(0.05f, 1f) },
                    color = BrandPrimary,
                    trackColor = LightSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Hardened WebView (disembunyikan saat sesi LOCKED_VIOLATION)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (!state.isLockedViolation) {
                    HardenedExamWebView(
                        examUrl = state.examUrl,
                        sessionToken = state.sessionToken,
                        examToken = state.examToken,
                        nis = state.nis,
                        deviceId = state.deviceId,
                        clientKey = state.clientKey,
                        allowedHost = state.allowedHost,
                        onProgressChanged = { progress ->
                            pageProgress = progress
                            isPageLoading = progress < 100
                        },
                        onBridgeSubmitted = onBridgeSubmitted,
                        onBridgeViolation = onBridgeViolation,
                        onBlockedNavigation = onBlockedNavigation
                    )
                }

                // Layar Kunci Pelanggaran Penuh (LOCKED_VIOLATION)
                if (state.isLockedViolation) {
                    ViolationLockOverlay(
                        state = state,
                        onCheckUnlockStatus = onCheckUnlockStatus,
                        onOpenSupervisorDialog = onOpenSupervisorDialog
                    )
                }
            }
        }

        // Overlay Peringatan Merah Real-Time saat terjadi pelanggaran (sebelum batas kunci penuh)
        AnimatedVisibility(
            visible = state.activeWarning != null && !state.isLockedViolation,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 60.dp, start = 16.dp, end = 16.dp)
        ) {
            state.activeWarning?.let { warning ->
                RedViolationWarningOverlay(
                    warning = warning,
                    onDismiss = onDismissWarning
                )
            }
        }
    }

    if (state.showSupervisorDialog) {
        SupervisorExitDialog(
            errorMessage = state.supervisorPinError,
            onDismiss = onDismissSupervisorDialog,
            onConfirmPin = onVerifySupervisorPin
        )
    }
}

@Composable
private fun ExamHudBar(
    state: ExamUiState,
    onOpenSupervisorDialog: () -> Unit
) {
    Surface(
        color = LightSurface,
        border = BorderStroke(1.dp, LightBorder),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.Security,
                    contentDescription = null,
                    tint = if (state.isLockTaskActive) EmeraldSafe else AmberWarn,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.packageName,
                        style = MaterialTheme.typography.labelLarge,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${state.studentName} • NIS ${state.nis}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = if (state.violationCount > 0) CrimsonContainer else LightSurfaceVariant,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(
                        1.dp,
                        if (state.violationCount > 0) CrimsonDanger else LightBorder
                    )
                ) {
                    Text(
                        text = "Pelanggaran ${state.violationCount}/${state.maxViolations}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.violationCount > 0) CrimsonDanger else TextSecondary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                IconButton(
                    onClick = onOpenSupervisorDialog,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("exam_supervisor_exit_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.AdminPanelSettings,
                        contentDescription = "Kontrol keluar pengawas",
                        tint = BrandPrimary
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HardenedExamWebView(
    examUrl: String,
    sessionToken: String,
    examToken: String,
    nis: String,
    deviceId: String,
    clientKey: String,
    allowedHost: String,
    onProgressChanged: (Int) -> Unit,
    onBridgeSubmitted: (String?) -> Unit,
    onBridgeViolation: (String) -> Unit,
    onBlockedNavigation: (String) -> Unit
) {
    val authHeaders = remember(sessionToken, clientKey) {
        buildMap {
            put(ExambroHeaderInterceptor.HEADER_CLIENT, BuildConfig.EXAMBRO_CLIENT_VERSION)
            if (sessionToken.isNotBlank()) {
                put("Authorization", "Bearer $sessionToken")
            }
            if (clientKey.isNotBlank()) {
                put(ExambroHeaderInterceptor.HEADER_KEY, clientKey)
            }
        }
    }

    val sessionJson = remember(sessionToken, examToken, nis, deviceId) {
        JSONObject().apply {
            put("mode", "student")
            put("role", "student")
            put("view", "exam")
            put("token", examToken)
            put("nis", nis)
            put("device_id", deviceId)
            put("session_token", sessionToken)
            put("client", BuildConfig.EXAMBRO_CLIENT_VERSION)
        }.toString()
    }

    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .testTag("exam_webview"),
        factory = { context ->
            // KEAMANAN WEBVIEW: Nonaktifkan debugging WebContents secara permanen
            WebView.setWebContentsDebuggingEnabled(false)

            object : WebView(context) {
                // Blokir ActionMode seleksi teks (Copy / Paste / Share / Web Search)
                override fun startActionMode(callback: ActionMode.Callback?): ActionMode? = null
                override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? = null
            }.apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                // Blokir long-press, seleksi teks, dan copy-paste
                isLongClickable = false
                isHapticFeedbackEnabled = false
                setOnLongClickListener { true }

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    // KEAMANAN: Blokir akses file/content lokal dan skema berbahaya
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = "${settings.userAgentString} ${BuildConfig.EXAMBRO_CLIENT_VERSION}"
                }

                // Daftarkan @JavascriptInterface AndroidExamBridge
                addJavascriptInterface(
                    AndroidExamBridge(
                        sessionJson = sessionJson,
                        onSubmitted = { payload -> post { onBridgeSubmitted(payload) } },
                        onJsViolation = { reason -> post { onBridgeViolation(reason) } }
                    ),
                    "AndroidExamBridge"
                )

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgressChanged(newProgress)
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val targetUri = request?.url ?: return true
                        val scheme = targetUri.scheme?.lowercase() ?: ""
                        val targetHost = targetUri.host?.lowercase() ?: ""

                        val isHttp = scheme == "http" || scheme == "https"
                        val hostAllowed = allowedHost.isBlank() ||
                            targetHost == allowedHost.lowercase() ||
                            targetHost.endsWith(".${allowedHost.lowercase()}")

                        if (!isHttp || !hostAllowed) {
                            onBlockedNavigation("Navigasi ke luar domain ujian diblokir ($targetHost)")
                            return true
                        }

                        if (request.isForMainFrame) {
                            view?.loadUrl(targetUri.toString(), authHeaders)
                            return true
                        }
                        return false
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        onProgressChanged(15)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        onProgressChanged(100)
                        val escapedToken = JSONObject.quote(examToken)
                        val escapedNis = JSONObject.quote(nis)
                        val escapedDevice = JSONObject.quote(deviceId)
                        val escapedClient = JSONObject.quote(BuildConfig.EXAMBRO_CLIENT_VERSION)
                        // Nonaktifkan seleksi teks & context menu, sekaligus tanam konteks sesi siswa
                        view?.evaluateJavascript(
                            """
                            (function() {
                              try {
                                window.__EXAMBRO_STUDENT__ = {
                                  mode: 'student',
                                  role: 'student',
                                  token: $escapedToken,
                                  nis: $escapedNis,
                                  device_id: $escapedDevice,
                                  client: $escapedClient
                                };
                                sessionStorage.setItem('exambro_mode', 'student');
                                sessionStorage.setItem('exambro_token', $escapedToken);
                                sessionStorage.setItem('exambro_nis', $escapedNis);
                                sessionStorage.setItem('exambro_device_id', $escapedDevice);
                                sessionStorage.setItem('exambro_client', $escapedClient);
                              } catch (e) {}
                              var style = document.createElement('style');
                              style.innerHTML = '* { -webkit-user-select: none !important; user-select: none !important; -webkit-touch-callout: none !important; } input, textarea { -webkit-user-select: text !important; user-select: text !important; }';
                              document.head && document.head.appendChild(style);
                              document.addEventListener('contextmenu', function(e) { e.preventDefault(); });
                            })();
                            """.trimIndent(),
                            null
                        )
                    }
                }

                loadUrl(examUrl, authHeaders)
            }
        }
    )
}

@Composable
private fun RedViolationWarningOverlay(
    warning: ViolationWarningBanner,
    onDismiss: () -> Unit
) {
    Surface(
        color = CrimsonDanger,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(2.dp, CrimsonDark),
        shadowElevation = 12.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("red_violation_warning_overlay")
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(32.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PERINGATAN PELANGGARAN (${warning.count}/${warning.maxViolations})",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = warning.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.92f)
                )
            }
            TextButton(onClick = onDismiss) {
                Text("Tutup", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ViolationLockOverlay(
    state: ExamUiState,
    onCheckUnlockStatus: () -> Unit,
    onOpenSupervisorDialog: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LightBackground)
            .padding(24.dp)
            .testTag("violation_lock_screen"),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = LightSurface),
            border = BorderStroke(2.dp, CrimsonDanger),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    color = CrimsonContainer,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, CrimsonDanger)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = "Ujian terkunci karena pelanggaran",
                        tint = CrimsonDanger,
                        modifier = Modifier
                            .padding(18.dp)
                            .size(42.dp)
                    )
                }

                Text(
                    text = "UJIAN DIKUNCI (LOCKED_VIOLATION)",
                    style = MaterialTheme.typography.headlineSmall,
                    color = CrimsonDanger,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = state.lockReason.ifBlank {
                        "Sistem mendeteksi pelanggaran berulang. Anda tidak dapat melanjutkan ujian sampai guru membuka kunci sesi Anda."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )

                Surface(
                    color = LightSurfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, LightBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Peserta: ${state.studentName} (${state.nis})",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextPrimary
                        )
                        Text(
                            text = "Total Pelanggaran: ${state.violationCount} / ${state.maxViolations}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CrimsonDanger
                        )
                        if (state.pendingQueueCount > 0) {
                            Text(
                                text = "Antrean sinkronisasi pelanggaran: ${state.pendingQueueCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberWarn
                            )
                        }
                    }
                }

                if (!state.unlockCheckMessage.isNullOrBlank()) {
                    Text(
                        text = state.unlockCheckMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AmberWarn,
                        textAlign = TextAlign.Center
                    )
                }

                Button(
                    onClick = onCheckUnlockStatus,
                    enabled = !state.isCheckingUnlock,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandPrimary,
                        contentColor = OnBrandPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("check_unlock_status_button")
                ) {
                    if (state.isCheckingUnlock) {
                        CircularProgressIndicator(
                            color = OnBrandPrimary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Memeriksa Status...")
                    } else {
                        Icon(Icons.Filled.LockOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Cek Status Buka Kunci", fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = onOpenSupervisorDialog,
                    border = BorderStroke(1.dp, LightBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("locked_supervisor_exit_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.AdminPanelSettings,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Keluar Khusus Pengawas", color = TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun SupervisorExitDialog(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirmPin: (String) -> Unit
) {
    var pinInput by remember { mutableStateOf("") }
    var showPin by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LightSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AdminPanelSettings,
                    contentDescription = null,
                    tint = BrandPrimary
                )
                Text("Kontrol Keluar Pengawas", style = MaterialTheme.typography.titleLarge)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Masukkan PIN Pengawas untuk melepas Lock Task Mode dan keluar dari ruang ujian.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { if (it.length <= 12) pinInput = it },
                    label = { Text("PIN Pengawas") },
                    singleLine = true,
                    visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    trailingIcon = {
                        IconButton(onClick = { showPin = !showPin }) {
                            Icon(
                                imageVector = if (showPin) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = "Tampilkan atau sembunyikan PIN"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("supervisor_exit_pin_input")
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CrimsonDanger
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmPin(pinInput) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandPrimary,
                    contentColor = OnBrandPrimary
                ),
                modifier = Modifier.testTag("supervisor_exit_confirm_button")
            ) {
                Text("Lepas Kunci & Keluar")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("supervisor_exit_cancel_button")
            ) {
                Text("Batal", color = TextSecondary)
            }
        }
    )
}
