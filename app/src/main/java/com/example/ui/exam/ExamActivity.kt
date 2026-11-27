package com.example.ui.exam

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.data.model.VerifiedExamSession
import com.example.ui.theme.ExambroProTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * RUANG UJIAN TERKUNCI (ExamActivity):
 * - FLAG_SECURE: Anti-screenshot, anti-screen recording, menyembunyikan pratinjau di Recent Apps.
 * - Immersive Fullscreen: Menyembunyikan status bar & navigation bar.
 * - Lock Task Mode (Screen Pinning): Memanggil startLockTask() & memantau jika siswa melepas pin.
 * - Blokir tombol Back fisik/gestur via onBackPressedDispatcher.
 * - Deteksi pelanggaran real-time pada onWindowFocusChanged, onPause, onStop, dan multi-window.
 */
class ExamActivity : ComponentActivity() {

    private val viewModel: ExamViewModel by viewModels()
    private var wasLockTaskObserved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // KEAMANAN 1: Anti-screenshot, anti-screen recording, dan sembunyikan konten di Recent Apps
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        enableEdgeToEdge()
        applyImmersiveFullscreen()

        // Inisialisasi sesi ujian dari Intent
        viewModel.initializeSession(
            packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty(),
            studentName = intent.getStringExtra(EXTRA_STUDENT_NAME).orEmpty(),
            nis = intent.getStringExtra(EXTRA_NIS).orEmpty(),
            className = intent.getStringExtra(EXTRA_CLASS_NAME).orEmpty(),
            examUrl = intent.getStringExtra(EXTRA_EXAM_URL).orEmpty(),
            initialViolationCount = intent.getIntExtra(EXTRA_VIOLATION_COUNT, 0),
            maxViolations = intent.getIntExtra(EXTRA_MAX_VIOLATIONS, 3),
            initialLocked = intent.getBooleanExtra(EXTRA_INITIAL_LOCKED, false),
            supervisorPinFromServer = intent.getStringExtra(EXTRA_SUPERVISOR_PIN)
        )

        // KEAMANAN 2: Blokir total tombol Back fisik maupun gestur sistem
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    Toast.makeText(
                        this@ExamActivity,
                        "Tombol Kembali dinonaktifkan selama ujian berlangsung.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )

        // KEAMANAN 3: Jalankan Lock Task Mode & pantau pelepasan Lock Task secara real-time
        startLockTaskSafely()
        startLockTaskMonitorLoop()

        setContent {
            ExambroProTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(state.isLegitimateExit) {
                    if (state.isLegitimateExit) {
                        stopLockTaskSafely()
                        state.exitMessage?.let { msg ->
                            Toast.makeText(this@ExamActivity, msg, Toast.LENGTH_LONG).show()
                        }
                        navigateBackToHome()
                    }
                }

                ExamScreen(
                    state = state,
                    onOpenSupervisorDialog = { viewModel.openSupervisorDialog() },
                    onDismissSupervisorDialog = { viewModel.dismissSupervisorDialog() },
                    onVerifySupervisorPin = { pin -> viewModel.verifySupervisorExitPin(pin) },
                    onCheckUnlockStatus = {
                        viewModel.checkUnlockStatus(
                            onUnlocked = {
                                applyImmersiveFullscreen()
                                startLockTaskSafely()
                            }
                        )
                    },
                    onDismissWarning = { viewModel.dismissWarningBanner() },
                    onBridgeSubmitted = { payload ->
                        viewModel.handleExamSubmittedFromBridge(payload)
                    },
                    onBridgeViolation = { reason ->
                        viewModel.recordViolation("WEB_PROCTOR_VIOLATION", reason)
                    },
                    onBlockedNavigation = { reason ->
                        Toast.makeText(this@ExamActivity, reason, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveFullscreen()
        val state = viewModel.uiState.value
        if (!state.isLegitimateExit) {
            viewModel.flushPendingViolationsIfAny()
            if (isInMultiWindowMode || isInPictureInPictureMode) {
                viewModel.recordViolation(
                    type = "SPLIT_SCREEN",
                    reason = "Mode Multi-Window / Split-Screen terdeteksi saat ujian."
                )
            }
            checkLockTaskIntegrity()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveFullscreen()
        } else {
            val state = viewModel.uiState.value
            // Abaikan kehilangan fokus sesaat ketika Dialog PIN Pengawas terbuka atau saat keluar sah
            if (!state.isLegitimateExit && !state.showSupervisorDialog && !isFinishing) {
                viewModel.recordViolation(
                    type = "WINDOW_FOCUS_LOST",
                    reason = "Jendela ujian kehilangan fokus (kemungkinan membuka panel notifikasi/aplikasi lain)."
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        val state = viewModel.uiState.value
        if (!state.isLegitimateExit && !state.showSupervisorDialog && !isFinishing) {
            viewModel.recordViolation(
                type = "APP_PAUSED",
                reason = "Percobaan menjeda atau berpindah dari aplikasi ujian terdeteksi."
            )
        }
    }

    override fun onStop() {
        super.onStop()
        val state = viewModel.uiState.value
        if (!state.isLegitimateExit && !isFinishing) {
            viewModel.recordViolation(
                type = "APP_STOPPED",
                reason = "Aplikasi ujian keluar ke latar belakang (onStop)."
            )
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        if (isInMultiWindowMode && !viewModel.uiState.value.isLegitimateExit) {
            viewModel.recordViolation(
                type = "SPLIT_SCREEN",
                reason = "Siswa mencoba mengaktifkan Split-Screen saat ujian."
            )
        }
    }

    private fun applyImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun startLockTaskSafely() {
        runCatching {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
                startLockTask()
            }
            if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                wasLockTaskObserved = true
                viewModel.updateLockTaskStatus(true)
            }
        }
    }

    private fun stopLockTaskSafely() {
        runCatching {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                stopLockTask()
            }
        }
        wasLockTaskObserved = false
        viewModel.updateLockTaskStatus(false)
    }

    private fun checkLockTaskIntegrity() {
        val state = viewModel.uiState.value
        if (state.isLegitimateExit) return
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val lockState = am.lockTaskModeState
        val isActive = lockState != ActivityManager.LOCK_TASK_MODE_NONE
        viewModel.updateLockTaskStatus(isActive)

        if (isActive) {
            wasLockTaskObserved = true
        } else if (wasLockTaskObserved) {
            // Siswa melepas Lock Task Mode / Screen Pinning saat ujian masih berjalan
            wasLockTaskObserved = false
            viewModel.recordViolation(
                type = "LOCK_TASK_EXITED",
                reason = "Lock Task Mode / Screen Pinning dilepas saat sesi ujian masih aktif."
            )
            startLockTaskSafely()
        }
    }

    private fun startLockTaskMonitorLoop() {
        lifecycleScope.launch {
            delay(2000L)
            while (isActive && !viewModel.uiState.value.isLegitimateExit) {
                checkLockTaskIntegrity()
                delay(1500L)
            }
        }
    }

    private fun navigateBackToHome() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }

    companion object {
        private const val EXTRA_PACKAGE_NAME = "extra_package_name"
        private const val EXTRA_STUDENT_NAME = "extra_student_name"
        private const val EXTRA_NIS = "extra_nis"
        private const val EXTRA_CLASS_NAME = "extra_class_name"
        private const val EXTRA_EXAM_URL = "extra_exam_url"
        private const val EXTRA_VIOLATION_COUNT = "extra_violation_count"
        private const val EXTRA_MAX_VIOLATIONS = "extra_max_violations"
        private const val EXTRA_INITIAL_LOCKED = "extra_initial_locked"
        private const val EXTRA_SUPERVISOR_PIN = "extra_supervisor_pin"

        fun createIntent(context: Context, session: VerifiedExamSession): Intent {
            return Intent(context, ExamActivity::class.java).apply {
                putExtra(EXTRA_PACKAGE_NAME, session.packageName)
                putExtra(EXTRA_STUDENT_NAME, session.studentName)
                putExtra(EXTRA_NIS, session.nis)
                putExtra(EXTRA_CLASS_NAME, session.className)
                putExtra(EXTRA_EXAM_URL, session.examUrl)
                putExtra(EXTRA_VIOLATION_COUNT, session.violationCount)
                putExtra(EXTRA_MAX_VIOLATIONS, session.maxViolations)
                putExtra(
                    EXTRA_INITIAL_LOCKED,
                    session.status.equals("LOCKED_VIOLATION", ignoreCase = true)
                )
                putExtra(EXTRA_SUPERVISOR_PIN, session.supervisorPinOverride)
            }
        }
    }
}
