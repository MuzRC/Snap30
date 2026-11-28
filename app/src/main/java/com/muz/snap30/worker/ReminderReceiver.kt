package com.muz.snap30.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.data.SettingsStore
import java.time.LocalDate
import java.time.LocalTime

/**
 * Penerima siaran AlarmManager tepat jam 06:00, 07:00, dan 08:00.
 * Menyemak storan private terlebih dahulu — jika gambar hari ini sudah wujud
 * (termasuk yang disimpan awal malam semalam), ia kekal senyap sepenuhnya.
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val settings = SettingsStore(appContext).current
        if (!settings.reminderEnabled) {
            ReminderScheduler.cancelAll(appContext)
            return
        }

        val scheduledHour = intent.getIntExtra(ReminderScheduler.EXTRA_REMINDER_HOUR, 6)
        val today = LocalDate.now()
        val nowTime = LocalTime.now()
        val repo = ScanRepository(appContext)

        // Pastikan hanya bunyi dalam tetingkap 06:00 hingga 08:25 pagi (elak bunyi lewat jika OS tangguh)
        val withinMorningWindow = !nowTime.isBefore(LocalTime.of(5, 55)) &&
            !nowTime.isAfter(LocalTime.of(8, 25))

        if (repo.hasScanForDate(today)) {
            NotificationHelper.cancelDailyScanReminder(appContext)
        } else if (withinMorningWindow) {
            NotificationHelper.showDailyScanReminder(appContext, today, scheduledHour)
        }

        // Jadualkan semula slot seterusnya (07:00, 08:00, atau esok 06:00)
        ReminderScheduler.scheduleAll(appContext)
    }
}
