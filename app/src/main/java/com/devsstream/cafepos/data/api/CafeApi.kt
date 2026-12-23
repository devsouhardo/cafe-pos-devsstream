package com.devsstream.cafepos.data.api

import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.Tender
import kotlinx.serialization.Serializable

/**
 * Money is in poisha, and every time is server time in epoch milliseconds.
 * Calls throw [java.io.IOException] when there is no reply, and [HttpException] on an error reply.
 */
interface CafeApi {

    suspend fun getCatalog(): CatalogResponse

    /**
     * Safe to repeat: the same [OrderRequest.clientOrderId] always gives the same server order.
     * An error does not prove that the order was not saved.
     */
    suspend fun postOrder(order: OrderRequest): OrderResponse
}

class HttpException(val code: Int) : Exception("HTTP $code")

@Serializable
data class CatalogResponse(val serverTime: Long, val catalog: Catalog)

@Serializable
data class OrderResponse(
    val serverOrderNo: String,
    val serverTime: Long,
    /** True when the server already had this order. */
    val duplicate: Boolean,
)

/** A paid order, with the prices the customer was charged. */
@Serializable
data class OrderRequest(
    val clientOrderId: String,
    val receiptNumber: String,
    val catalogVersion: Int,
    val createdAt: Long,
    val paidAt: Long,
    val lines: List<Line>,
    val breakdown: Breakdown,
    val payments: List<Payment>,
) {
    @Serializable
    data class Line(
        val productId: String,
        val productName: String,
        val category: String,
        val basePrice: Long,
        val size: Size?,
        val options: List<Option>,
        val quantity: Int,
        val unitPrice: Long,
        val lineTotal: Long,
    )

    @Serializable
    data class Size(val id: String, val name: String, val extraPrice: Long)

    @Serializable
    data class Option(val id: String, val name: String, val price: Long, val quantity: Int)

    @Serializable
    data class Breakdown(
        val cheapestFreeDiscount: Long,
        val happyHourDiscount: Long,
        val subtotal: Long,
        val couponCode: String?,
        /** Id of the promotion that won, or null when none applied. */
        val orderDiscountId: String?,
        val orderDiscount: Long,
        val vat: Long,
        val payable: Long,
    )

    @Serializable
    data class Payment(
        val tender: Tender,
        /** The part of the payable this covers, without change. */
        val amount: Long,
        /** Cash handed over. Null for a card. */
        val cashTendered: Long?,
        val cardRef: String?,
        val cardAuthCode: String?,
    )
}
