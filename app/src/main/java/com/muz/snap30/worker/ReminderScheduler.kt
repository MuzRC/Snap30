package com.muz.snap30.worker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.data.SettingsStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

data class PermissionHealthStatus(
    val hasNotification: Boolean,
    val hasExactAlarm: Boolean,
    val isBatteryUnrestricted: Boolean,
    val canInstallApk: Boolean
) {
    val isReminderHealthy: Boolean
        get() = hasNotification && hasExactAlarm && isBatteryUnrestricted
}

/**
 * Mengurus penjadualan tepat AlarmManager untuk peringatan pagi 06:00, 07:00, dan 08:00,
 * kerja harian WorkManager untuk amaran >30 hari, serta semakan Kesihatan Peringatan.
 */
object ReminderScheduler {

    val REMINDER_HOURS = listOf(6, 7, 8)
    const val EXTRA_REMINDER_HOUR = "extra_reminder_hour"
    private const val RETENTION_WORK_NAME = "snap30_daily_retention_check"

    fun checkPermissionHealth(context: Context): PermissionHealthStatus {
        val hasNotif = NotificationHelper.hasPostNotificationPermission(context)

        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val hasExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(context.packageName)

        val canInstall = context.packageManager.canRequestPackageInstalls()

        return PermissionHealthStatus(
            hasNotification = hasNotif,
            hasExactAlarm = hasExact,
            isBatteryUnrestricted = batteryOk,
            canInstallApk = canInstall
        )
    }

    /**
     * Jadualkan semua slot 06:00, 07:00, 08:00.
     * - Jika hari ini sudah ada gambar (termasuk Gambar Awal disimpan malam sebelumnya),
     *   baki slot hari ini terus dibatalkan dan dijadualkan untuk hari esok.
     * - Jika peringatan dimatikan dalam Tetapan, semua alarm dibatalkan.
     */
    fun scheduleAll(context: Context) {
        val appContext = context.applicationContext
        val settings = SettingsStore(appContext).current
        if (!settings.reminderEnabled) {
            cancelAll(appContext)
            return
        }

        val repo = ScanRepository(appContext)
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val hasToday = repo.hasScanForDate(today)

        if (hasToday) {
            NotificationHelper.cancelDailyScanReminder(appContext)
        }

        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val zone = ZoneId.systemDefault()

        for (hour in REMINDER_HOURS) {
            var targetDate = today
            var targetTime = targetDate.atTime(hour, 0, 0)

            // Jika masa sudah berlalu ATAU gambar hari ini sudah ada, anjak ke hari esok
            if (!targetTime.isAfter(now) || hasToday) {
                targetDate = today.plusDays(1)
                targetTime = targetDate.atTime(hour, 0, 0)
            }

            // Jika gambar awal untuk esok juga sudah ada, anjak sehari lagi (maksimum 7 hari semakan)
            var guard = 0
            while (repo.hasScanForDate(targetDate) && guard < 7) {
                targetDate = targetDate.plusDays(1)
                targetTime = targetDate.atTime(hour, 0, 0)
                guard++
            }

            val triggerAtMillis = targetTime.atZone(zone).toInstant().toEpochMilli()
            val pi = buildPendingIntent(appContext, hour)

            scheduleExactOrFallback(am, triggerAtMillis, pi)
        }
    }

    fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (hour in REMINDER_HOURS) {
            val pi = buildPendingIntent(appContext, hour)
            am.cancel(pi)
            pi.cancel()
        }
        NotificationHelper.cancelDailyScanReminder(appContext)
    }

    /**
     * Dipanggil sebaik pengguna selesai simpan gambar.
     * Jika tarikh disimpan ialah hari ini (atau esok), jadual pagi dikemas kini serta-merta.
     */
    fun onScanSaved(context: Context, savedDate: LocalDate) {
        val today = LocalDate.now()
        if (savedDate == today) {
            NotificationHelper.cancelDailyScanReminder(context)
        }
        if (savedDate == today || savedDate == today.plusDays(1)) {
            scheduleAll(context)
        }
    }

    fun ensureRetentionWorkScheduled(context: Context) {
        val request = PeriodicWorkRequestBuilder<RetentionWorker>(24, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            RETENTION_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    private fun scheduleExactOrFallback(
        am: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent
    ) {
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }

        if (canExact) {
            runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }.onFailure {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    private fun buildPendingIntent(context: Context, hour: Int): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(EXTRA_REMINDER_HOUR, hour)
        }
        return PendingIntent.getBroadcast(
            context,
            3000 + hour,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
