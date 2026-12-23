package com.devsstream.cafepos.data.order

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.Tender

// Decision D6 describes this schema. Money is in poisha, times are server epoch milliseconds.
// Names and prices are copied from the catalog, so a later catalog cannot change an old sale.

@Entity(
    tableName = "orders",
    indices = [
        Index("clientOrderId", unique = true),
        Index("businessDate", "receiptSequence", unique = true),
        Index("serverOrderNo", unique = true),
    ],
)
data class OrderEntity(
    /** Orders are uploaded in the order of this id. */
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientOrderId: String,
    val status: OrderStatus,
    val catalogVersion: Int,
    val createdAt: Long,

    val cheapestFreeDiscount: Long,
    val happyHourDiscount: Long,
    val subtotal: Long,
    val couponCode: String?,
    val orderDiscountId: String?,
    val orderDiscount: Long,
    val vat: Long,
    val payable: Long,

    // Null until the order is paid.
    val paidAt: Long? = null,
    /** Asia/Dhaka day, as yyyy-MM-dd. */
    val businessDate: String? = null,
    /** Counts from 1 on each [businessDate]. */
    val receiptSequence: Int? = null,

    val uploadFailures: Int = 0,
    val serverOrderNo: String? = null,
)

@Entity(
    tableName = "order_lines",
    foreignKeys = [ForeignKey(OrderEntity::class, ["id"], ["orderId"])],
    indices = [Index("orderId", "position", unique = true)],
)
data class OrderLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long,
    val position: Int,
    val productId: String,
    val productName: String,
    val category: String,
    val basePrice: Long,
    @Embedded(prefix = "size_") val size: OrderLineSize?,
    val quantity: Int,
    val unitPrice: Long,
    val lineTotal: Long,
)

data class OrderLineSize(val id: String, val name: String, val extraPrice: Long)

@Entity(
    tableName = "order_line_options",
    primaryKeys = ["lineId", "optionId"],
    foreignKeys = [ForeignKey(OrderLineEntity::class, ["id"], ["lineId"])],
)
data class OrderLineOptionEntity(
    val lineId: Long,
    val optionId: String,
    val name: String,
    val price: Long,
    val quantity: Int,
)

@Entity(
    tableName = "payments",
    foreignKeys = [ForeignKey(OrderEntity::class, ["id"], ["orderId"])],
    indices = [Index("orderId"), Index("cardRef", unique = true)],
)
data class PaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long,
    val tender: Tender,
    val status: PaymentStatus,
    /** The part of the payable this covers, without change. */
    val amount: Long,
    val createdAt: Long,
    val cashTendered: Long? = null,
    /** One charge attempt. Never reused, not even after a decline. */
    val cardRef: String? = null,
    val cardAuthCode: String? = null,
    val declineReason: String? = null,
)

data class OrderLineWithOptions(
    @Embedded val line: OrderLineEntity,
    @Relation(parentColumn = "id", entityColumn = "lineId") val options: List<OrderLineOptionEntity>,
)

data class OrderWithDetails(
    @Embedded val order: OrderEntity,
    @Relation(entity = OrderLineEntity::class, parentColumn = "id", entityColumn = "orderId")
    val lines: List<OrderLineWithOptions>,
    @Relation(parentColumn = "id", entityColumn = "orderId") val payments: List<PaymentEntity>,
)
