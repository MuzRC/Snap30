package com.muz.snap30.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.muz.snap30.data.AppErrorLogger
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.data.SettingsStore
import java.time.LocalDate

/**
 * Pekerja latar belakang harian untuk mengira rekod melebihi 30 hari (tidak termasuk yang di-Pin).
 * PENTING: Kelas ini TIDAK PERNAH memadam fail secara automatik — hanya menghantar notifikasi
 * supaya pengguna sendiri menyemak dan menekan butang pengesahan padam.
 */
class RetentionWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        AppErrorLogger.init(applicationContext)
        return runCatching {
            val settings = SettingsStore(applicationContext).current
            val repo = ScanRepository(applicationContext)
            val expired = repo.getExpiredUnpinnedRecords(
                today = LocalDate.now(),
                retentionDays = settings.retentionDays
            )

            if (expired.isNotEmpty()) {
                val totalBytes = expired.sumOf { it.fileSizeBytes }
                NotificationHelper.showRetentionReminder(
                    context = applicationContext,
                    expiredCount = expired.size,
                    totalBytes = totalBytes,
                    retentionDays = settings.retentionDays
                )
            } else {
                NotificationHelper.cancelRetentionReminder(applicationContext)
            }

            ReminderScheduler.scheduleAll(applicationContext)
            Result.success()
        }.getOrElse { err ->
            AppErrorLogger.logError("RETENTION", "Semakan latar belakang rekod >30 hari gagal.", err)
            Result.retry()
        }
    }
}
