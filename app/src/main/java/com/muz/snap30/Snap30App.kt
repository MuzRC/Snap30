package com.muz.snap30

import android.app.Application
import com.muz.snap30.data.AppErrorLogger
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.worker.NotificationHelper
import com.muz.snap30.worker.ReminderScheduler

class Snap30App : Application() {

    lateinit var repository: ScanRepository
        private set

    override fun onCreate() {
        super.onCreate()

        // Pasang sistem log ralat & penangkap crash global seawal mungkin
        AppErrorLogger.init(this)

        repository = ScanRepository(this)
        repository.clearTemporaryCache()

        runCatching {
            NotificationHelper.ensureChannels(this)
            ReminderScheduler.scheduleAll(this)
            ReminderScheduler.ensureRetentionWorkScheduled(this)
        }.onFailure { err ->
            AppErrorLogger.logError("APP_INIT", "Gagal memulakan saluran notifikasi atau jadual latar belakang.", err)
        }
    }
}
