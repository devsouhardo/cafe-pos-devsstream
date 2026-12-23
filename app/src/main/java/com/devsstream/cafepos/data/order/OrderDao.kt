package com.devsstream.cafepos.data.order

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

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

    @Update
    suspend fun update(order: OrderEntity)

    @Update
    suspend fun update(payment: PaymentEntity)

    @Query("SELECT * FROM payments WHERE cardRef = :cardRef")
    suspend fun findPayment(cardRef: String): PaymentEntity?

    @Query("SELECT clientOrderId FROM orders WHERE id = :orderId")
    suspend fun clientOrderId(orderId: Long): String

    @Query("SELECT MAX(receiptSequence) FROM orders WHERE businessDate = :businessDate")
    suspend fun lastReceiptSequence(businessDate: String): Int?

    /** Orders whose payment was interrupted, oldest first. */
    @Transaction
    @Query("SELECT * FROM orders WHERE status = 'AWAITING_PAYMENT' ORDER BY id")
    suspend fun findUnfinished(): List<OrderWithDetails>

    /** The next order to upload. */
    @Transaction
    @Query("SELECT * FROM orders WHERE status = 'PENDING_SYNC' ORDER BY id LIMIT 1")
    suspend fun findNextUpload(): OrderWithDetails?

    /** The last order in the upload queue, or null when the queue is empty. */
    @Query("SELECT MAX(id) FROM orders WHERE status = 'PENDING_SYNC'")
    fun observeLastUpload(): Flow<Long?>

    /** The paid orders of one day, by receipt. An order has no business date until it is paid. */
    @Transaction
    @Query("SELECT * FROM orders WHERE businessDate = :businessDate ORDER BY receiptSequence")
    fun observeSales(businessDate: String): Flow<List<OrderWithDetails>>
}
