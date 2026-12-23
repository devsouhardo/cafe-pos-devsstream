package com.devsstream.cafepos.di

import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.api.CafeApi
import com.devsstream.cafepos.data.api.ClockUpdatingApi
import com.devsstream.cafepos.data.catalog.CatalogDao
import com.devsstream.cafepos.data.fake.FakeCafeApi
import com.devsstream.cafepos.data.fake.FakeServerClock
import com.devsstream.cafepos.data.order.OrderDao
import com.devsstream.cafepos.data.time.AndroidDeviceClock
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.terminal.LegacyCardTerminal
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
        Room.databaseBuilder(context, CafePosDatabase::class.java, "cafe-pos.db")
            // Version 1 only held the setup check, so there are no sales to lose.
            .fallbackToDestructiveMigrationFrom(dropAllTables = true, 1)
            .build()

    @Provides
    fun catalogDao(database: CafePosDatabase): CatalogDao = database.catalogDao()

    @Provides
    fun orderDao(database: CafePosDatabase): OrderDao = database.orderDao()

    @Provides
    fun deviceClock(@ApplicationContext context: Context): DeviceClock = AndroidDeviceClock(context)

    @Provides
    @Singleton
    fun fakeCafeApi(clock: FakeServerClock): FakeCafeApi = FakeCafeApi(clock)

    @Provides
    @Singleton
    fun cafeApi(server: FakeCafeApi, clock: ServerClock): CafeApi = ClockUpdatingApi(server, clock)

    /** One for the whole app, because it only remembers the charges made through the same instance. */
    @Provides
    @Singleton
    fun legacyCardTerminal(): LegacyCardTerminal = LegacyCardTerminal()

    @Provides
    fun workManager(@ApplicationContext context: Context): WorkManager =
        WorkManager.getInstance(context)
}
