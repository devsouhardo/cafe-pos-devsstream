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

    /** Does nothing unless the order is FAILED, so repeated taps count once. See decision D2. */
    @Query(
        "UPDATE orders SET status = 'PENDING_SYNC', uploadFailures = 0 " +
            "WHERE clientOrderId = :clientOrderId AND status = 'FAILED'",
    )
    suspend fun retryUpload(clientOrderId: String)

    /** Paid orders that the server has not confirmed. */
    @Query("SELECT COUNT(*) FROM orders WHERE status IN ('PENDING_SYNC', 'FAILED')")
    fun observeUnsyncedCount(): Flow<Int>

    /** Every saved order, newest first. */
    @Query("SELECT * FROM orders ORDER BY id DESC")
    fun observeHistory(): Flow<List<OrderEntity>>

    @Transaction
    @Query("SELECT * FROM orders WHERE clientOrderId = :clientOrderId")
    fun observe(clientOrderId: String): Flow<OrderWithDetails?>

    /** The paid orders of one day, by receipt. An order has no business date until it is paid. */
    @Transaction
    @Query("SELECT * FROM orders WHERE businessDate = :businessDate ORDER BY receiptSequence")
    fun observeSales(businessDate: String): Flow<List<OrderWithDetails>>

    /**
     * The totals of one day. Lines and payments are added up apart from each other and from the
     * orders, because joining them would count an order once per line and payment. See decision D6.
     */
    @Query(
        """
        WITH sales AS (SELECT id, status, payable FROM orders WHERE businessDate = :businessDate),
        tenders AS (
            SELECT tender, amount FROM payments
            WHERE status = 'APPROVED' AND orderId IN (SELECT id FROM sales)
        ),
        top AS (
            SELECT productName, SUM(quantity) AS units FROM order_lines
            WHERE orderId IN (SELECT id FROM sales)
            GROUP BY productId ORDER BY units DESC, productName LIMIT 1
        )
        SELECT
            (SELECT COUNT(*) FROM sales) AS orders,
            (SELECT COALESCE(SUM(payable), 0) FROM sales) AS payable,
            (SELECT COALESCE(SUM(amount), 0) FROM tenders WHERE tender = 'CASH') AS cash,
            (SELECT COALESCE(SUM(amount), 0) FROM tenders WHERE tender = 'CARD') AS card,
            (SELECT COUNT(*) FROM sales WHERE status IN ('PENDING_SYNC', 'FAILED')) AS unsynced,
            (SELECT productName FROM top) AS topItem,
            (SELECT units FROM top) AS topItemUnits
        """,
    )
    fun observeSummary(businessDate: String): Flow<DailySummary>
}
