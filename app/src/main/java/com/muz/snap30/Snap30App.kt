package com.muz.snap30

import android.app.Application
import com.muz.snap30.data.ErrorLogger
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.worker.NotificationHelper
import com.muz.snap30.worker.ReminderScheduler

class Snap30App : Application() {

    lateinit var repository: ScanRepository
        private set

    override fun onCreate() {
        super.onCreate()
        ErrorLogger.init(this)

        repository = ScanRepository(this)
        repository.clearTemporaryCache()

        NotificationHelper.ensureChannels(this)
        ReminderScheduler.scheduleAll(this)
        ReminderScheduler.ensureRetentionWorkScheduled(this)
    }
}
