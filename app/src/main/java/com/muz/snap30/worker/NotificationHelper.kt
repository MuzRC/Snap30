package com.muz.snap30.worker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.muz.snap30.MainActivity
import com.muz.snap30.R
import com.muz.snap30.data.FormatUtils
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Mengurus semua saluran dan notifikasi Snap30:
 * 1) Peringatan Pagi 06:00-08:00: High Priority (heads-up) dengan bunyi notifikasi biasa yang lembut
 * 2) Peringatan >30 Hari: saluran berasingan, hanya maklumkan untuk pengesahan padam manual
 * 3) Progres & Pemasangan Update APK: muat turun latar belakang walaupun skrin padam
 */
object NotificationHelper {

    const val ACTION_QUICK_SCAN = "com.muz.snap30.ACTION_QUICK_SCAN"
    const val EXTRA_OPEN_EXPIRED = "extra_open_expired"

    const val CHANNEL_SCAN_REMINDER = "snap30_daily_scan_reminder"
    const val CHANNEL_RETENTION = "snap30_retention_30d"
    const val CHANNEL_UPDATE_PROGRESS = "snap30_update_progress"
    const val CHANNEL_UPDATE_READY = "snap30_update_ready"

    const val NOTIF_ID_SCAN_REMINDER = 1001
    const val NOTIF_ID_RETENTION = 1002
    const val NOTIF_ID_UPDATE_PROGRESS = 1003
    const val NOTIF_ID_UPDATE_READY = 1004

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // 1. Peringatan Scan 06:00-08:00: High Priority + ping notifikasi biasa (bukan bunyi alarm)
        val gentleSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val soundAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val scanChannel = NotificationChannel(
            CHANNEL_SCAN_REMINDER,
            "Peringatan Scan Harian (06:00–08:00)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Peringatan lembut setiap 1 jam dari 06:00 hingga 08:00 pagi jika borang hari ini belum discan."
            setSound(gentleSoundUri, soundAttrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 180L, 120L, 180L)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // 2. Peringatan Dokumen >30 Hari (tiada auto-padam)
        val retentionChannel = NotificationChannel(
            CHANNEL_RETENTION,
            "Peringatan Rekod >30 Hari",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Makluman apabila terdapat gambar melebihi 30 hari untuk disemak dan dipadam secara manual."
        }

        // 3. Muat Turun Update di Latar Belakang (senyap supaya tidak mengacau semasa skrin padam)
        val updateProgressChannel = NotificationChannel(
            CHANNEL_UPDATE_PROGRESS,
            "Muat Turun Kemaskini",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Menunjukkan kemajuan muat turun APK kemaskini Snap30 di latar belakang."
            setSound(null, null)
            enableVibration(false)
        }

        // 4. Kemaskini Sedia Dipasang
        val updateReadyChannel = NotificationChannel(
            CHANNEL_UPDATE_READY,
            "Kemaskini Sedia Dipasang",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Makluman sebaik APK kemaskini selesai dimuat turun dan disahkan untuk dipasang."
            setSound(gentleSoundUri, soundAttrs)
        }

        nm.createNotificationChannel(scanChannel)
        nm.createNotificationChannel(retentionChannel)
        nm.createNotificationChannel(updateProgressChannel)
        nm.createNotificationChannel(updateReadyChannel)
    }

    fun hasPostNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showDailyScanReminder(context: Context, date: LocalDate, triggerHour: Int) {
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)

        val dateText = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH))
        val hourTag = String.format(Locale.ENGLISH, "%02d:00", triggerHour)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPi = PendingIntent.getActivity(
            context,
            2001,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val quickScanIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_QUICK_SCAN
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val quickScanPi = PendingIntent.getActivity(
            context,
            2002,
            quickScanIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subtitle = when (triggerHour) {
            8 -> "Peringatan terakhir pagi ini ($hourTag). Tekan untuk terus scan borang $dateText."
            7 -> "Ulangan $hourTag: Gambar borang $dateText masih belum disimpan."
            else -> "Gambar borang hari ini ($dateText) belum ada. Tekan untuk terus scan."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_SCAN_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_snap30)
            .setContentTitle("Borang hari ini ($dateText) belum discan")
            .setContentText(subtitle)
            .setStyle(NotificationCompat.BigTextStyle().bigText(subtitle))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(openAppPi)
            .addAction(R.drawable.ic_stat_snap30, "Terus Scan", quickScanPi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_SCAN_REMINDER, notification)
    }

    fun cancelDailyScanReminder(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID_SCAN_REMINDER)
    }

    fun showRetentionReminder(context: Context, expiredCount: Int, totalBytes: Long, retentionDays: Int) {
        if (!hasPostNotificationPermission(context) || expiredCount <= 0) return
        ensureChannels(context)

        val sizeLabel = FormatUtils.formatFileSize(totalBytes)
        val openExpiredIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_EXPIRED, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            2003,
            openExpiredIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = "$expiredCount gambar borang sudah melebihi $retentionDays hari ($sizeLabel). " +
            "Tiada fail dipadam secara automatik — tekan untuk semak & sahkan padam."

        val notification = NotificationCompat.Builder(context, CHANNEL_RETENTION)
            .setSmallIcon(R.drawable.ic_stat_snap30)
            .setContentTitle("$expiredCount rekod sudah melebihi $retentionDays hari")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_RETENTION, notification)
    }

    fun cancelRetentionReminder(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID_RETENTION)
    }

    fun buildUpdateProgressNotification(
        context: Context,
        versionName: String,
        downloadedBytes: Long,
        totalBytes: Long,
        indeterminate: Boolean
    ): Notification {
        ensureChannels(context)

        val progressText = if (totalBytes > 0L) {
            val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
            "${FormatUtils.formatFileSize(downloadedBytes)} / ${FormatUtils.formatFileSize(totalBytes)} ($pct%)"
        } else {
            "Memuat turun: ${FormatUtils.formatFileSize(downloadedBytes)}"
        }

        val pctInt = if (totalBytes > 0L) {
            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }

        return NotificationCompat.Builder(context, CHANNEL_UPDATE_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_snap30)
            .setContentTitle("Muat turun Snap30 v$versionName")
            .setContentText(progressText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, pctInt, indeterminate)
            .build()
    }

    fun showUpdateReadyNotification(
        context: Context,
        versionName: String,
        apkSizeBytes: Long,
        installIntent: Intent
    ) {
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)

        val pi = PendingIntent.getActivity(
            context,
            2004,
            installIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sizeLabel = FormatUtils.formatFileSize(apkSizeBytes)
        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATE_READY)
            .setSmallIcon(R.drawable.ic_stat_snap30)
            .setContentTitle("Snap30 v$versionName sedia dipasang")
            .setContentText("Muat turun selesai & disahkan ($sizeLabel). Tekan untuk terus pasang.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .addAction(R.drawable.ic_stat_snap30, "Pasang Sekarang", pi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_UPDATE_READY, notification)
    }

    fun showUpdateFailedNotification(context: Context, errorMessage: String) {
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)

        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATE_READY)
            .setSmallIcon(R.drawable.ic_stat_snap30)
            .setContentTitle("Muat turun kemaskini gagal")
            .setContentText(errorMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(errorMessage))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_UPDATE_READY, notification)
    }
}
