package com.devsstream.cafepos.data.sync

import android.content.Context
import android.database.SQLException
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.devsstream.cafepos.data.order.OrderDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/** Has WorkManager run [UploadWorker] whenever paid orders are waiting and there is a network. */
@Singleton
class UploadScheduler @Inject constructor(
    private val workManager: WorkManager,
    private val dao: OrderDao,
) {
    /**
     * Schedules an upload for orders left from before the app started, and then for each new one.
     * Never returns.
     */
    suspend fun watchQueue() {
        dao.observeLastUpload().distinctUntilChanged().filterNotNull().collect { schedule() }
    }

    /**
     * Adds a run after those already scheduled, so runs never overlap. Keeping only the existing run
     * could miss an order that is paid just as that run finds the queue empty.
     */
    fun schedule(delaySeconds: Long = 0) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, FIRST_RETRY_SECONDS, TimeUnit.SECONDS)
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    companion object {
        const val WORK_NAME = "upload-orders"
        const val FIRST_RETRY_SECONDS = 10L
    }
}

@HiltWorker
class UploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val uploader: OrderUploader,
    private val scheduler: UploadScheduler,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val result = try {
            uploader.uploadPending()
        } catch (_: SQLException) {
            // The reply could not be saved. Sending the order again is safe.
            UploadResult.FAILED
        }
        return when (result) {
            UploadResult.QUEUE_EMPTY -> Result.success()
            UploadResult.FAILED -> Result.retry()
            UploadResult.FAILED_AFTER_PROGRESS -> {
                // The server is working, so go on with a new run, whose delay starts small again.
                // The delay of this run would keep doubling, up to hours in a long queue.
                scheduler.schedule(UploadScheduler.FIRST_RETRY_SECONDS)
                Result.success()
            }
        }
    }
}
