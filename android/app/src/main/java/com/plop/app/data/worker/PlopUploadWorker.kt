package com.plop.app.data.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.plop.app.data.api.ApiError
import com.plop.app.data.api.Unreachable
import com.plop.app.data.repo.PlopRepository
import java.util.concurrent.TimeUnit

class PlopWorkerFactory(
    private val repository: PlopRepository,
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        PlopUploadWorker::class.java.name -> PlopUploadWorker(appContext, workerParameters, repository)
        else -> null
    }
}

/**
 * Drains offline-queued Plops in FIFO order using atomic pre-upload (`POST /files` then
 * `POST /jobs` with `external_id` idempotency) so wake webhooks never race file uploads.
 */
class PlopUploadWorker(
    appContext: Context,
    params: WorkerParameters,
    private val repository: PlopRepository,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val shouldRetry = repository.drainOutbox()
            if (shouldRetry) Result.retry() else Result.success()
        } catch (_: Unreachable) {
            Result.retry()
        } catch (e: ApiError) {
            if (e.status == 401 || e.status in 500..599) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val UNIQUE_NAME = "plop_outbox_upload"

        fun enqueue(context: Context) {
            val work = OneTimeWorkRequestBuilder<PlopUploadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                work,
            )
        }
    }
}
