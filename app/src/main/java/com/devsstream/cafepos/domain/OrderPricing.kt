package com.devsstream.cafepos.domain

import kotlinx.serialization.Serializable

/** One line of the cart. */
@Serializable
data class OrderLine(val productId: String, val selection: Selection, val quantity: Int) {
    init {
        require(quantity > 0) { "Remove the line instead of setting its quantity to $quantity" }
    }
}

/** The full breakdown, in poisha. Discounts are positive amounts to take off. */
data class PricedOrder(
    val lines: List<PricedLine>,
    val cheapestFreeDiscount: Long,
    val happyHourDiscount: Long,
    /** Line totals less the two discounts above. */
    val subtotal: Long,
    /** The accepted coupon, even when another discount was worth more. Null when none was, see [couponProblem]. */
    val couponCode: String?,
    val couponProblem: CouponProblem?,
    /** Id of the one order discount that applied, or null. */
    val orderDiscountId: String?,
    val orderDiscount: Long,
    val vat: Long,
    /** Whole BDT. */
    val payable: Long,
)

/** Keeps the names and prices it was priced with. The promotions are not taken off here. */
data class PricedLine(
    val product: Product,
    val size: ProductSize?,
    val options: List<PricedOption>,
    val quantity: Int,
    val unitPrice: Long,
    val lineTotal: Long,
)

data class PricedOption(val option: ModifierOption, val quantity: Int)

enum class CouponProblem { UNKNOWN, EXPIRED }

/**
 * Prices the whole order at one [serverTime], in epoch milliseconds. [coupon] is the code as entered,
 * or null. Every line must pass [validate], because an invalid selection has no price.
 */
fun priceOrder(lines: List<OrderLine>, catalog: Catalog, coupon: String?, serverTime: Long): PricedOrder {
    val priced = lines.map { priceLine(it, catalog) }

    val cheapestFree = catalog.promotions.filterIsInstance<Promotion.CheapestFree>()
        .sumOf { cheapestFreeDiscount(it, priced) }
    val happyHour = catalog.promotions.filterIsInstance<Promotion.HappyHour>()
        .filter { minuteOfDay(serverTime) in it.startMinute until it.endMinute }
        .sumOf { happyHourDiscount(it, priced) }
    val subtotal = priced.sumOf { it.lineTotal } - cheapestFree - happyHour

    val matching = catalog.promotions.filterIsInstance<Promotion.Coupon>().filter { it.code == coupon }
    val accepted = matching.filter { serverTime < it.expiresAt }
    val winner = catalog.promotions.filterIsInstance<Promotion.OrderDiscount>()
        .filter { it !is Promotion.Coupon || it in accepted }
        .map { it.id to orderDiscount(it, subtotal) }
        .filter { (_, amount) -> amount > 0 }
        // On a tie this keeps the first, which is the order the catalog promises.
        .maxByOrNull { (_, amount) -> amount }
    val orderDiscount = winner?.second ?: 0

    val discounted = subtotal - orderDiscount
    val vat = percentage(discounted, catalog.vatBasisPoints)
    return PricedOrder(
        lines = priced,
        cheapestFreeDiscount = cheapestFree,
        happyHourDiscount = happyHour,
        subtotal = subtotal,
        couponCode = coupon.takeIf { accepted.isNotEmpty() },
        couponProblem = when {
            coupon == null || accepted.isNotEmpty() -> null
            matching.isEmpty() -> CouponProblem.UNKNOWN
            else -> CouponProblem.EXPIRED
        },
        orderDiscountId = winner?.first,
        orderDiscount = orderDiscount,
        vat = vat,
        payable = divideHalfUp(discounted + vat, 100) * 100,
    )
}

private fun priceLine(line: OrderLine, catalog: Catalog): PricedLine {
    val selection = line.selection
    val product = requireNotNull(catalog.products.find { it.id == line.productId }) {
        "${line.productId} is not in catalog version ${catalog.version}"
    }
    val violations = validate(selection, product, catalog)
    require(violations.isEmpty()) { "${product.name} cannot be sold: ${violations.joinToString { it.message }}" }

    val size = product.sizes.find { it.id == selection.sizeId }
    val options = catalog.modifierGroups.flatMap { it.options }
        .filter { it.id in selection.options }
        .map { PricedOption(it, selection.options.getValue(it.id)) }
    val unitPrice = product.basePrice + (size?.extraPrice ?: 0) + options.sumOf { it.option.price * it.quantity }
    return PricedLine(product, size, options, line.quantity, unitPrice, unitPrice * line.quantity)
}

/** Counts units over the whole order, so a group can be made up of different products. */
private fun cheapestFreeDiscount(promotion: Promotion.CheapestFree, lines: List<PricedLine>): Long {
    val eligible = lines.filter { it.product.category == promotion.category }
    var free = eligible.sumOf { it.quantity } / promotion.groupSize
    return eligible.sortedBy { it.unitPrice }.sumOf { line ->
        val units = minOf(free, line.quantity)
        free -= units
        line.unitPrice * units
    }
}

/** Each line is a percentage step of its own, so each is rounded before they are added up. */
private fun happyHourDiscount(promotion: Promotion.HappyHour, lines: List<PricedLine>): Long =
    lines.filter { it.product.category == promotion.category }
        .sumOf { percentage(it.lineTotal, promotion.basisPoints) }

/** Never more than [subtotal], so that no catalog can make the payable negative. */
private fun orderDiscount(discount: Promotion.OrderDiscount, subtotal: Long): Long = when (discount) {
    is Promotion.Threshold -> if (subtotal >= discount.minSubtotal) discount.amount else 0
    is Promotion.Coupon -> minOf(percentage(subtotal, discount.basisPoints), discount.maxDiscount)
}.coerceAtMost(subtotal)

private fun percentage(amount: Long, basisPoints: Int): Long = divideHalfUp(amount * basisPoints, 10_000)

/** For amounts of 0 or more. */
private fun divideHalfUp(amount: Long, divisor: Long): Long = (amount + divisor / 2) / divisor
