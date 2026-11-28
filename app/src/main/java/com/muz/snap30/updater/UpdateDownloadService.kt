package com.muz.snap30.updater

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.muz.snap30.BuildConfig
import com.muz.snap30.data.FormatUtils
import com.muz.snap30.worker.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground Service khas untuk memuat turun APK Snap30 di latar belakang walaupun skrin padam.
 * Jaminan ketepatan saiz (100% sama dengan APK di GitHub, tiada saiz berganda):
 * 1) Pengawal serentak (AtomicBoolean) halang dua muat turun serentak
 * 2) Bersihkan semua fail APK/sementara lama sebelum tulis baharu (mod overwrite, bukan append)
 * 3) Paksa header "Accept-Encoding: identity" untuk bacaan Content-Length bait sebenar
 * 4) Semak saiz tepat (bytes) + SHA-256 daripada version.json sebelum terus lancarkan pemasang telefon
 */
class UpdateDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            downloadJob?.cancel()
            isRunning.set(false)
            UpdateProgressBus.reset()
            stopSelf()
            return START_NOT_STICKY
        }

        val apkUrl = intent?.getStringExtra(EXTRA_APK_URL).orEmpty()
        val versionName = intent?.getStringExtra(EXTRA_VERSION_NAME).orEmpty().ifBlank { "Baharu" }
        val fileName = intent?.getStringExtra(EXTRA_FILE_NAME).orEmpty()
            .ifBlank { "Snap30-v$versionName-signed.apk" }
        val expectedSize = intent?.getLongExtra(EXTRA_EXPECTED_SIZE, -1L) ?: -1L
        val expectedSha256 = intent?.getStringExtra(EXTRA_EXPECTED_SHA256).orEmpty().trim().lowercase()

        if (apkUrl.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Halang muat turun bertindih jika pengguna tekan butang lebih sekali
        if (!isRunning.compareAndSet(false, true)) {
            return START_NOT_STICKY
        }

        val initialNotification = NotificationHelper.buildUpdateProgressNotification(
            context = this,
            versionName = versionName,
            downloadedBytes = 0L,
            totalBytes = expectedSize,
            indeterminate = expectedSize <= 0L
        )

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NotificationHelper.NOTIF_ID_UPDATE_PROGRESS,
            initialNotification,
            fgsType
        )

        downloadJob = serviceScope.launch {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Snap30:UpdateDownloadWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(15 * 60 * 1000L) // Had keselamatan maksimum 15 minit
            }

            try {
                performCleanDownloadAndInstall(
                    apkUrl = apkUrl,
                    versionName = versionName,
                    fileName = fileName,
                    expectedSizeBytes = expectedSize,
                    expectedSha256 = expectedSha256
                )
            } catch (e: Exception) {
                val msg = e.localizedMessage?.ifBlank { null }
                    ?: "Muat turun terganggu. Sila cuba lagi."
                UpdateProgressBus.update(UpdateDownloadState.Failed(msg))
                NotificationHelper.showUpdateFailedNotification(applicationContext, msg)
            } finally {
                if (wakeLock.isHeld) {
                    runCatching { wakeLock.release() }
                }
                isRunning.set(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        downloadJob?.cancel()
        serviceScope.cancel()
        isRunning.set(false)
        super.onDestroy()
    }

    private fun performCleanDownloadAndInstall(
        apkUrl: String,
        versionName: String,
        fileName: String,
        expectedSizeBytes: Long,
        expectedSha256: String
    ) {
        val updatesDir = File(cacheDir, "updates").apply { mkdirs() }

        // 1. Wajib bersihkan semua APK/tmp lama supaya tiada fail berganda atau baki cache
        updatesDir.listFiles()?.forEach { old ->
            runCatching { old.delete() }
        }

        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tempFile = File(updatesDir, "$safeName.download")
        val finalFile = File(updatesDir, safeName)

        UpdateProgressBus.update(
            UpdateDownloadState.Downloading(
                versionName = versionName,
                downloadedBytes = 0L,
                totalBytes = expectedSizeBytes.coerceAtLeast(0L)
            )
        )

        val conn = openConnectionFollowingRedirects(apkUrl)
        try {
            val contentLength = conn.contentLengthLong
            val totalBytes = when {
                expectedSizeBytes > 0L -> expectedSizeBytes
                contentLength > 0L -> contentLength
                else -> -1L
            }

            // Semak awal jika Content-Length pelayan bercanggah dengan saiz rasmi GitHub
            if (expectedSizeBytes > 0L && contentLength > 0L && contentLength != expectedSizeBytes) {
                throw IllegalStateException(
                    "Saiz fail pelayan (${FormatUtils.formatFileSize(contentLength)}) tidak sepadan " +
                        "dengan saiz rasmi GitHub (${FormatUtils.formatFileSize(expectedSizeBytes)})."
                )
            }

            var downloaded = 0L
            var lastUiNotifyAt = 0L
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            conn.inputStream.use { input ->
                // Mod overwrite (append = false) supaya saiz fail 100% tepat
                FileOutputStream(tempFile, false).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastUiNotifyAt >= 350L || (totalBytes > 0L && downloaded >= totalBytes)) {
                            lastUiNotifyAt = now
                            UpdateProgressBus.update(
                                UpdateDownloadState.Downloading(
                                    versionName = versionName,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes.coerceAtLeast(0L)
                                )
                            )
                            val notif = NotificationHelper.buildUpdateProgressNotification(
                                context = applicationContext,
                                versionName = versionName,
                                downloadedBytes = downloaded,
                                totalBytes = totalBytes,
                                indeterminate = totalBytes <= 0L
                            )
                            nm.notify(NotificationHelper.NOTIF_ID_UPDATE_PROGRESS, notif)
                        }
                    }
                    output.flush()
                    output.fd.sync()
                }
            }

            // 2. Pengesahan Integriti Saiz & SHA-256
            UpdateProgressBus.update(UpdateDownloadState.Verifying(versionName))

            val actualSize = tempFile.length()
            if (actualSize <= 0L) {
                tempFile.delete()
                throw IllegalStateException("Fail APK yang dimuat turun kosong.")
            }

            if (expectedSizeBytes > 0L && actualSize != expectedSizeBytes) {
                tempFile.delete()
                throw IllegalStateException(
                    "Pengesahan saiz gagal: diterima ${FormatUtils.formatFileSize(actualSize)}, " +
                        "sepatutnya ${FormatUtils.formatFileSize(expectedSizeBytes)}."
                )
            }

            if (expectedSha256.isNotBlank()) {
                val actualSha = computeSha256(tempFile)
                if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                    tempFile.delete()
                    throw IllegalStateException("Pengesahan integriti SHA-256 APK gagal. Muat turun dibatalkan.")
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            // 3. Sedia dipasang: kemas kini UI, hantar notifikasi pasang, dan terus lancarkan installer
            UpdateProgressBus.update(
                UpdateDownloadState.ReadyToInstall(
                    versionName = versionName,
                    apkPath = finalFile.absolutePath,
                    apkSizeBytes = finalFile.length()
                )
            )

            val installIntent = createInstallApkIntent(applicationContext, finalFile)
            NotificationHelper.showUpdateReadyNotification(
                context = applicationContext,
                versionName = versionName,
                apkSizeBytes = finalFile.length(),
                installIntent = installIntent
            )

            // Terus arah pasang ke sistem pemasang telefon
            runCatching {
                startActivity(installIntent)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnectionFollowingRedirects(startUrl: String): HttpURLConnection {
        var currentUrl = startUrl
        var hops = 0
        while (hops < 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "Snap30-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Pautan muat turun ubah hala tidak sah.")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                hops++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("Pelayan memulangkan ralat HTTP $code.")
            }
            return conn
        }
        throw IllegalStateException("Terlalu banyak ubah hala semasa memuat turun APK.")
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val isRunning = AtomicBoolean(false)

        private const val ACTION_START = "com.muz.snap30.updater.ACTION_START"
        private const val ACTION_CANCEL = "com.muz.snap30.updater.ACTION_CANCEL"
        private const val EXTRA_APK_URL = "extra_apk_url"
        private const val EXTRA_VERSION_NAME = "extra_version_name"
        private const val EXTRA_FILE_NAME = "extra_file_name"
        private const val EXTRA_EXPECTED_SIZE = "extra_expected_size"
        private const val EXTRA_EXPECTED_SHA256 = "extra_expected_sha256"

        fun startDownload(context: Context, info: RemoteUpdateInfo) {
            val intent = Intent(context, UpdateDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_APK_URL, info.apkUrl)
                putExtra(EXTRA_VERSION_NAME, info.versionName)
                putExtra(EXTRA_FILE_NAME, info.fileName)
                putExtra(EXTRA_EXPECTED_SIZE, info.expectedSizeBytes)
                putExtra(EXTRA_EXPECTED_SHA256, info.expectedSha256)
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun cancelDownload(context: Context) {
            val intent = Intent(context, UpdateDownloadService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.applicationContext.startService(intent)
        }

        fun createInstallApkIntent(context: Context, apkFile: File): Intent {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
