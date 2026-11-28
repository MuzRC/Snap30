package com.muz.snap30

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.muz.snap30.data.AppErrorLogger
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.engine.ScanLauncherHelper
import com.muz.snap30.ui.ArchiveTabContent
import com.muz.snap30.ui.BiometricLockScreen
import com.muz.snap30.ui.ErrorLogDialog
import com.muz.snap30.ui.ExpiredCleanupSheet
import com.muz.snap30.ui.HomeScreen
import com.muz.snap30.ui.OnboardingPermissionScreen
import com.muz.snap30.ui.PreviewConfirmScreen
import com.muz.snap30.ui.QuickAiKeySheet
import com.muz.snap30.ui.RecordViewerDialog
import com.muz.snap30.ui.SettingsTabContent
import com.muz.snap30.ui.theme.Snap30Theme
import com.muz.snap30.updater.UpdateDownloadService
import com.muz.snap30.viewmodel.HomeTab
import com.muz.snap30.viewmodel.Snap30ViewModel
import com.muz.snap30.worker.NotificationHelper
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class MainActivity : AppCompatActivity() {

    private val viewModel: Snap30ViewModel by viewModels()

    private var isUnlockedState by mutableStateOf(false)
    private var pendingZipDates: List<LocalDate> = emptyList()
    private var pendingQuickScanOnStart: Boolean = false

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uri = ScanLauncherHelper.extractScannedImageUri(result.resultCode, result.data)
        if (uri != null) {
            viewModel.handleCapturedImageUri(uri)
        }
    }

    private val galleryImportLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.handleCapturedImageUri(uri)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissionHealth()
    }

    private val exportZipLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val os = runCatching { contentResolver.openOutputStream(uri) }
            .onFailure { AppErrorLogger.logError("EXPORT_ZIP", "Gagal membuka OutputStream SAF untuk URI: $uri", it) }
            .getOrNull()
        if (os != null) {
            viewModel.exportZipToStream(pendingZipDates, os)
        } else {
            viewModel.showMessage("Tidak dapat membuka lokasi fail ZIP.")
        }
        pendingZipDates = emptyList()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        isUnlockedState = !viewModel.settings.value.biometricLockEnabled
        handleIncomingIntent(intent)

        setContent {
            val activeTab by viewModel.activeTab.collectAsState()
            val settings by viewModel.settings.collectAsState()
            val records by viewModel.records.collectAsState()
            val archiveRecords by viewModel.archiveRecords.collectAsState()
            val advanceRecords by viewModel.advanceRecords.collectAsState()
            val expiredRecords by viewModel.expiredRecords.collectAsState()
            val summary by viewModel.summary.collectAsState()
            val health by viewModel.permissionHealth.collectAsState()
            val pendingPreview by viewModel.pendingPreview.collectAsState()
            val isDecodingScan by viewModel.isDecodingScan.collectAsState()
            val selectedDates by viewModel.selectedDates.collectAsState()
            val viewingRecord by viewModel.viewingRecord.collectAsState()
            val showExpiredSheet by viewModel.showExpiredSheet.collectAsState()
            val showSettingsOverlay by viewModel.showSettingsOverlay.collectAsState()
            val showErrorLogDialog by viewModel.showErrorLogDialog.collectAsState()
            val errorLogSnapshot by viewModel.errorLogSnapshot.collectAsState()
            val aiKeyTestState by viewModel.aiKeyTestState.collectAsState()
            val updateCheckState by viewModel.updateCheckState.collectAsState()
            val updateDownloadState by viewModel.updateDownloadState.collectAsState()
            val snackbarMessage by viewModel.snackbarMessage.collectAsState()

            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(snackbarMessage) {
                snackbarMessage?.let { msg ->
                    snackbarHostState.showSnackbar(msg)
                    viewModel.clearSnackbar()
                }
            }

            LaunchedEffect(isUnlockedState, settings.onboardingDone) {
                if (isUnlockedState && settings.onboardingDone && pendingQuickScanOnStart) {
                    pendingQuickScanOnStart = false
                    launchDocumentScanner(null)
                }
            }

            LaunchedEffect(settings.biometricLockEnabled) {
                if (settings.biometricLockEnabled && !isUnlockedState) {
                    promptBiometricUnlock()
                }
            }

            Snap30Theme(themeMode = settings.themeMode) {
                when {
                    settings.biometricLockEnabled && !isUnlockedState -> {
                        BiometricLockScreen(onUnlockClick = { promptBiometricUnlock() })
                    }

                    !settings.onboardingDone -> {
                        OnboardingPermissionScreen(
                            health = health,
                            onRequestNotification = { requestNotificationPermission() },
                            onRequestExactAlarm = { openExactAlarmSettings() },
                            onRequestBatteryOptimization = { requestIgnoreBatteryOptimizations() },
                            onRequestInstallPermission = { openInstallUnknownAppsSettings() },
                            onContinue = { viewModel.completeOnboarding() }
                        )
                    }

                    else -> {
                        if (pendingPreview != null) {
                            PreviewConfirmScreen(
                                preview = pendingPreview!!,
                                hasAiKey = settings.hasGeminiApiKey,
                                onSelectFilter = { viewModel.applyPreviewFilter(it) },
                                onRotate90 = { viewModel.rotatePreview90() },
                                onRunAiAssist = { viewModel.requestManualAiDateAssist() },
                                onOpenAiSettings = { viewModel.openSettingsOverlay(true) },
                                onNoteChange = { viewModel.updatePreviewNote(it) },
                                onSelectManualDate = { viewModel.selectManualDateInPreview(it) },
                                onConfirmSave = { targetDate -> viewModel.confirmSavePreview(targetDate) },
                                onRescan = {
                                    viewModel.discardPreview()
                                    launchDocumentScanner(null)
                                },
                                onCancel = { viewModel.discardPreview() }
                            )

                            if (showSettingsOverlay) {
                                QuickAiKeySheet(
                                    currentKey = settings.geminiApiKey,
                                    aiKeyTestState = aiKeyTestState,
                                    onSaveKey = { key -> viewModel.setGeminiApiKey(key) },
                                    onTestKey = { key -> viewModel.testGeminiApiKey(key) },
                                    onDismiss = { viewModel.openSettingsOverlay(false) }
                                )
                            }
                        } else {
                            // Tekan butang Kembali di mod pilih banyak -> batal pilihan
                            BackHandler(enabled = selectedDates.isNotEmpty()) {
                                viewModel.clearDateSelection()
                            }

                            // Tekan butang Kembali di Tab Arkib atau Tetapan -> balik ke Tab Rekod
                            BackHandler(enabled = activeTab != HomeTab.RECORDS && selectedDates.isEmpty()) {
                                viewModel.selectTab(HomeTab.RECORDS)
                            }

                            HomeScreen(
                                activeTab = activeTab,
                                onSelectTab = { tab -> viewModel.selectTab(tab) },
                                records = records,
                                archiveRecords = archiveRecords,
                                advanceRecords = advanceRecords,
                                summary = summary,
                                settings = settings,
                                permissionHealth = health,
                                errorLogCount = errorLogSnapshot.entryCount,
                                selectedDates = selectedDates,
                                isDecodingScan = isDecodingScan,
                                updateDownloadState = updateDownloadState,
                                repository = viewModel.repository,
                                snackbarHostState = snackbarHostState,
                                onScanClick = { targetDate -> launchDocumentScanner(targetDate) },
                                onImportClick = { launchGalleryImport() },
                                onRecordTap = { rec -> viewModel.openRecordViewer(rec) },
                                onRecordLongPress = { date -> viewModel.toggleDateSelection(date) },
                                onClearSelection = { viewModel.clearDateSelection() },
                                onShareSelectedImages = {
                                    shareMultipleImages(selectedDates, records)
                                    viewModel.clearDateSelection()
                                },
                                onShareSelectedPdf = {
                                    viewModel.buildCombinedPdfForShare(selectedDates) { pdfFile ->
                                        shareSingleFile(pdfFile, "application/pdf", "Kongsi PDF Gabungan Snap30")
                                    }
                                },
                                onDeleteSelectedRecords = {
                                    viewModel.deleteSelectedRecordsConfirmed(selectedDates)
                                },
                                onOpenArchiveClick = { viewModel.selectTab(HomeTab.ARCHIVE) },
                                onInstallReadyApk = { path -> launchApkInstaller(File(path)) },
                                archiveTabContent = {
                                    ArchiveTabContent(
                                        archiveRecords = archiveRecords,
                                        retentionDays = settings.retentionDays,
                                        selectedDates = selectedDates,
                                        repository = viewModel.repository,
                                        onRecordTap = { rec -> viewModel.openRecordViewer(rec) },
                                        onRecordLongPress = { date -> viewModel.toggleDateSelection(date) },
                                        onBackupArchiveZip = { dates -> startZipExport(dates, "Snap30_ArkibLama") },
                                        onOpenCleanupSheet = { viewModel.openExpiredSheet(true) }
                                    )
                                },
                                settingsTabContent = {
                                    SettingsTabContent(
                                        settings = settings,
                                        summary = summary,
                                        permissionHealth = health,
                                        errorLogCount = errorLogSnapshot.entryCount,
                                        errorLogSizeBytes = errorLogSnapshot.fileSizeBytes,
                                        aiKeyTestState = aiKeyTestState,
                                        updateCheckState = updateCheckState,
                                        updateDownloadState = updateDownloadState,
                                        onQualityChange = { viewModel.setCompressQuality(it) },
                                        onThemeChange = { viewModel.setThemeMode(it) },
                                        onReminderToggle = { viewModel.setReminderEnabled(it) },
                                        onBiometricToggle = { enabled ->
                                            if (enabled && !canUseDeviceAuth()) {
                                                viewModel.showMessage("Tiada cap jari atau kunci skrin PIN ditetapkan pada telefon ini.")
                                            } else {
                                                viewModel.setBiometricLockEnabled(enabled)
                                            }
                                        },
                                        onSaveGeminiApiKey = { key -> viewModel.setGeminiApiKey(key) },
                                        onTestGeminiApiKey = { key -> viewModel.testGeminiApiKey(key) },
                                        onRequestNotification = { requestNotificationPermission() },
                                        onRequestExactAlarm = { openExactAlarmSettings() },
                                        onRequestBatteryOpt = { requestIgnoreBatteryOptimizations() },
                                        onRequestInstallPerm = { openInstallUnknownAppsSettings() },
                                        onExportAllZip = { startZipExport(emptyList(), "Snap30_Arkib") },
                                        onOpenArchiveTab = { viewModel.selectTab(HomeTab.ARCHIVE) },
                                        onOpenErrorLog = { viewModel.openErrorLogDialog(true) },
                                        onCheckUpdate = { viewModel.checkForUpdateManual() },
                                        onStartUpdateDownload = { info -> viewModel.startUpdateDownload(info) },
                                        onCancelUpdateDownload = { viewModel.cancelUpdateDownload() },
                                        onInstallReadyApk = { path -> launchApkInstaller(File(path)) }
                                    )
                                }
                            )
                        }

                        if (showExpiredSheet) {
                            ExpiredCleanupSheet(
                                expiredRecords = expiredRecords,
                                retentionDays = settings.retentionDays,
                                repository = viewModel.repository,
                                onPreviewRecord = { rec -> viewModel.openRecordViewer(rec) },
                                onTogglePin = { viewModel.togglePin(it) },
                                onExportExpiredZip = { dates -> startZipExport(dates, "Snap30_Lama") },
                                onConfirmDeleteAll = { dates -> viewModel.deleteExpiredRecordsConfirmed(dates) },
                                onDismiss = { viewModel.openExpiredSheet(false) }
                            )
                        }

                        // Letak RecordViewerDialog selepas ExpiredCleanupSheet supaya sentiasa muncul di atas
                        viewingRecord?.let { rec ->
                            RecordViewerDialog(
                                record = rec,
                                file = viewModel.repository.getFileForRecord(rec),
                                onTogglePin = { viewModel.togglePin(rec.localDate) },
                                onUpdateNote = { note -> viewModel.updateRecordNote(rec.localDate, note) },
                                onShare = {
                                    shareSingleFile(
                                        file = viewModel.repository.getFileForRecord(rec),
                                        mimeType = "image/jpeg",
                                        chooserTitle = "Kongsi Dokumen ${rec.formattedDisplayDate()}"
                                    )
                                },
                                onRescanReplace = {
                                    val dateToReplace = rec.localDate
                                    viewModel.openRecordViewer(null)
                                    viewModel.openExpiredSheet(false)
                                    launchDocumentScanner(dateToReplace)
                                },
                                onDelete = { viewModel.deleteSingleRecord(rec.localDate) },
                                onDismiss = { viewModel.openRecordViewer(null) }
                            )
                        }

                        if (showErrorLogDialog) {
                            ErrorLogDialog(
                                snapshot = errorLogSnapshot,
                                onRefresh = { viewModel.refreshErrorLog() },
                                onCopyAll = { text -> copyTextToClipboard("Snap30 Error Log", text) },
                                onShareLogFile = {
                                    viewModel.prepareErrorLogShareFile { txtFile ->
                                        shareSingleFile(txtFile, "text/plain", "Kongsi Log Ralat Snap30")
                                    }
                                },
                                onClearLogs = { viewModel.clearErrorLog() },
                                onDismiss = { viewModel.openErrorLogDialog(false) }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAll()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
        if (pendingQuickScanOnStart && isUnlockedState && viewModel.settings.value.onboardingDone) {
            pendingQuickScanOnStart = false
            launchDocumentScanner(null)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == NotificationHelper.ACTION_QUICK_SCAN) {
            pendingQuickScanOnStart = true
        }
        if (intent.getBooleanExtra(NotificationHelper.EXTRA_OPEN_EXPIRED, false)) {
            viewModel.selectTab(HomeTab.ARCHIVE)
        }
    }

    private fun copyTextToClipboard(label: String, text: String) {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            viewModel.showMessage("Log ralat disalin ke papan keratan.")
        }.onFailure { err ->
            AppErrorLogger.logError("CLIPBOARD", "Gagal menyalin log ralat ke papan keratan.", err)
            viewModel.showMessage("Gagal menyalin teks.")
        }
    }

    private fun launchDocumentScanner(preferredDate: LocalDate?) {
        viewModel.setPreferredTargetDate(preferredDate)
        lifecycleScope.launch {
            val result = ScanLauncherHelper.prepareScanIntentSender(this@MainActivity)
            result.onSuccess { intentSender ->
                runCatching {
                    scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                }.onFailure { err ->
                    AppErrorLogger.logError("SCAN", "Gagal melancarkan IntentSender ML Kit Document Scanner.", err)
                    viewModel.showMessage("Gagal melancarkan pengimbas dokumen.")
                }
            }.onFailure { err ->
                viewModel.showMessage(err.localizedMessage ?: "Gagal membuka pengimbas dokumen.")
            }
        }
    }

    private fun launchGalleryImport() {
        viewModel.setPreferredTargetDate(null)
        runCatching {
            galleryImportLauncher.launch("image/*")
        }.onFailure { err ->
            AppErrorLogger.logError("IMPORT", "Gagal membuka pemilih gambar galeri.", err)
            viewModel.showMessage("Gagal membuka galeri.")
        }
    }

    private fun startZipExport(dates: List<LocalDate>, prefix: String) {
        pendingZipDates = dates
        val stamp = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        runCatching {
            exportZipLauncher.launch("${prefix}_${stamp}.zip")
        }.onFailure { err ->
            AppErrorLogger.logError("EXPORT_ZIP", "Gagal membuka dialog simpan fail ZIP.", err)
            viewModel.showMessage("Gagal membuka dialog simpan ZIP.")
        }
    }

    private fun shareSingleFile(file: File, mimeType: String, chooserTitle: String) {
        if (!file.exists()) {
            AppErrorLogger.logWarn("SHARE", "Fail untuk dikongsi tidak wujud: ${file.name}")
            viewModel.showMessage("Fail tidak ditemui.")
            return
        }
        runCatching {
            val uri = viewModel.repository.getShareUri(file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, chooserTitle))
        }.onFailure { err ->
            AppErrorLogger.logError("SHARE", "Gagal melancarkan menu kongsi bagi fail ${file.name}.", err)
            viewModel.showMessage("Gagal berkongsi fail.")
        }
    }

    private fun shareMultipleImages(dates: Set<LocalDate>, allRecords: List<ScanRecord>) {
        val uris = ArrayList<Uri>()
        allRecords
            .filter { it.localDate in dates }
            .sortedBy { it.dateIso }
            .forEach { rec ->
                val f = viewModel.repository.getFileForRecord(rec)
                if (f.exists()) {
                    uris.add(viewModel.repository.getShareUri(f))
                }
            }

        if (uris.isEmpty()) return
        if (uris.size == 1) {
            val firstRec = allRecords.firstOrNull { it.localDate in dates }
            if (firstRec != null) {
                shareSingleFile(
                    viewModel.repository.getFileForRecord(firstRec),
                    "image/jpeg",
                    "Kongsi Dokumen ${firstRec.formattedDisplayDate()}"
                )
            }
            return
        }

        runCatching {
            val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Kongsi ${uris.size} Dokumen Snap30"))
        }.onFailure { err ->
            AppErrorLogger.logError("SHARE", "Gagal berkongsi ${uris.size} gambar serentak.", err)
            viewModel.showMessage("Gagal berkongsi gambar.")
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        if (!apkFile.exists()) {
            AppErrorLogger.logWarn("UPDATER", "Fail APK kemaskini tidak ditemui di: ${apkFile.absolutePath}")
            viewModel.showMessage("Fail APK kemaskini tidak ditemui. Sila muat turun semula.")
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            viewModel.showMessage("Benarkan pemasangan daripada sumber ini terlebih dahulu.")
            openInstallUnknownAppsSettings()
            return
        }
        runCatching {
            startActivity(UpdateDownloadService.createInstallApkIntent(this, apkFile))
        }.onFailure { err ->
            AppErrorLogger.logError("UPDATER", "Gagal melancarkan pemasang APK (${apkFile.name}).", err)
            viewModel.showMessage("Gagal melancarkan pemasang APK.")
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openAppNotificationSettings()
        }
    }

    private fun openAppNotificationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        }.onFailure { err ->
            AppErrorLogger.logWarn("SETTINGS", "Gagal membuka tetapan notifikasi sistem.", err)
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }.onFailure { err ->
                AppErrorLogger.logWarn("SETTINGS", "Gagal membuka tetapan Exact Alarm.", err)
            }
        }
    }

    private fun requestIgnoreBatteryOptimizations() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure { err ->
                AppErrorLogger.logWarn("SETTINGS", "Gagal membuka tetapan sekatan bateri.", err)
            }
        }
    }

    private fun openInstallUnknownAppsSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }.onFailure { err ->
            AppErrorLogger.logWarn("SETTINGS", "Gagal membuka tetapan Install Unknown Apps.", err)
        }
    }

    private fun canUseDeviceAuth(): Boolean {
        val bm = BiometricManager.from(this)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
        val status = bm.canAuthenticate(authenticators)
        return status == BiometricManager.BIOMETRIC_SUCCESS ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R
    }

    private fun promptBiometricUnlock() {
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    isUnlockedState = true
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) {
                        AppErrorLogger.logWarn("BIOMETRIC", "Pengesahan biometrik ralat ($errorCode): $errString")
                    }
                }
            }
        )

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Buka Kunci Snap30")
            .setSubtitle("Sahkan identiti untuk mengakses dokumen private anda")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }

        runCatching {
            prompt.authenticate(builder.build())
        }.onFailure { err ->
            AppErrorLogger.logError("BIOMETRIC", "Gagal memaparkan dialog BiometricPrompt.", err)
            isUnlockedState = true
        }
    }
}
