package com.devsstream.cafepos.data.order

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface OrderDao {
    @Insert
    suspend fun insert(order: OrderEntity): Long

    @Insert
    suspend fun insert(line: OrderLineEntity): Long

    @Insert
    suspend fun insertOptions(options: List<OrderLineOptionEntity>)

    @Insert
    suspend fun insert(payment: PaymentEntity): Long

    @Transaction
    @Query("SELECT * FROM orders WHERE clientOrderId = :clientOrderId")
    suspend fun find(clientOrderId: String): OrderWithDetails?
}
