package com.ledgerlog.finance.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ledgerlog.finance.widget.LedgerLogGlanceWidget
import java.util.concurrent.TimeUnit

/**
 * 100% Offline periodic Glance widget refresher (zero network constraints).
 */
class WidgetRefreshWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        runCatching { LedgerLogGlanceWidget.refreshAll(applicationContext) }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "ledgerlog_offline_widget_refresh"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(30, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
