package com.devsstream.cafepos.data.order

import com.devsstream.cafepos.data.api.OrderRequest
import com.devsstream.cafepos.domain.PaymentStatus

/** Receipt number such as T1-20261120-0001, or null while the order is unpaid. */
val OrderEntity.receiptNumber: String?
    get() {
        val date = businessDate ?: return null
        val sequence = receiptSequence ?: return null
        return "T1-${date.replace("-", "")}-${sequence.toString().padStart(4, '0')}"
    }

/** Builds the upload from saved values only, so a retry sends the same order. The order must be paid. */
fun OrderWithDetails.toRequest() = OrderRequest(
    clientOrderId = order.clientOrderId,
    receiptNumber = checkNotNull(order.receiptNumber) { "Order ${order.id} has no receipt number" },
    catalogVersion = order.catalogVersion,
    createdAt = order.createdAt,
    paidAt = checkNotNull(order.paidAt) { "Order ${order.id} is not paid" },
    lines = lines.sortedBy { it.line.position }.map { it.toRequest() },
    breakdown = OrderRequest.Breakdown(
        cheapestFreeDiscount = order.cheapestFreeDiscount,
        happyHourDiscount = order.happyHourDiscount,
        subtotal = order.subtotal,
        couponCode = order.couponCode,
        orderDiscountId = order.orderDiscountId,
        orderDiscount = order.orderDiscount,
        vat = order.vat,
        payable = order.payable,
    ),
    payments = payments.filter { it.status == PaymentStatus.APPROVED }.sortedBy { it.id }.map {
        OrderRequest.Payment(it.tender, it.amount, it.cashTendered, it.cardRef, it.cardAuthCode)
    },
)

private fun OrderLineWithOptions.toRequest() = OrderRequest.Line(
    productId = line.productId,
    productName = line.productName,
    category = line.category,
    basePrice = line.basePrice,
    size = line.size?.let { OrderRequest.Size(it.id, it.name, it.extraPrice) },
    options = options.sortedBy { it.optionId }
        .map { OrderRequest.Option(it.optionId, it.name, it.price, it.quantity) },
    quantity = line.quantity,
    unitPrice = line.unitPrice,
    lineTotal = line.lineTotal,
)
