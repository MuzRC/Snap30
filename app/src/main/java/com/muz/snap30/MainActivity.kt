package com.muz.snap30

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import com.muz.snap30.data.ErrorLogger
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.engine.ScanLauncherHelper
import com.muz.snap30.ui.BiometricLockScreen
import com.muz.snap30.ui.ExpiredCleanupSheet
import com.muz.snap30.ui.HomeScreen
import com.muz.snap30.ui.OnboardingPermissionScreen
import com.muz.snap30.ui.PreviewConfirmScreen
import com.muz.snap30.ui.RecordViewerDialog
import com.muz.snap30.ui.SettingsSheet
import com.muz.snap30.ui.theme.Snap30Theme
import com.muz.snap30.updater.UpdateDownloadService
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
            .onFailure { err -> ErrorLogger.logError("MainActivity", "Gagal buka OutputStream ZIP", err) }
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
            val settings by viewModel.settings.collectAsState()
            val records by viewModel.records.collectAsState()
            val advanceRecords by viewModel.advanceRecords.collectAsState()
            val expiredRecords by viewModel.expiredRecords.collectAsState()
            val summary by viewModel.summary.collectAsState()
            val health by viewModel.permissionHealth.collectAsState()
            val pendingPreview by viewModel.pendingPreview.collectAsState()
            val isDecodingScan by viewModel.isDecodingScan.collectAsState()
            val selectedDates by viewModel.selectedDates.collectAsState()
            val viewingRecord by viewModel.viewingRecord.collectAsState()
            val showExpiredSheet by viewModel.showExpiredSheet.collectAsState()
            val showSettingsSheet by viewModel.showSettingsSheet.collectAsState()
            val updateCheckState by viewModel.updateCheckState.collectAsState()
            val updateDownloadState by viewModel.updateDownloadState.collectAsState()
            val errorLogText by viewModel.errorLogText.collectAsState()
            val errorLogSizeBytes by viewModel.errorLogSizeBytes.collectAsState()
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

                    pendingPreview != null -> {
                        PreviewConfirmScreen(
                            preview = pendingPreview!!,
                            onSelectFilter = { viewModel.applyPreviewFilter(it) },
                            onNoteChange = { viewModel.updatePreviewNote(it) },
                            onSelectManualDate = { viewModel.selectManualDateInPreview(it) },
                            onConfirmSave = { targetDate -> viewModel.confirmSavePreview(targetDate) },
                            onRescan = {
                                viewModel.discardPreview()
                                launchDocumentScanner(null)
                            },
                            onCancel = { viewModel.discardPreview() }
                        )
                    }

                    else -> {
                        HomeScreen(
                            records = records,
                            advanceRecords = advanceRecords,
                            summary = summary,
                            settings = settings,
                            permissionHealth = health,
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
                            onOpenExpiredClick = { viewModel.openExpiredSheet(true) },
                            onOpenSettingsClick = { viewModel.openSettingsSheet(true) },
                            onInstallReadyApk = { path -> launchApkInstaller(File(path)) }
                        )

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
                                    launchDocumentScanner(dateToReplace)
                                },
                                onDelete = { viewModel.deleteSingleRecord(rec.localDate) },
                                onDismiss = { viewModel.openRecordViewer(null) }
                            )
                        }

                        if (showExpiredSheet) {
                            ExpiredCleanupSheet(
                                expiredRecords = expiredRecords,
                                retentionDays = settings.retentionDays,
                                repository = viewModel.repository,
                                onTogglePin = { viewModel.togglePin(it) },
                                onExportExpiredZip = { dates -> startZipExport(dates, "Snap30_Lama") },
                                onConfirmDeleteAll = { dates -> viewModel.deleteExpiredRecordsConfirmed(dates) },
                                onDismiss = { viewModel.openExpiredSheet(false) }
                            )
                        }

                        if (showSettingsSheet) {
                            SettingsSheet(
                                settings = settings,
                                summary = summary,
                                permissionHealth = health,
                                updateCheckState = updateCheckState,
                                updateDownloadState = updateDownloadState,
                                errorLogText = errorLogText,
                                errorLogSizeBytes = errorLogSizeBytes,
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
                                onRequestNotification = { requestNotificationPermission() },
                                onRequestExactAlarm = { openExactAlarmSettings() },
                                onRequestBatteryOpt = { requestIgnoreBatteryOptimizations() },
                                onRequestInstallPerm = { openInstallUnknownAppsSettings() },
                                onExportAllZip = { startZipExport(emptyList(), "Snap30_Arkib") },
                                onOpenExpired = {
                                    viewModel.openSettingsSheet(false)
                                    viewModel.openExpiredSheet(true)
                                },
                                onCheckUpdate = { viewModel.checkForUpdateManual() },
                                onStartUpdateDownload = { info -> viewModel.startUpdateDownload(info) },
                                onCancelUpdateDownload = { viewModel.cancelUpdateDownload() },
                                onInstallReadyApk = { path -> launchApkInstaller(File(path)) },
                                onRefreshErrorLog = { viewModel.refreshErrorLog() },
                                onShareErrorLogTxt = {
                                    viewModel.prepareErrorLogTxtForShare { txtFile ->
                                        shareSingleFile(
                                            file = txtFile,
                                            mimeType = "text/plain",
                                            chooserTitle = "Kongsi Error Log Snap30 (.txt)"
                                        )
                                    }
                                },
                                onClearErrorLog = { viewModel.clearErrorLog() },
                                onDismiss = { viewModel.openSettingsSheet(false) }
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
            viewModel.openExpiredSheet(true)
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
                    ErrorLogger.logError("MainActivity", "Gagal melancarkan ML Kit Document Scanner", err)
                    viewModel.showMessage("Gagal melancarkan pengimbas dokumen.")
                }
            }.onFailure { err ->
                ErrorLogger.logError("MainActivity", "Pengimbas dokumen tidak dapat disediakan", err)
                viewModel.showMessage(err.localizedMessage ?: "Gagal membuka pengimbas dokumen.")
            }
        }
    }

    private fun launchGalleryImport() {
        viewModel.setPreferredTargetDate(null)
        galleryImportLauncher.launch("image/*")
    }

    private fun startZipExport(dates: List<LocalDate>, prefix: String) {
        pendingZipDates = dates
        val stamp = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        exportZipLauncher.launch("${prefix}_${stamp}.zip")
    }

    private fun shareSingleFile(file: File, mimeType: String, chooserTitle: String) {
        if (!file.exists()) {
            viewModel.showMessage("Fail tidak ditemui.")
            return
        }
        runCatching {
            val uri = viewModel.repository.getShareUri(file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, chooserTitle))
        }.onFailure { err ->
            ErrorLogger.logError("MainActivity", "Gagal kongsi fail ${file.name}", err)
            viewModel.showMessage("Gagal membuka menu kongsi.")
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

        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Kongsi ${uris.size} Dokumen Snap30"))
    }

    private fun launchApkInstaller(apkFile: File) {
        if (!apkFile.exists()) {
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
            ErrorLogger.logError("MainActivity", "Gagal melancarkan pemasang APK", err)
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
            }
        }
    }

    private fun openInstallUnknownAppsSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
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
                    // Kekal di skrin kunci supaya pengguna boleh tekan Buka Kunci semula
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
            ErrorLogger.logWarn("MainActivity", "BiometricPrompt gagal dipaparkan, buka kunci sandaran", err)
            isUnlockedState = true
        }
    }
}
