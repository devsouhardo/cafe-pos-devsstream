package com.devsstream.cafepos.data.catalog

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.devsstream.cafepos.domain.Catalog
import kotlinx.coroutines.flow.Flow

/** The last catalog that loaded successfully. There is only ever one row. */
@Entity(tableName = "catalog_cache")
data class CatalogCache(val catalog: Catalog, @PrimaryKey val id: Int = 1)

@Dao
interface CatalogDao {
    @Upsert
    suspend fun save(cache: CatalogCache)

    @Query("SELECT * FROM catalog_cache")
    fun observe(): Flow<CatalogCache?>
}
