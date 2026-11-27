package com.example.ui.exam

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.config.AppConfigStore
import com.example.core.security.ToneAlertPlayer
import com.example.data.model.ApiResult
import com.example.data.repository.ExamRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ViolationWarningBanner(
    val count: Int,
    val maxViolations: Int,
    val reason: String,
    val timestamp: Long
)

data class ExamUiState(
    val packageName: String = "Ujian Sekolah",
    val studentName: String = "Peserta Ujian",
    val nis: String = "-",
    val examToken: String = "",
    val className: String = "-",
    val examUrl: String = "",
    val sessionToken: String = "",
    val deviceId: String = "",
    val clientKey: String = "",
    val allowedHost: String = "",
    val violationCount: Int = 0,
    val maxViolations: Int = 3,
    val pendingQueueCount: Int = 0,
    val isLockedViolation: Boolean = false,
    val lockReason: String = "",
    val activeWarning: ViolationWarningBanner? = null,
    val isCheckingUnlock: Boolean = false,
    val unlockCheckMessage: String? = null,
    val isLockTaskActive: Boolean = false,
    val showSupervisorDialog: Boolean = false,
    val supervisorPinError: String? = null,
    val isLegitimateExit: Boolean = false,
    val exitMessage: String? = null
)

class ExamViewModel(application: Application) : AndroidViewModel(application) {

    private val configStore = AppConfigStore(application)
    private val repository = ExamRepository(application, configStore)

    private var supervisorPinOverride: String? = null
    private var lastViolationTimestampMs: Long = 0L

    private val _uiState = MutableStateFlow(ExamUiState())
    val uiState: StateFlow<ExamUiState> = _uiState.asStateFlow()

    fun initializeSession(
        packageName: String,
        studentName: String,
        nis: String,
        className: String,
        examUrl: String,
        initialViolationCount: Int,
        maxViolations: Int,
        initialLocked: Boolean,
        supervisorPinFromServer: String?
    ) {
        val token = configStore.getSessionToken()
        val clientKey = configStore.getClientKey()
        val activeExamToken = configStore.getActiveExamToken()
        val deviceId = repository.getDeviceId()
        val resolvedUrl = repository.resolveExamUrl(examUrl.ifBlank { configStore.getActiveExamUrl() })
        val host = runCatching { android.net.Uri.parse(resolvedUrl).host.orEmpty() }.getOrDefault("")
        supervisorPinOverride = supervisorPinFromServer?.takeIf { it.isNotBlank() }

        _uiState.update {
            it.copy(
                packageName = packageName.ifBlank { "Ruang Ujian ExambroPro" },
                studentName = studentName.ifBlank { "Peserta Ujian" },
                nis = nis.ifBlank { "-" },
                examToken = activeExamToken,
                className = className.ifBlank { "-" },
                examUrl = resolvedUrl,
                sessionToken = token,
                deviceId = deviceId,
                clientKey = clientKey,
                allowedHost = host,
                violationCount = initialViolationCount,
                maxViolations = maxViolations.coerceAtLeast(1),
                isLockedViolation = initialLocked,
                lockReason = if (initialLocked) {
                    "Sesi berstatus LOCKED_VIOLATION dari server."
                } else {
                    ""
                }
            )
        }
        refreshPendingQueueCount()
    }

    fun updateLockTaskStatus(isActive: Boolean) {
        _uiState.update { it.copy(isLockTaskActive = isActive) }
    }

    /**
     * KEAMANAN DETEKSI PELANGGARAN REAL-TIME:
     * Mencatat pelanggaran saat kehilangan fokus, onPause/onStop, atau keluar dari Lock Task Mode.
     * Debounce 1500ms mencegah 1 aksi keluar (mis. tekan tombol Home) terhitung ganda dari
     * beberapa callback lifecycle Android secara bersamaan.
     */
    fun recordViolation(type: String, reason: String) {
        val current = _uiState.value
        if (current.isLegitimateExit || current.isLockedViolation) return

        val now = System.currentTimeMillis()
        if (now - lastViolationTimestampMs < 1500L) return
        lastViolationTimestampMs = now

        val nextCount = current.violationCount + 1
        val reachedLimit = nextCount >= current.maxViolations

        ToneAlertPlayer.playViolationAlert()

        _uiState.update {
            it.copy(
                violationCount = nextCount,
                activeWarning = ViolationWarningBanner(
                    count = nextCount,
                    maxViolations = it.maxViolations,
                    reason = reason,
                    timestamp = now
                ),
                isLockedViolation = reachedLimit || it.isLockedViolation,
                lockReason = if (reachedLimit) {
                    "Batas maksimal pelanggaran (${it.maxViolations}x) tercapai: $reason"
                } else {
                    it.lockReason
                }
            )
        }

        // Sembunyikan overlay peringatan merah otomatis setelah 4.5 detik jika belum terkunci
        viewModelScope.launch {
            delay(4500L)
            _uiState.update { state ->
                if (state.activeWarning?.timestamp == now) {
                    state.copy(activeWarning = null)
                } else {
                    state
                }
            }
        }

        // Kirim laporan pelanggaran ke backend (+ antrean retry jika offline)
        viewModelScope.launch {
            when (val res = repository.reportViolation(type, reason, nextCount)) {
                is ApiResult.Success -> {
                    val serverLocked = res.data.locked == true ||
                        res.data.status.equals("LOCKED_VIOLATION", ignoreCase = true)
                    val serverCount = res.data.violationCount ?: nextCount
                    val serverMax = res.data.maxViolations ?: _uiState.value.maxViolations
                    _uiState.update {
                        it.copy(
                            violationCount = maxOf(it.violationCount, serverCount),
                            maxViolations = serverMax.coerceAtLeast(1),
                            isLockedViolation = it.isLockedViolation || serverLocked,
                            lockReason = if (serverLocked && it.lockReason.isBlank()) {
                                res.data.message ?: "Dikunci otomatis oleh server (LOCKED_VIOLATION)."
                            } else {
                                it.lockReason
                            }
                        )
                    }
                }
                is ApiResult.Error -> {
                    // Sudah ditangani masuk ke ViolationQueueManager oleh ExamRepository
                }
            }
            refreshPendingQueueCount()
        }
    }

    fun dismissWarningBanner() {
        _uiState.update { it.copy(activeWarning = null) }
    }

    /**
     * Memeriksa ulang status sesi ke GET /api/exam/session saat tombol "Cek Status Buka Kunci" ditekan.
     */
    fun checkUnlockStatus(onUnlocked: () -> Unit) {
        if (_uiState.value.isCheckingUnlock) return
        _uiState.update {
            it.copy(isCheckingUnlock = true, unlockCheckMessage = "Menghubungi server ExamFlow Pro...")
        }

        viewModelScope.launch {
            when (val result = repository.fetchSessionStatus()) {
                is ApiResult.Success -> {
                    val data = result.data
                    val stillLocked = data.locked == true ||
                        data.status.equals("LOCKED_VIOLATION", ignoreCase = true)
                    if (!stillLocked) {
                        _uiState.update {
                            it.copy(
                                isCheckingUnlock = false,
                                isLockedViolation = false,
                                lockReason = "",
                                violationCount = data.violationCount ?: it.violationCount,
                                maxViolations = (data.maxViolations ?: it.maxViolations).coerceAtLeast(1),
                                unlockCheckMessage = null,
                                activeWarning = null
                            )
                        }
                        onUnlocked()
                    } else {
                        _uiState.update {
                            it.copy(
                                isCheckingUnlock = false,
                                unlockCheckMessage = data.message
                                    ?: "Masih terkunci (LOCKED_VIOLATION). Minta guru menekan 'Buka Kunci' di Web Guru."
                            )
                        }
                    }
                }
                is ApiResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isCheckingUnlock = false,
                            unlockCheckMessage = result.message
                        )
                    }
                }
            }
            refreshPendingQueueCount()
        }
    }

    fun handleExamSubmittedFromBridge(payload: String?) {
        if (_uiState.value.isLegitimateExit) return
        _uiState.update {
            it.copy(
                isLegitimateExit = true,
                exitMessage = if (payload.isNullOrBlank()) {
                    "Ujian telah diselesaikan dan dikirim."
                } else {
                    "Ujian selesai: $payload"
                }
            )
        }
        viewModelScope.launch {
            repository.submitExam("BRIDGE_SUBMIT")
        }
    }

    fun openSupervisorDialog() {
        _uiState.update {
            it.copy(showSupervisorDialog = true, supervisorPinError = null)
        }
    }

    fun dismissSupervisorDialog() {
        _uiState.update {
            it.copy(showSupervisorDialog = false, supervisorPinError = null)
        }
    }

    fun verifySupervisorExitPin(enteredPin: String) {
        val expectedPin = supervisorPinOverride ?: configStore.getSupervisorPin()
        if (enteredPin.trim() == expectedPin) {
            configStore.clearSessionToken()
            _uiState.update {
                it.copy(
                    showSupervisorDialog = false,
                    supervisorPinError = null,
                    isLegitimateExit = true,
                    exitMessage = "Keluar disetujui pengawas."
                )
            }
        } else {
            _uiState.update {
                it.copy(supervisorPinError = "PIN Pengawas salah.")
            }
        }
    }

    fun flushPendingViolationsIfAny() {
        viewModelScope.launch {
            repository.flushViolationQueue()
            refreshPendingQueueCount()
        }
    }

    private fun refreshPendingQueueCount() {
        viewModelScope.launch {
            val count = repository.getPendingViolationCount()
            _uiState.update { it.copy(pendingQueueCount = count) }
        }
    }
}
