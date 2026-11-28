package com.muz.snap30.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.muz.snap30.Snap30App
import com.muz.snap30.data.AppErrorLogger
import com.muz.snap30.data.AppSettings
import com.muz.snap30.data.AppThemeMode
import com.muz.snap30.data.CompressQuality
import com.muz.snap30.data.ErrorLogSnapshot
import com.muz.snap30.data.FormatUtils
import com.muz.snap30.data.ImageFilterMode
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.data.SettingsStore
import com.muz.snap30.data.StorageSummary
import com.muz.snap30.engine.AiDateReadOutcome
import com.muz.snap30.engine.AiDateReader
import com.muz.snap30.engine.AiKeyTestResult
import com.muz.snap30.engine.DateCheckEvaluation
import com.muz.snap30.engine.DateCheckLogic
import com.muz.snap30.engine.DateOcrEngine
import com.muz.snap30.engine.DateOcrResult
import com.muz.snap30.engine.ImageCompressor
import com.muz.snap30.updater.RemoteUpdateInfo
import com.muz.snap30.updater.UpdateCheckResult
import com.muz.snap30.updater.UpdateChecker
import com.muz.snap30.updater.UpdateDownloadService
import com.muz.snap30.updater.UpdateDownloadState
import com.muz.snap30.updater.UpdateProgressBus
import com.muz.snap30.worker.NotificationHelper
import com.muz.snap30.worker.PermissionHealthStatus
import com.muz.snap30.worker.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class PendingScanPreview(
    val sourceBitmap: Bitmap,
    val previewBitmap: Bitmap,
    val jpegBytes: ByteArray,
    val imageWidth: Int,
    val imageHeight: Int,
    val filterMode: ImageFilterMode,
    val quality: CompressQuality,
    val ocrResult: DateOcrResult?,
    val evaluation: DateCheckEvaluation,
    val isAnalyzingOcr: Boolean,
    val isAnalyzingAi: Boolean = false,
    val isReprocessing: Boolean,
    val isSaving: Boolean,
    val note: String = "",
    val manualOverrideDate: LocalDate? = null,
    val ocrSourceLabel: String = "OCR Offline",
    val aiErrorMessage: String? = null
)

sealed interface UpdateCheckUiState {
    data object Idle : UpdateCheckUiState
    data object Checking : UpdateCheckUiState
    data class Done(val result: UpdateCheckResult) : UpdateCheckUiState
}

sealed interface AiKeyTestUiState {
    data object Idle : AiKeyTestUiState
    data object Testing : AiKeyTestUiState
    data class Done(val result: AiKeyTestResult) : AiKeyTestUiState
}

class Snap30ViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    val repository: ScanRepository = (application as Snap30App).repository
    private val settingsStore = SettingsStore(appContext)

    val records: StateFlow<List<ScanRecord>> = repository.recordsFlow
    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
    val updateDownloadState: StateFlow<UpdateDownloadState> = UpdateProgressBus.state

    val summary: StateFlow<StorageSummary> = combine(records, settings) { _, cfg ->
        repository.getSummary(LocalDate.now(), cfg.retentionDays)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = repository.getSummary()
    )

    val expiredRecords: StateFlow<List<ScanRecord>> = combine(records, settings) { _, cfg ->
        repository.getExpiredUnpinnedRecords(LocalDate.now(), cfg.retentionDays)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val advanceRecords: StateFlow<List<ScanRecord>> = records.combine(settings) { _, _ ->
        repository.getAdvanceRecords(LocalDate.now())
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    private val _permissionHealth = MutableStateFlow(ReminderScheduler.checkPermissionHealth(appContext))
    val permissionHealth: StateFlow<PermissionHealthStatus> = _permissionHealth.asStateFlow()

    private val _isDecodingScan = MutableStateFlow(false)
    val isDecodingScan: StateFlow<Boolean> = _isDecodingScan.asStateFlow()

    private val _pendingPreview = MutableStateFlow<PendingScanPreview?>(null)
    val pendingPreview: StateFlow<PendingScanPreview?> = _pendingPreview.asStateFlow()

    private val _selectedDates = MutableStateFlow<Set<LocalDate>>(emptySet())
    val selectedDates: StateFlow<Set<LocalDate>> = _selectedDates.asStateFlow()

    private val _viewingRecord = MutableStateFlow<ScanRecord?>(null)
    val viewingRecord: StateFlow<ScanRecord?> = _viewingRecord.asStateFlow()

    private val _showExpiredSheet = MutableStateFlow(false)
    val showExpiredSheet: StateFlow<Boolean> = _showExpiredSheet.asStateFlow()

    private val _showSettingsSheet = MutableStateFlow(false)
    val showSettingsSheet: StateFlow<Boolean> = _showSettingsSheet.asStateFlow()

    private val _showErrorLogDialog = MutableStateFlow(false)
    val showErrorLogDialog: StateFlow<Boolean> = _showErrorLogDialog.asStateFlow()

    private val _errorLogSnapshot = MutableStateFlow(ErrorLogSnapshot(emptyList(), "", 0, 0L))
    val errorLogSnapshot: StateFlow<ErrorLogSnapshot> = _errorLogSnapshot.asStateFlow()

    private val _updateCheckState = MutableStateFlow<UpdateCheckUiState>(UpdateCheckUiState.Idle)
    val updateCheckState: StateFlow<UpdateCheckUiState> = _updateCheckState.asStateFlow()

    private val _aiKeyTestState = MutableStateFlow<AiKeyTestUiState>(AiKeyTestUiState.Idle)
    val aiKeyTestState: StateFlow<AiKeyTestUiState> = _aiKeyTestState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private var preferredTargetDate: LocalDate? = null

    fun refreshAll() {
        _permissionHealth.value = ReminderScheduler.checkPermissionHealth(appContext)
        repository.reload()
        if (settings.value.reminderEnabled) {
            ReminderScheduler.scheduleAll(appContext)
        }
    }

    fun refreshPermissionHealth() {
        _permissionHealth.value = ReminderScheduler.checkPermissionHealth(appContext)
    }

    fun setPreferredTargetDate(date: LocalDate?) {
        preferredTargetDate = date
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun completeOnboarding() {
        settingsStore.setOnboardingDone(true)
        refreshPermissionHealth()
        if (settings.value.reminderEnabled) {
            ReminderScheduler.scheduleAll(appContext)
        }
    }

    fun openExpiredSheet(open: Boolean) {
        _showExpiredSheet.value = open
    }

    fun openSettingsSheet(open: Boolean) {
        if (open) {
            refreshPermissionHealth()
            refreshErrorLog()
        }
        _showSettingsSheet.value = open
    }

    fun openErrorLogDialog(open: Boolean) {
        if (open) {
            refreshErrorLog()
        }
        _showErrorLogDialog.value = open
    }

    fun refreshErrorLog() {
        viewModelScope.launch(Dispatchers.IO) {
            val snap = AppErrorLogger.readSnapshot()
            _errorLogSnapshot.value = snap
        }
    }

    fun clearErrorLog() {
        viewModelScope.launch(Dispatchers.IO) {
            AppErrorLogger.clearLogs()
            val snap = AppErrorLogger.readSnapshot()
            _errorLogSnapshot.value = snap
            withContext(Dispatchers.Main) {
                showMessage("Semua rekod log ralat telah dipadam.")
            }
        }
    }

    fun prepareErrorLogShareFile(onReady: (File) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val stamp = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
            val target = File(repository.getExportCacheDir(), "Snap30_ErrorLog_$stamp.txt")
            val result = runCatching {
                AppErrorLogger.exportToReadableTextFile(target)
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { file ->
                    onReady(file)
                }.onFailure { err ->
                    AppErrorLogger.logError("ERROR_LOG", "Gagal menjana fail teks log ralat untuk dikongsi.", err)
                    showMessage("Gagal mengeksport log ralat.")
                }
            }
        }
    }

    fun openRecordViewer(record: ScanRecord?) {
        _viewingRecord.value = record
    }

    fun toggleDateSelection(date: LocalDate) {
        val current = _selectedDates.value
        _selectedDates.value = if (date in current) current - date else current + date
    }

    fun clearDateSelection() {
        _selectedDates.value = emptySet()
    }

    fun handleCapturedImageUri(uri: Uri) {
        viewModelScope.launch {
            _isDecodingScan.value = true
            try {
                val cfg = settings.value
                val quality = cfg.compressQuality
                val sourceBmp = withContext(Dispatchers.IO) {
                    ImageCompressor.decodeNormalizedBitmap(appContext, uri, maxDimensionPx = 2200)
                }
                if (sourceBmp == null) {
                    AppErrorLogger.logError("IMAGE", "Gagal nyahkod imej daripada URI: $uri")
                    showMessage("Gagal membaca gambar. Sila cuba scan semula.")
                    return@launch
                }

                val initialCompressed = withContext(Dispatchers.Default) {
                    ImageCompressor.prepareCompressedPreview(sourceBmp, quality, ImageFilterMode.ASAL)
                }

                val today = LocalDate.now()
                val initialEval = DateCheckLogic.evaluate(null, repository, today)

                _pendingPreview.value = PendingScanPreview(
                    sourceBitmap = sourceBmp,
                    previewBitmap = initialCompressed.previewBitmap,
                    jpegBytes = initialCompressed.jpegBytes,
                    imageWidth = initialCompressed.width,
                    imageHeight = initialCompressed.height,
                    filterMode = ImageFilterMode.ASAL,
                    quality = quality,
                    ocrResult = null,
                    evaluation = initialEval,
                    isAnalyzingOcr = true,
                    isAnalyzingAi = false,
                    isReprocessing = false,
                    isSaving = false,
                    ocrSourceLabel = "OCR Offline",
                    aiErrorMessage = null
                )

                // Fasa 1 Hibrid: Jalankan ML Kit OCR Offline dulu (jimat kuota & pantas)
                val ocrResult = DateOcrEngine.detectDate(sourceBmp, today)
                val targetFromSlot = preferredTargetDate
                preferredTargetDate = null

                val evaluation = when {
                    ocrResult.detectedDate != null ->
                        DateCheckLogic.evaluate(ocrResult.detectedDate, repository, today)
                    targetFromSlot != null ->
                        DateCheckLogic.evaluateManualSelection(targetFromSlot, repository, today)
                    else ->
                        DateCheckLogic.evaluate(null, repository, today)
                }

                val detectedRot = ocrResult.detectedRotationDegrees
                val activeSourceBmp = if (detectedRot != 0) {
                    val rotatedSrc = withContext(Dispatchers.Default) {
                        ImageCompressor.rotateBitmap(sourceBmp, detectedRot)
                    }
                    val currentFilter = _pendingPreview.value?.filterMode ?: ImageFilterMode.ASAL
                    val rotatedComp = withContext(Dispatchers.Default) {
                        ImageCompressor.prepareCompressedPreview(rotatedSrc, quality, currentFilter)
                    }
                    _pendingPreview.value = _pendingPreview.value?.copy(
                        sourceBitmap = rotatedSrc,
                        previewBitmap = rotatedComp.previewBitmap,
                        jpegBytes = rotatedComp.jpegBytes,
                        imageWidth = rotatedComp.width,
                        imageHeight = rotatedComp.height,
                        ocrResult = ocrResult,
                        evaluation = evaluation,
                        isAnalyzingOcr = false,
                        ocrSourceLabel = "OCR Offline"
                    )
                    rotatedSrc
                } else {
                    _pendingPreview.value = _pendingPreview.value?.copy(
                        ocrResult = ocrResult,
                        evaluation = evaluation,
                        isAnalyzingOcr = false,
                        ocrSourceLabel = "OCR Offline"
                    )
                    sourceBmp
                }

                // Fasa 2 Hibrid: Jika OCR offline gagal kesan tarikh & kunci Google AI Studio wujud + Auto-AI aktif
                if (ocrResult.detectedDate == null && cfg.hasGeminiApiKey && cfg.autoAiFallbackEnabled) {
                    runAiDateAssistInternal(activeSourceBmp, today)
                }
            } catch (e: Exception) {
                AppErrorLogger.logError("IMAGE", "Ralat memproses gambar yang baru discan/diimport.", e)
                showMessage("Ralat memproses gambar: ${e.localizedMessage ?: "Sila cuba lagi."}")
            } finally {
                _isDecodingScan.value = false
            }
        }
    }

    /**
     * Panggilan manual butang "Bantu Baca (AI)" pada skrin pratonton.
     */
    fun requestManualAiDateAssist() {
        val current = _pendingPreview.value ?: return
        if (current.isAnalyzingAi || current.isAnalyzingOcr || current.isSaving) return

        val cfg = settings.value
        if (!cfg.hasGeminiApiKey) {
            showMessage("Sila masukkan kunci API Google AI Studio percuma dalam Tetapan dahulu.")
            return
        }

        viewModelScope.launch {
            runAiDateAssistInternal(current.sourceBitmap, LocalDate.now())
        }
    }

    private suspend fun runAiDateAssistInternal(bitmapForAi: Bitmap, today: LocalDate) {
        val currentBefore = _pendingPreview.value ?: return
        val apiKey = settings.value.geminiApiKey
        if (apiKey.isBlank()) return

        _pendingPreview.value = currentBefore.copy(
            isAnalyzingAi = true,
            aiErrorMessage = null
        )

        when (val outcome = AiDateReader.detectDateWithAi(bitmapForAi, apiKey, today)) {
            is AiDateReadOutcome.Success -> {
                val ai = outcome.data
                val latest = _pendingPreview.value ?: return

                var updatedSource = latest.sourceBitmap
                var updatedPreviewBmp = latest.previewBitmap
                var updatedBytes = latest.jpegBytes
                var updatedW = latest.imageWidth
                var updatedH = latest.imageHeight

                if (ai.rotateClockwiseDegrees != 0) {
                    val rotatedSrc = withContext(Dispatchers.Default) {
                        ImageCompressor.rotateBitmap(latest.sourceBitmap, ai.rotateClockwiseDegrees)
                    }
                    val rotatedComp = withContext(Dispatchers.Default) {
                        ImageCompressor.prepareCompressedPreview(rotatedSrc, latest.quality, latest.filterMode)
                    }
                    updatedSource = rotatedSrc
                    updatedPreviewBmp = rotatedComp.previewBitmap
                    updatedBytes = rotatedComp.jpegBytes
                    updatedW = rotatedComp.width
                    updatedH = rotatedComp.height
                }

                val prevOcrText = latest.ocrResult?.fullRecognizedText.orEmpty()
                val combinedDiagText = buildString {
                    append(ai.rawSummary)
                    if (prevOcrText.isNotBlank()) {
                        append("\n\n")
                        append(prevOcrText)
                    }
                }

                val mergedOcr = DateOcrResult(
                    detectedDate = ai.detectedDate,
                    rawMatchedText = ai.rawDateText ?: ai.detectedDate?.toString(),
                    allDetectedDates = listOfNotNull(ai.detectedDate),
                    dateCropBitmap = latest.ocrResult?.dateCropBitmap,
                    fullRecognizedText = combinedDiagText,
                    isNearKeyword = true,
                    detectedRotationDegrees = ai.rotateClockwiseDegrees
                )

                val newEval = DateCheckLogic.evaluate(ai.detectedDate, repository, today)

                _pendingPreview.value = latest.copy(
                    sourceBitmap = updatedSource,
                    previewBitmap = updatedPreviewBmp,
                    jpegBytes = updatedBytes,
                    imageWidth = updatedW,
                    imageHeight = updatedH,
                    ocrResult = mergedOcr,
                    evaluation = newEval,
                    isAnalyzingAi = false,
                    manualOverrideDate = null,
                    ocrSourceLabel = "AI Gemini (${ai.modelUsed})",
                    aiErrorMessage = if (ai.detectedDate == null) {
                        "AI tidak menemui haribulan yang jelas pada borang ini."
                    } else null
                )
            }

            is AiDateReadOutcome.Failure -> {
                val latest = _pendingPreview.value ?: return
                _pendingPreview.value = latest.copy(
                    isAnalyzingAi = false,
                    aiErrorMessage = outcome.userMessage
                )
            }
        }
    }

    fun rotatePreview90() {
        val current = _pendingPreview.value ?: return
        if (current.isReprocessing || current.isSaving) return

        viewModelScope.launch {
            _pendingPreview.value = current.copy(isReprocessing = true)
            runCatching {
                withContext(Dispatchers.Default) {
                    val rotatedSource = ImageCompressor.rotateBitmap(current.sourceBitmap, 90)
                    val compressed = ImageCompressor.prepareCompressedPreview(
                        sourceBitmap = rotatedSource,
                        quality = current.quality,
                        filterMode = current.filterMode
                    )
                    rotatedSource to compressed
                }
            }.onSuccess { (rotatedSource, compressed) ->
                _pendingPreview.value = _pendingPreview.value?.copy(
                    sourceBitmap = rotatedSource,
                    previewBitmap = compressed.previewBitmap,
                    jpegBytes = compressed.jpegBytes,
                    imageWidth = compressed.width,
                    imageHeight = compressed.height,
                    isReprocessing = false
                )
            }.onFailure { err ->
                AppErrorLogger.logError("IMAGE", "Gagal memusingkan gambar pratonton 90 darjah.", err)
                _pendingPreview.value = _pendingPreview.value?.copy(isReprocessing = false)
                showMessage("Gagal memusingkan gambar.")
            }
        }
    }

    fun applyPreviewFilter(filterMode: ImageFilterMode) {
        val current = _pendingPreview.value ?: return
        if (current.filterMode == filterMode || current.isReprocessing) return

        viewModelScope.launch {
            _pendingPreview.value = current.copy(filterMode = filterMode, isReprocessing = true)
            runCatching {
                withContext(Dispatchers.Default) {
                    ImageCompressor.prepareCompressedPreview(
                        sourceBitmap = current.sourceBitmap,
                        quality = current.quality,
                        filterMode = filterMode
                    )
                }
            }.onSuccess { result ->
                _pendingPreview.value = _pendingPreview.value?.copy(
                    previewBitmap = result.previewBitmap,
                    jpegBytes = result.jpegBytes,
                    imageWidth = result.width,
                    imageHeight = result.height,
                    filterMode = filterMode,
                    isReprocessing = false
                )
            }.onFailure { err ->
                AppErrorLogger.logError("COMPRESS", "Gagal menukar penapis pratonton ($filterMode).", err)
                _pendingPreview.value = _pendingPreview.value?.copy(isReprocessing = false)
                showMessage("Gagal menapis gambar.")
            }
        }
    }

    fun updatePreviewNote(note: String) {
        val current = _pendingPreview.value ?: return
        _pendingPreview.value = current.copy(note = note.take(120))
    }

    fun selectManualDateInPreview(date: LocalDate) {
        val current = _pendingPreview.value ?: return
        val evaluation = DateCheckLogic.evaluateManualSelection(date, repository, LocalDate.now())
        _pendingPreview.value = current.copy(
            evaluation = evaluation,
            manualOverrideDate = date
        )
    }

    fun confirmSavePreview(targetDate: LocalDate) {
        val current = _pendingPreview.value ?: return
        if (current.isSaving) return

        viewModelScope.launch {
            _pendingPreview.value = current.copy(isSaving = true)
            try {
                val savedRecord = withContext(Dispatchers.IO) {
                    repository.saveScanBytes(
                        date = targetDate,
                        jpegBytes = current.jpegBytes,
                        note = current.note,
                        filterUsed = current.filterMode,
                        keepExistingPin = true
                    )
                }

                ReminderScheduler.onScanSaved(appContext, targetDate)
                _pendingPreview.value = null

                val sizeText = FormatUtils.formatFileSize(savedRecord.fileSizeBytes)
                val today = LocalDate.now()
                val extra = if (targetDate.isAfter(today)) " (Gambar Awal)" else ""
                showMessage("Disimpan: ${savedRecord.formattedDisplayDate()}$extra • $sizeText")
            } catch (e: Exception) {
                AppErrorLogger.logError("STORAGE", "Gagal menyimpan gambar ke tarikh $targetDate.", e)
                _pendingPreview.value = _pendingPreview.value?.copy(isSaving = false)
                showMessage("Gagal menyimpan gambar: ${e.localizedMessage ?: "Cuba lagi."}")
            }
        }
    }

    fun discardPreview() {
        preferredTargetDate = null
        _pendingPreview.value = null
    }

    fun togglePin(date: LocalDate) {
        viewModelScope.launch(Dispatchers.IO) {
            val isPinned = repository.togglePin(date)
            withContext(Dispatchers.Main) {
                _viewingRecord.value = _viewingRecord.value?.let { current ->
                    if (current.localDate == date) current.copy(isPinned = isPinned) else current
                }
                val dateTxt = date.format(DateTimeFormatter.ofPattern("dd/MM", Locale.ENGLISH))
                showMessage(if (isPinned) "Rekod $dateTxt dikunci (Pin)" else "Kunci Pin $dateTxt dibuka")
            }
        }
    }

    fun updateRecordNote(date: LocalDate, note: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateNote(date, note)
            withContext(Dispatchers.Main) {
                _viewingRecord.value = _viewingRecord.value?.let { current ->
                    if (current.localDate == date) current.copy(note = note.trim().take(120)) else current
                }
                showMessage("Catatan disimpan.")
            }
        }
    }

    fun deleteSingleRecord(date: LocalDate) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteDates(listOf(date))
            withContext(Dispatchers.Main) {
                if (_viewingRecord.value?.localDate == date) {
                    _viewingRecord.value = null
                }
                if (date == LocalDate.now() || date == LocalDate.now().plusDays(1)) {
                    ReminderScheduler.scheduleAll(appContext)
                }
                showMessage("Gambar dipadam daripada storan app.")
            }
        }
    }

    fun deleteExpiredRecordsConfirmed(dates: List<LocalDate>) {
        if (dates.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = repository.deleteDates(dates)
            val remainingExpired = repository.getExpiredUnpinnedRecords(
                LocalDate.now(),
                settings.value.retentionDays
            )
            if (remainingExpired.isEmpty()) {
                NotificationHelper.cancelRetentionReminder(appContext)
            }
            withContext(Dispatchers.Main) {
                _showExpiredSheet.value = false
                showMessage("$deleted gambar melebihi ${settings.value.retentionDays} hari telah dipadam.")
            }
        }
    }

    fun exportZipToStream(dates: List<LocalDate>, outputStream: OutputStream) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                repository.exportToZip(dates, outputStream)
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { count ->
                    if (count > 0) {
                        showMessage("Export ZIP berjaya ($count gambar disimpan).")
                    } else {
                        showMessage("Tiada gambar ditemui untuk dieksport.")
                    }
                }.onFailure { err ->
                    AppErrorLogger.logError("EXPORT_ZIP", "Gagal mengeksport arkib ke fail ZIP.", err)
                    showMessage("Gagal export ZIP: ${err.localizedMessage ?: "Cuba lagi."}")
                }
            }
        }
    }

    fun buildCombinedPdfForShare(dates: Set<LocalDate>, onReady: (File) -> Unit) {
        if (dates.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val targetRecords = records.value
                .filter { it.localDate in dates }
                .sortedBy { it.dateIso }
            if (targetRecords.isEmpty()) return@launch

            val stamp = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
            val outFile = File(repository.getExportCacheDir(), "Snap30_${stamp}_${targetRecords.size}hari.pdf")
            val result = runCatching {
                ImageCompressor.buildMultiDayPdf(targetRecords, repository, outFile)
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { pdfFile ->
                    clearDateSelection()
                    onReady(pdfFile)
                }.onFailure { err ->
                    AppErrorLogger.logError("EXPORT_PDF", "Gagal membina PDF gabungan (${targetRecords.size} hari).", err)
                    showMessage("Gagal membina PDF: ${err.localizedMessage ?: "Cuba lagi."}")
                }
            }
        }
    }

    fun setCompressQuality(quality: CompressQuality) {
        settingsStore.setCompressQuality(quality)
    }

    fun setThemeMode(mode: AppThemeMode) {
        settingsStore.setThemeMode(mode)
    }

    fun setReminderEnabled(enabled: Boolean) {
        settingsStore.setReminderEnabled(enabled)
        if (enabled) {
            ReminderScheduler.scheduleAll(appContext)
            showMessage("Peringatan pagi 06:00–08:00 diaktifkan.")
        } else {
            ReminderScheduler.cancelAll(appContext)
            showMessage("Peringatan pagi dimatikan.")
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        settingsStore.setBiometricLockEnabled(enabled)
        showMessage(
            if (enabled) "Kunci App (Cap Jari / PIN) diaktifkan."
            else "Kunci App dimatikan."
        )
    }

    fun setGeminiApiKey(apiKey: String) {
        val clean = apiKey.trim()
        settingsStore.setGeminiApiKey(clean)
        _aiKeyTestState.value = AiKeyTestUiState.Idle
        showMessage(
            if (clean.isNotBlank()) "Kunci API Google AI Studio disimpan di telefon."
            else "Kunci API Google AI Studio dipadam."
        )
    }

    fun setAutoAiFallbackEnabled(enabled: Boolean) {
        settingsStore.setAutoAiFallbackEnabled(enabled)
    }

    fun testGeminiApiKey(apiKey: String) {
        val clean = apiKey.trim()
        if (clean.isNotBlank()) {
            settingsStore.setGeminiApiKey(clean)
        }
        viewModelScope.launch {
            _aiKeyTestState.value = AiKeyTestUiState.Testing
            val res = AiDateReader.testApiKey(clean)
            _aiKeyTestState.value = AiKeyTestUiState.Done(res)
        }
    }

    fun checkForUpdateManual() {
        viewModelScope.launch {
            _updateCheckState.value = UpdateCheckUiState.Checking
            val res = UpdateChecker.checkForUpdate()
            _updateCheckState.value = UpdateCheckUiState.Done(res)
            if (res is UpdateCheckResult.Error) {
                refreshErrorLog()
            }
        }
    }

    fun startUpdateDownload(info: RemoteUpdateInfo) {
        UpdateDownloadService.startDownload(appContext, info)
        showMessage("Muat turun Snap30 v${info.versionName} dimulakan di latar belakang.")
    }

    fun cancelUpdateDownload() {
        UpdateDownloadService.cancelDownload(appContext)
    }
}
