package com.devsstream.cafepos.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.devsstream.cafepos.data.catalog.CatalogCache
import com.devsstream.cafepos.data.catalog.CatalogDao
import com.devsstream.cafepos.data.order.OrderDao
import com.devsstream.cafepos.data.order.OrderEntity
import com.devsstream.cafepos.data.order.OrderLineEntity
import com.devsstream.cafepos.data.order.OrderLineOptionEntity
import com.devsstream.cafepos.data.order.PaymentEntity
import com.devsstream.cafepos.domain.Catalog
import kotlinx.serialization.json.Json

@Database(
    entities = [
        CatalogCache::class,
        OrderEntity::class,
        OrderLineEntity::class,
        OrderLineOptionEntity::class,
        PaymentEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
@TypeConverters(CatalogConverter::class)
abstract class CafePosDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao
    abstract fun orderDao(): OrderDao
}

class CatalogConverter {
    @TypeConverter
    fun toJson(catalog: Catalog): String = Json.encodeToString(catalog)

    @TypeConverter
    fun fromJson(json: String): Catalog = Json.decodeFromString(json)
}
