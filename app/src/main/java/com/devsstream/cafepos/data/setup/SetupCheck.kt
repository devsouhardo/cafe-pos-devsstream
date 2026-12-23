package com.devsstream.cafepos.data.setup

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Placeholder table, until the order schema (decision D6) replaces it. */
@Entity(tableName = "setup_check")
data class SetupCheck(@PrimaryKey val id: Int = 1)

@Dao
interface SetupCheckDao {
    @Upsert
    suspend fun save(check: SetupCheck)

    @Query("SELECT EXISTS(SELECT 1 FROM setup_check)")
    fun observeDone(): Flow<Boolean>
}
