package com.devsstream.cafepos

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.devsstream.cafepos.data.sync.UploadScheduler
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@HiltAndroidApp
class CafePosApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    /** Lazy, because it creates WorkManager, which needs [workerFactory] to be set first. */
    @Inject
    lateinit var uploads: Lazy<UploadScheduler>

    override fun onCreate() {
        super.onCreate()
        CoroutineScope(Dispatchers.Default).launch { uploads.get().watchQueue() }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
