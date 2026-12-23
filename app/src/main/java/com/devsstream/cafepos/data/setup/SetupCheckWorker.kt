package com.devsstream.cafepos.data.setup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Writes one row to Room, which proves that WorkManager, Hilt and Room work together. */
@HiltWorker
class SetupCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val dao: SetupCheckDao,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        dao.save(SetupCheck())
        return Result.success()
    }
}
