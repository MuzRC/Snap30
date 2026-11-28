package com.muz.snap30.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.muz.snap30.data.AppErrorLogger

/**
 * Memulihkan jadual peringatan 06:00-08:00 dan kerja semakan >30 hari secara automatik
 * selepas telefon dimulakan semula, zon masa berubah, atau selepas app dikemaskini.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val allowed = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        )
        if (action !in allowed) return

        // Elak akses storan CE sebelum pengguna membuka kunci skrin selepas restart
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (um != null && !um.isUserUnlocked) return

        AppErrorLogger.init(context)
        runCatching {
            NotificationHelper.ensureChannels(context)
            ReminderScheduler.scheduleAll(context)
            ReminderScheduler.ensureRetentionWorkScheduled(context)
        }.onFailure { err ->
            AppErrorLogger.logError("BOOT", "Gagal memulihkan jadual peringatan selepas acara sistem ($action).", err)
        }
    }
}
