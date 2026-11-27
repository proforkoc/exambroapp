package com.example.ui.entry

import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.config.AppConfigStore
import com.example.core.security.DeviceIntegrityChecker
import com.example.core.security.DeviceIntegrityReport
import com.example.data.model.ApiResult
import com.example.data.model.DecodedExamPackage
import com.example.data.model.VerifiedExamSession
import com.example.data.repository.ExamRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface QrScanFeedback {
    data object IdleScanning : QrScanFeedback
    data object Decoding : QrScanFeedback
    data class Validated(val examPackage: DecodedExamPackage) : QrScanFeedback
    data class Error(val message: String) : QrScanFeedback
}

data class ExamEntryUiState(
    val integrityReport: DeviceIntegrityReport? = null,
    val qrFeedback: QrScanFeedback = QrScanFeedback.IdleScanning,
    val decodedPackage: DecodedExamPackage? = null,
    val qrScanNotification: String? = null,
    val examToken: String = "",
    val nis: String = "",
    val semesterPin: String = "",
    val deviceId: String = "",
    val serverUrlDisplay: String = AppConfigStore.SERVER_BASE_URL,
    val isVerifying: Boolean = false,
    val verifyErrorMessage: String? = null,
    val isLockedViolation: Boolean = false,
    val verifiedSession: VerifiedExamSession? = null
)

class ExamEntryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ExamRepository(application)

    private val _uiState = MutableStateFlow(
        ExamEntryUiState(deviceId = repository.getDeviceId())
    )
    val uiState: StateFlow<ExamEntryUiState> = _uiState.asStateFlow()

    @Volatile
    private var scanConsumed = false

    fun refreshIntegrity(activity: Activity) {
        val report = DeviceIntegrityChecker.evaluate(activity)
        _uiState.update { it.copy(integrityReport = report) }
    }

    fun onQrCodeDetected(rawPayload: String) {
        val cleaned = rawPayload.trim()
        if (cleaned.isEmpty() || scanConsumed) return
        if (_uiState.value.integrityReport?.isDeviceSecure != true) return

        scanConsumed = true
        _uiState.update {
            it.copy(
                qrFeedback = QrScanFeedback.Decoding,
                verifyErrorMessage = null,
                isLockedViolation = false
            )
        }

        viewModelScope.launch {
            when (val result = repository.decodeQrPayload(cleaned)) {
                is ApiResult.Success -> {
                    val pkg = result.data
                    val extractedToken = pkg.examToken?.trim().orEmpty()
                    val toastMsg = if (extractedToken.isNotBlank()) {
                        "QR berhasil dipindai! Token Ujian \"$extractedToken\" terisi otomatis."
                    } else {
                        "QR paket ujian berhasil dipindai (${pkg.packageName})."
                    }
                    _uiState.update { state ->
                        state.copy(
                            qrFeedback = QrScanFeedback.Validated(pkg),
                            decodedPackage = pkg,
                            qrScanNotification = toastMsg,
                            examToken = extractedToken.ifBlank { state.examToken }
                        )
                    }
                }
                is ApiResult.Error -> {
                    _uiState.update {
                        it.copy(qrFeedback = QrScanFeedback.Error(result.message))
                    }
                }
            }
        }
    }

    fun consumeQrScanNotification() {
        _uiState.update { it.copy(qrScanNotification = null) }
    }

    fun resetQrScanner() {
        scanConsumed = false
        _uiState.update {
            it.copy(
                qrFeedback = QrScanFeedback.IdleScanning,
                qrScanNotification = null
            )
        }
    }

    fun updateExamToken(value: String) {
        _uiState.update {
            it.copy(
                examToken = value.uppercase().filter { ch -> !ch.isWhitespace() }.take(24),
                verifyErrorMessage = null,
                isLockedViolation = false
            )
        }
    }

    fun updateNis(value: String) {
        _uiState.update {
            it.copy(
                nis = value.filter { ch -> ch.isDigit() || ch.isLetter() }.take(24),
                verifyErrorMessage = null,
                isLockedViolation = false
            )
        }
    }

    fun updateSemesterPin(value: String) {
        _uiState.update {
            it.copy(
                semesterPin = value.filter { ch -> ch.isDigit() }.take(12),
                verifyErrorMessage = null,
                isLockedViolation = false
            )
        }
    }

    fun startExam() {
        val current = _uiState.value
        if (current.integrityReport?.isDeviceSecure != true) {
            _uiState.update {
                it.copy(verifyErrorMessage = "Perangkat tidak memenuhi syarat integritas keamanan.")
            }
            return
        }

        val token = current.examToken.trim()
        val nis = current.nis.trim()
        val pin = current.semesterPin.trim()

        when {
            token.isEmpty() -> {
                _uiState.update {
                    it.copy(verifyErrorMessage = "Token Ujian wajib diisi atau dipindai melalui QR Code.")
                }
                return
            }
            nis.isEmpty() -> {
                _uiState.update { it.copy(verifyErrorMessage = "NIS wajib diisi.") }
                return
            }
            pin.isEmpty() -> {
                _uiState.update { it.copy(verifyErrorMessage = "PIN Semester wajib diisi.") }
                return
            }
        }

        _uiState.update {
            it.copy(isVerifying = true, verifyErrorMessage = null, isLockedViolation = false)
        }

        viewModelScope.launch {
            when (
                val result = repository.verifyParticipant(
                    examToken = token,
                    nis = nis,
                    semesterPin = pin,
                    packageId = current.decodedPackage?.packageId,
                    decodedPackage = current.decodedPackage
                )
            ) {
                is ApiResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isVerifying = false,
                            verifiedSession = result.data,
                            verifyErrorMessage = null
                        )
                    }
                }
                is ApiResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isVerifying = false,
                            verifyErrorMessage = result.message,
                            isLockedViolation = result.isLockedViolation
                        )
                    }
                }
            }
        }
    }

    fun consumeVerifiedSession() {
        _uiState.update { it.copy(verifiedSession = null) }
    }
}
