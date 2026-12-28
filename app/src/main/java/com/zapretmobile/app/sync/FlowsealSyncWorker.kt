package com.zapretmobile.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.data.AppSettingsRepository
import java.util.concurrent.TimeUnit

class FlowsealSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settingsRepo = AppSettingsRepository(applicationContext)
        val syncManager = FlowsealSyncManager(applicationContext, settingsRepo)
        syncManager.ensureBundledListsExtracted()

        return when (val res = syncManager.syncFromGitHub(force = false)) {
            is SyncResult.Updated -> {
                AppLogger.i("WORK", "Фоновое автообновление Flowseal успешно (${res.commitSha.take(7)})")
                Result.success()
            }
            is SyncResult.UpToDate -> {
                AppLogger.i("WORK", "Фоновая проверка: списки Flowseal актуальны")
                Result.success()
            }
            is SyncResult.Error -> {
                AppLogger.w("WORK", "Фоновое обновление Flowseal не удалось: ${res.message}")
                Result.retry()
            }
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "flowseal_daily_sync"

        fun schedule(context: Context, enabled: Boolean, wifiOnly: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                AppLogger.i("WORK", "Автообновление списков Flowseal отключено")
                return
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<FlowsealSyncWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
            AppLogger.i(
                "WORK",
                "Автообновление Flowseal запланировано (раз в 24 ч, ${if (wifiOnly) "только Wi-Fi" else "любая сеть"})"
            )
        }
    }
}
