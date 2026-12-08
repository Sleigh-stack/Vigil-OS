package dev.vigil.os.backend.automate

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.vigil.os.VigilApplication
import java.util.concurrent.TimeUnit

/**
 * Quiet daily upkeep: re-scans installed apps on-device, refreshes stored
 * findings, and lets the home screen's suggestions reflect current facts.
 * No user interaction, no network — runs whenever the device is idle-ish.
 */
class DailyAppCheckWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VigilApplication ?: return Result.failure()
        val container = app.container
        return try {
            val inventory = container.inventorySource.snapshot()
            val report = container.appSecurityAnalyzer.scanAll(inventory)
            val events = container.appSecurityAnalyzer.toEvents(report)
            container.eventStore.addAll(events)
            container.settings.setLastAppCheckAt(System.currentTimeMillis())
            container.logger.info(TAG, "Daily app check: ${report.appsScanned} apps, ${report.findings.size} findings")
            Result.success()
        } catch (e: Exception) {
            container.logger.warn(TAG, "Daily app check failed; will retry", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "DailyAppCheck"
        private const val WORK_NAME = "vigil-daily-app-check"

        /** Idempotent scheduling; call from Application.onCreate. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DailyAppCheckWorker>(24, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
