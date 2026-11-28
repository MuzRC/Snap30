package com.muz.snap30.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.muz.snap30.Snap30App
import com.muz.snap30.data.AppSettings
import com.muz.snap30.data.AppThemeMode
import com.muz.snap30.data.CompressQuality
import com.muz.snap30.data.ErrorLogger
import com.muz.snap30.data.FormatUtils
import com.muz.snap30.data.ImageFilterMode
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.data.SettingsStore
import com.muz.snap30.data.StorageSummary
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
    val isReprocessing: Boolean,
    val isSaving: Boolean,
    val note: String = "",
    val manualOverrideDate: LocalDate? = null
)

sealed interface UpdateCheckUiState {
    data object Idle : UpdateCheckUiState
    data object Checking : UpdateCheckUiState
    data class Done(val result: UpdateCheckResult) : UpdateCheckUiState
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

    private val _updateCheckState = MutableStateFlow<UpdateCheckUiState>(UpdateCheckUiState.Idle)
    val updateCheckState: StateFlow<UpdateCheckUiState> = _updateCheckState.asStateFlow()

    private val _errorLogText = MutableStateFlow("")
    val errorLogText: StateFlow<String> = _errorLogText.asStateFlow()

    private val _errorLogSizeBytes = MutableStateFlow(0L)
    val errorLogSizeBytes: StateFlow<Long> = _errorLogSizeBytes.asStateFlow()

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

    fun openRecordViewer(record: ScanRecord?) {
        _viewingRecord.value = record
    }

    // --- Error Log & Diagnostik ---

    fun refreshErrorLog() {
        viewModelScope.launch(Dispatchers.IO) {
            val text = ErrorLogger.readLogText(appContext)
            val size = ErrorLogger.getLogSizeBytes(appContext)
            withContext(Dispatchers.Main) {
                _errorLogText.value = text
                _errorLogSizeBytes.value = size
            }
        }
    }

    fun clearErrorLog() {
        viewModelScope.launch(Dispatchers.IO) {
            ErrorLogger.clearLog(appContext)
            withContext(Dispatchers.Main) {
                _errorLogText.value = ""
                _errorLogSizeBytes.value = 0L
                showMessage("Error log telah dibersihkan.")
            }
        }
    }

    fun prepareErrorLogTxtForShare(onReady: (File) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { ErrorLogger.createShareableTxtFile(appContext) }
            withContext(Dispatchers.Main) {
                res.onSuccess { file ->
                    onReady(file)
                }.onFailure { err ->
                    ErrorLogger.logError("Snap30ViewModel", "Gagal jana fail error log .txt", err)
                    showMessage("Gagal menyediakan fail error log (.txt).")
                }
            }
        }
    }

    // --- Mod Tekan Lama (Multi-Select di Grid) ---

    fun toggleDateSelection(date: LocalDate) {
        val current = _selectedDates.value
        _selectedDates.value = if (date in current) current - date else current + date
    }

    fun clearDateSelection() {
        _selectedDates.value = emptySet()
    }

    // --- Pemprosesan Gambar Selepas Scan / Import ---

    fun handleCapturedImageUri(uri: Uri) {
        viewModelScope.launch {
            _isDecodingScan.value = true
            try {
                val quality = settings.value.compressQuality
                val sourceBmp = withContext(Dispatchers.IO) {
                    ImageCompressor.decodeNormalizedBitmap(appContext, uri, maxDimensionPx = 2200)
                }
                if (sourceBmp == null) {
                    ErrorLogger.logError("Snap30ViewModel", "Gagal decode bitmap daripada Uri: $uri")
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
                    isReprocessing = false,
                    isSaving = false
                )

                val ocrResult = DateOcrEngine.detectDate(sourceBmp, today)
                val evaluation = when {
                    ocrResult.detectedDate != null ->
                        DateCheckLogic.evaluate(ocrResult.detectedDate, repository, today)
                    preferredTargetDate != null ->
                        DateCheckLogic.evaluateManualSelection(preferredTargetDate!!, repository, today)
                    else ->
                        DateCheckLogic.evaluate(null, repository, today)
                }
                preferredTargetDate = null

                _pendingPreview.value = _pendingPreview.value?.copy(
                    ocrResult = ocrResult,
                    evaluation = evaluation,
                    isAnalyzingOcr = false
                )
            } catch (e: Exception) {
                ErrorLogger.logError("Snap30ViewModel", "Ralat memproses gambar selepas scan/import", e)
                showMessage("Ralat memproses gambar: ${e.localizedMessage ?: "Sila cuba lagi."}")
            } finally {
                _isDecodingScan.value = false
            }
        }
    }

    fun applyPreviewFilter(filterMode: ImageFilterMode) {
        val current = _pendingPreview.value ?: return
        if (current.filterMode == filterMode || current.isReprocessing) return

        viewModelScope.launch {
            _pendingPreview.value = current.copy(filterMode = filterMode, isReprocessing = true)
            val result = withContext(Dispatchers.Default) {
                ImageCompressor.prepareCompressedPreview(
                    sourceBitmap = current.sourceBitmap,
                    quality = current.quality,
                    filterMode = filterMode
                )
            }
            _pendingPreview.value = _pendingPreview.value?.copy(
                previewBitmap = result.previewBitmap,
                jpegBytes = result.jpegBytes,
                imageWidth = result.width,
                imageHeight = result.height,
                filterMode = filterMode,
                isReprocessing = false
            )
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
                ErrorLogger.logError("Snap30ViewModel", "Gagal simpan gambar untuk tarikh $targetDate", e)
                _pendingPreview.value = _pendingPreview.value?.copy(isSaving = false)
                showMessage("Gagal menyimpan gambar: ${e.localizedMessage ?: "Cuba lagi."}")
            }
        }
    }

    fun discardPreview() {
        preferredTargetDate = null
        _pendingPreview.value = null
    }

    // --- Tindakan Atas Rekod Tersimpan ---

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

    // --- Export ZIP & Gabung PDF ---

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
                    ErrorLogger.logError("Snap30ViewModel", "Gagal export ZIP", err)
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
                    ErrorLogger.logError("Snap30ViewModel", "Gagal membina PDF gabungan", err)
                    showMessage("Gagal membina PDF: ${err.localizedMessage ?: "Cuba lagi."}")
                }
            }
        }
    }

    // --- Tetapan ---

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

    // --- Semak & Muat Turun Update Manual ---

    fun checkForUpdateManual() {
        viewModelScope.launch {
            _updateCheckState.value = UpdateCheckUiState.Checking
            val res = UpdateChecker.checkForUpdate()
            _updateCheckState.value = UpdateCheckUiState.Done(res)
            refreshErrorLog()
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
