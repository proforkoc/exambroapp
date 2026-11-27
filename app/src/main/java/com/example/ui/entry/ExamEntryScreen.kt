package com.example.ui.entry

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.security.DeviceIntegrityReport
import com.example.core.security.IntegrityCheckItem
import com.example.data.model.DecodedExamPackage
import com.example.data.model.VerifiedExamSession
import com.example.ui.theme.BrandHeroCyan
import com.example.ui.theme.BrandPrimary
import com.example.ui.theme.BrandPrimaryContainer
import com.example.ui.theme.BrandSecondary
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonDanger
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.HeroSkyEnd
import com.example.ui.theme.HeroSkyMid
import com.example.ui.theme.HeroSkyStart
import com.example.ui.theme.LightBackground
import com.example.ui.theme.LightBorder
import com.example.ui.theme.LightSurface
import com.example.ui.theme.LightSurfaceVariant
import com.example.ui.theme.OnBrandPrimary
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

@Composable
fun ExamEntryScreen(
    viewModel: ExamEntryViewModel,
    onEnterExamRoom: (VerifiedExamSession) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        if (activity != null) {
            viewModel.refreshIntegrity(activity)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (activity != null) {
            viewModel.refreshIntegrity(activity)
        }
    }

    LaunchedEffect(state.qrScanNotification) {
        val message = state.qrScanNotification
        if (!message.isNullOrBlank()) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            snackbarHostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Short
            )
            viewModel.consumeQrScanNotification()
        }
    }

    LaunchedEffect(state.verifiedSession) {
        val verified = state.verifiedSession
        if (verified != null) {
            viewModel.consumeVerifiedSession()
            onEnterExamRoom(verified)
        }
    }

    val report = state.integrityReport

    Scaffold(
        containerColor = LightBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = EmeraldSafe,
                    contentColor = Color.White,
                    shape = MaterialTheme.shapes.medium
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            when {
                report == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = BrandPrimary)
                    }
                }

                !report.isDeviceSecure -> {
                    DeviceIntegrityBlockedContent(
                        report = report,
                        onRecheck = { if (activity != null) viewModel.refreshIntegrity(activity) }
                    )
                }

                else -> {
                    ExamEntryMainContent(
                        state = state,
                        onQrDetected = viewModel::onQrCodeDetected,
                        onResetQr = viewModel::resetQrScanner,
                        onTokenChange = viewModel::updateExamToken,
                        onNisChange = viewModel::updateNis,
                        onPinChange = viewModel::updateSemesterPin,
                        onStartExam = viewModel::startExam
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceIntegrityBlockedContent(
    report: DeviceIntegrityReport,
    onRecheck: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            color = CrimsonContainer,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.5.dp, CrimsonDanger),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("security_blocked_banner")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    color = Color.White,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, CrimsonDanger)
                ) {
                    Icon(
                        imageVector = Icons.Filled.GppBad,
                        contentDescription = null,
                        tint = CrimsonDanger,
                        modifier = Modifier
                            .padding(14.dp)
                            .size(36.dp)
                    )
                }
                Text(
                    text = "Akses Ujian Diblokir",
                    style = MaterialTheme.typography.headlineSmall,
                    color = CrimsonDanger,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Perangkat tidak lulus pemeriksaan keamanan awal ExambroPro. Gunakan HP Android fisik tanpa root dan mode layar penuh tunggal.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = LightSurface),
            border = BorderStroke(1.dp, LightBorder),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Hasil Pemeriksaan Integritas",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary
                )
                HorizontalDivider(color = LightBorder)
                report.checks.forEach { item ->
                    IntegrityStatusRow(item = item)
                }
            }
        }

        Button(
            onClick = onRecheck,
            colors = ButtonDefaults.buttonColors(
                containerColor = BrandPrimary,
                contentColor = OnBrandPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("recheck_integrity_button")
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Periksa Ulang Keamanan Perangkat", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun IntegrityStatusRow(item: IntegrityCheckItem) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (item.passed) Icons.Filled.CheckCircle else Icons.Filled.GppBad,
            contentDescription = null,
            tint = if (item.passed) EmeraldSafe else CrimsonDanger,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.labelLarge,
                color = TextPrimary
            )
            Text(
                text = item.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = if (item.passed) TextSecondary else CrimsonDanger
            )
        }
    }
}

@Composable
private fun ExamEntryMainContent(
    state: ExamEntryUiState,
    onQrDetected: (String) -> Unit,
    onResetQr: () -> Unit,
    onTokenChange: (String) -> Unit,
    onNisChange: (String) -> Unit,
    onPinChange: (String) -> Unit,
    onStartExam: () -> Unit
) {
    var showPin by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header Terang & Status Integritas Lulus (Tanpa Tombol Pengaturan Server)
        HeaderEntryBanner(serverUrl = state.serverUrlDisplay)

        // Bagian A: Pemindai QR Code Kamera (Otomatis isi Token Ujian)
        EmbeddedQrScannerCard(
            qrFeedback = state.qrFeedback,
            onQrDetected = onQrDetected,
            onResetQr = onResetQr
        )

        // Ringkasan Paket Ujian jika QR sudah terdekode
        AnimatedVisibility(visible = state.decodedPackage != null) {
            state.decodedPackage?.let { pkg ->
                DecodedPackageMiniCard(pkg = pkg)
            }
        }

        // Bagian B: Form Masuk Ujian Universal (Token, NIS, PIN Semester)
        Card(
            colors = CardDefaults.cardColors(containerColor = LightSurface),
            border = BorderStroke(1.dp, LightBorder),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Form Masuk Ujian",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary
                )
                Text(
                    text = "Berlaku universal untuk seluruh mata pelajaran. Scan QR untuk mengisi Token Ujian otomatis atau ketik manual.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )

                OutlinedTextField(
                    value = state.examToken,
                    onValueChange = onTokenChange,
                    label = { Text("Token Ujian") },
                    placeholder = { Text("Terisi otomatis dari QR atau isi manual") },
                    leadingIcon = {
                        Icon(Icons.Filled.ConfirmationNumber, contentDescription = null)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_exam_token")
                )

                OutlinedTextField(
                    value = state.nis,
                    onValueChange = onNisChange,
                    label = { Text("NIS Peserta") },
                    placeholder = { Text("Masukkan Nomor Induk Siswa") },
                    leadingIcon = {
                        Icon(Icons.Filled.Badge, contentDescription = null)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_nis")
                )

                OutlinedTextField(
                    value = state.semesterPin,
                    onValueChange = onPinChange,
                    label = { Text("PIN Semester") },
                    placeholder = { Text("Masukkan PIN Semester") },
                    leadingIcon = {
                        Icon(Icons.Filled.Pin, contentDescription = null)
                    },
                    trailingIcon = {
                        IconButton(onClick = { showPin = !showPin }) {
                            Icon(
                                imageVector = if (showPin) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = "Tampilkan atau sembunyikan PIN Semester"
                            )
                        }
                    },
                    visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_semester_pin")
                )

                Surface(
                    color = LightSurfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, LightBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            tint = BrandPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Device ID: ${state.deviceId}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        // Pesan Error Verifikasi / LOCKED_VIOLATION
        AnimatedVisibility(visible = state.verifyErrorMessage != null) {
            Surface(
                color = CrimsonContainer,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, CrimsonDanger),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("verify_error_banner")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (state.isLockedViolation) Icons.Filled.Lock else Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = CrimsonDanger
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (state.isLockedViolation) "Sesi Terkunci (LOCKED_VIOLATION)" else "Verifikasi Gagal",
                            style = MaterialTheme.typography.labelLarge,
                            color = CrimsonDanger,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = state.verifyErrorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                    }
                }
            }
        }

        // Bagian C: Tombol "Mulai Ujian"
        Button(
            onClick = onStartExam,
            enabled = !state.isVerifying,
            colors = ButtonDefaults.buttonColors(
                containerColor = BrandPrimary,
                contentColor = OnBrandPrimary
            ),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .testTag("start_exam_button")
        ) {
            if (state.isVerifying) {
                CircularProgressIndicator(
                    color = OnBrandPrimary,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text("Memverifikasi...", fontWeight = FontWeight.Bold)
            } else {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Mulai Ujian",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun HeaderEntryBanner(serverUrl: String) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.22f)),
        colors = CardDefaults.cardColors(containerColor = HeroSkyMid),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(HeroSkyStart, HeroSkyMid, HeroSkyEnd)
                    )
                )
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawCircle(
                    color = BrandPrimary.copy(alpha = 0.08f),
                    radius = size.height * 0.65f,
                    center = Offset(size.width * 0.92f, size.height * 0.25f)
                )
                drawCircle(
                    color = BrandSecondary.copy(alpha = 0.07f),
                    radius = size.height * 0.42f,
                    center = Offset(size.width * 0.92f, size.height * 0.25f),
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = EmeraldContainer,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, EmeraldSafe.copy(alpha = 0.65f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            tint = EmeraldSafe,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "PERANGKAT AMAN • SIAP UJIAN",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldSafe,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = "ExambroPro",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary
                )
                Text(
                    text = "Portal Ujian: $serverUrl",
                    style = MaterialTheme.typography.labelSmall,
                    color = BrandPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun EmbeddedQrScannerCard(
    qrFeedback: QrScanFeedback,
    onQrDetected: (String) -> Unit,
    onResetQr: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionRequested by remember { mutableStateOf(false) }
    var permissionPermanentlyDenied by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        permissionRequested = true
        if (!granted && activity != null) {
            permissionPermanentlyDenied =
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
        } else {
            permissionPermanentlyDenied = false
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val grantedNow = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        hasCameraPermission = grantedNow
        if (grantedNow) {
            permissionPermanentlyDenied = false
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequested) {
            permissionRequested = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = LightSurface),
        border = BorderStroke(1.dp, LightBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.QrCodeScanner,
                        contentDescription = null,
                        tint = BrandPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Scan QR Paket Ujian",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }

                if (hasCameraPermission) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (qrFeedback !is QrScanFeedback.IdleScanning) {
                            TextButton(
                                onClick = onResetQr,
                                modifier = Modifier.testTag("qr_rescan_button")
                            ) {
                                Text("Scan Ulang")
                            }
                        }
                        IconButton(
                            onClick = {
                                val next = !torchEnabled
                                torchEnabled = next
                                boundCamera?.cameraControl?.enableTorch(next)
                            },
                            modifier = Modifier.testTag("scanner_torch_button")
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Filled.FlashlightOff else Icons.Filled.FlashlightOn,
                                contentDescription = "Lampu flash kamera",
                                tint = BrandPrimary
                            )
                        }
                    }
                }
            }

            if (!hasCameraPermission) {
                Surface(
                    color = LightSurfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, LightBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CameraAlt,
                            contentDescription = null,
                            tint = BrandPrimary,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = if (permissionPermanentlyDenied) {
                                "Izin kamera ditolak permanen. Buka Pengaturan Aplikasi untuk mengaktifkan izin Kamera agar QR dapat dipindai."
                            } else {
                                "Izinkan kamera untuk memindai QR paket ujian dan mengisi Token Ujian secara otomatis."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                                border = BorderStroke(1.dp, BrandPrimary),
                                modifier = Modifier.testTag("grant_camera_permission_button")
                            ) {
                                Text("Aktifkan Kamera QR", color = BrandPrimary)
                            }
                            if (permissionPermanentlyDenied) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.fromParts("package", context.packageName, null)
                                        }
                                        context.startActivity(intent)
                                    },
                                    border = BorderStroke(1.dp, LightBorder),
                                    modifier = Modifier.testTag("open_camera_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = null,
                                        tint = TextPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pengaturan", color = TextPrimary)
                                }
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(14.dp))
                ) {
                    InlineCameraQrPreview(
                        isActive = qrFeedback is QrScanFeedback.IdleScanning,
                        onCameraBound = { boundCamera = it },
                        onQrDetected = onQrDetected
                    )

                    InlineReticleOverlay(
                        isScanning = qrFeedback is QrScanFeedback.IdleScanning
                    )
                }

                when (qrFeedback) {
                    is QrScanFeedback.IdleScanning -> {
                        Text(
                            text = "Arahkan kamera ke QR Code dari Web Guru. Token Ujian akan terisi otomatis.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                    is QrScanFeedback.Decoding -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                color = BrandPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Membaca QR Code & mencocokkan paket ujian...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = BrandPrimary
                            )
                        }
                    }
                    is QrScanFeedback.Validated -> {
                        val pkg = qrFeedback.examPackage
                        Surface(
                            color = EmeraldContainer,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, EmeraldSafe.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("qr_scan_success_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = EmeraldSafe,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (!pkg.examToken.isNullOrBlank()) {
                                        "QR berhasil dipindai! Token Ujian ${pkg.examToken} telah diisi otomatis."
                                    } else {
                                        "QR tervalidasi (${pkg.packageName})."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = EmeraldSafe,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    is QrScanFeedback.Error -> {
                        Surface(
                            color = CrimsonContainer,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, CrimsonDanger),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = qrFeedback.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = CrimsonDanger
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DecodedPackageMiniCard(pkg: DecodedExamPackage) {
    Surface(
        color = BrandPrimaryContainer,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("decoded_package_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = pkg.packageName,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                text = "${pkg.subject} • Kelas ${pkg.className} • Maks ${pkg.maxViolations}x pelanggaran",
                style = MaterialTheme.typography.bodyMedium,
                color = BrandPrimary
            )
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun InlineCameraQrPreview(
    isActive: Boolean,
    onCameraBound: (Camera) -> Unit,
    onQrDetected: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    val currentIsActive by rememberUpdatedState(isActive)
    val currentOnQrDetected by rememberUpdatedState(onQrDetected)
    val currentOnCameraBound by rememberUpdatedState(onCameraBound)

    val barcodeScanner = remember {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        BarcodeScanning.getClient(options)
    }

    DisposableEffect(lifecycleOwner) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            val cameraProvider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@Runnable
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }

            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                val mediaImage = imageProxy.image
                if (mediaImage == null || !currentIsActive) {
                    imageProxy.close()
                    return@setAnalyzer
                }
                val inputImage = InputImage.fromMediaImage(
                    mediaImage,
                    imageProxy.imageInfo.rotationDegrees
                )
                barcodeScanner.process(inputImage)
                    .addOnSuccessListener { barcodes ->
                        val raw = barcodes.firstNotNullOfOrNull { barcode ->
                            barcode.rawValue?.takeIf { it.isNotBlank() }
                                ?: barcode.displayValue?.takeIf { it.isNotBlank() }
                                ?: barcode.url?.url?.takeIf { it.isNotBlank() }
                        }
                        if (!raw.isNullOrBlank()) {
                            currentOnQrDetected(raw)
                        }
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }

            runCatching {
                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalysis
                )
                currentOnCameraBound(camera)
            }
        }
        cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))

        onDispose {
            runCatching { cameraProviderFuture.get().unbindAll() }
            runCatching { barcodeScanner.close() }
            runCatching { analysisExecutor.shutdown() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun InlineReticleOverlay(isScanning: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val boxSize = size.minDimension * 0.72f
        val left = (size.width - boxSize) / 2f
        val top = (size.height - boxSize) / 2f
        val cornerRadius = 16.dp.toPx()

        drawRect(color = Color.Black.copy(alpha = 0.35f))
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(boxSize, boxSize),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            blendMode = BlendMode.Clear
        )

        drawRoundRect(
            color = if (isScanning) BrandHeroCyan else EmeraldSafe,
            topLeft = Offset(left, top),
            size = Size(boxSize, boxSize),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
