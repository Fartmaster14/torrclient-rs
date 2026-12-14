package com.torrclient.rs.tvhome

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.torrclient.rs.App
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TvChannelSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? App ?: return Result.success()
        val container = runCatching { app.appContainer }.getOrNull() ?: return Result.success()
        return workMutex.withLock {
            try {
                try {
                    container.torrentRepository.refreshTorrents()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
                val synced = container.tvChannelSyncManager.syncChannelFromCache()
                if (synced) Result.success() else Result.retry()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                Result.retry()
            }
        }
    }

    companion object {
        private val workMutex = Mutex()
        private const val PERIODIC_WORK_NAME = "tv_channel_periodic_sync"
        private const val IMMEDIATE_WORK_NAME = "tv_channel_immediate_sync"

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<TvChannelSyncWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req,
            )
        }

        fun enqueueImmediate(context: Context) {
            val req = OneTimeWorkRequestBuilder<TvChannelSyncWorker>().build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                req,
            )
        }
    }
}
