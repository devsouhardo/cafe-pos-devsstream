package com.devsstream.cafepos.di

import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.setup.SetupCheckDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): CafePosDatabase =
        Room.databaseBuilder(context, CafePosDatabase::class.java, "cafe-pos.db").build()

    @Provides
    fun setupCheckDao(database: CafePosDatabase): SetupCheckDao = database.setupCheckDao()

    @Provides
    fun workManager(@ApplicationContext context: Context): WorkManager =
        WorkManager.getInstance(context)
}
