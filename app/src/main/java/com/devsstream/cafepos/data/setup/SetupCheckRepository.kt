package com.devsstream.cafepos.data.setup

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class SetupCheckRepository @Inject constructor(
    private val dao: SetupCheckDao,
    private val workManager: WorkManager,
) {
    val done: Flow<Boolean> = dao.observeDone()

    fun start() {
        workManager.enqueueUniqueWork(
            "setup-check",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SetupCheckWorker>().build(),
        )
    }
}
