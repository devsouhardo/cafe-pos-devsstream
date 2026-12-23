package com.devsstream.cafepos.data

import androidx.room.Database
import androidx.room.RoomDatabase
import com.devsstream.cafepos.data.setup.SetupCheck
import com.devsstream.cafepos.data.setup.SetupCheckDao

@Database(entities = [SetupCheck::class], version = 1, exportSchema = false)
abstract class CafePosDatabase : RoomDatabase() {
    abstract fun setupCheckDao(): SetupCheckDao
}
