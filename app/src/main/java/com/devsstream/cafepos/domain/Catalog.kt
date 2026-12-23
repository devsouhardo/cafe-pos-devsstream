package com.devsstream.cafepos.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Everything the app knows about what is sold and how it is priced. No id, price or limit from here
 * may be repeated in code. Money is in poisha (1 BDT = 100) and percentages in basis points (5% = 500).
 */
@Serializable
data class Catalog(
    val version: Int,
    val vatBasisPoints: Int,
    val products: List<Product>,
    val modifierGroups: List<ModifierGroup>,
    val rules: List<OptionRule>,
    /** When two order discounts are worth the same, the one listed first wins. */
    val promotions: List<Promotion>,
)

@Serializable
data class Product(
    val id: String,
    val name: String,
    /** Free text, such as BEVERAGE, so a new catalog can add categories. */
    val category: String,
    val basePrice: Long,
    /** Empty when the product has no sizes; otherwise exactly one must be picked. */
    val sizes: List<ProductSize> = emptyList(),
    val modifierGroupIds: List<String> = emptyList(),
)

@Serializable
data class ProductSize(val id: String, val name: String, val extraPrice: Long)

/** A null limit means there is no limit. */
@Serializable
data class ModifierGroup(
    val id: String,
    val name: String,
    /** Most units in total, counting an option taken twice as two. */
    val max: Int? = null,
    /** Most different options. */
    val maxDistinct: Int? = null,
    val maxPerOption: Int? = null,
    val options: List<ModifierOption>,
)

/** [id] is unique across the whole catalog, because rules refer to options without their group. */
@Serializable
data class ModifierOption(val id: String, val name: String, val price: Long)

@Serializable
sealed interface OptionRule {
    val id: String
    val optionId: String

    /** [optionId] needs at least one of [anyOf]. */
    @Serializable
    @SerialName("requires")
    data class Requires(
        override val id: String,
        override val optionId: String,
        val anyOf: List<String>,
    ) : OptionRule

    /** [optionId] cannot be combined with any of [noneOf]. */
    @Serializable
    @SerialName("excludes")
    data class Excludes(
        override val id: String,
        override val optionId: String,
        val noneOf: List<String>,
    ) : OptionRule
}

@Serializable
sealed interface Promotion {
    val id: String

    /** For every [groupSize] units of [category] in the order, the cheapest unit is free. */
    @Serializable
    @SerialName("cheapestFree")
    data class CheapestFree(
        override val id: String,
        val category: String,
        val groupSize: Int,
    ) : Promotion

    /** Percentage off each line of [category], from [startMinute] up to but not including [endMinute]. */
    @Serializable
    @SerialName("happyHour")
    data class HappyHour(
        override val id: String,
        val category: String,
        val basisPoints: Int,
        /** Minutes after midnight in Asia/Dhaka: 900 is 15:00. */
        val startMinute: Int,
        val endMinute: Int,
    ) : Promotion

    /** Only one [OrderDiscount] applies to an order: the larger one. */
    @Serializable
    sealed interface OrderDiscount : Promotion

    /** [amount] off when the subtotal is at least [minSubtotal]. */
    @Serializable
    @SerialName("threshold")
    data class Threshold(
        override val id: String,
        val minSubtotal: Long,
        val amount: Long,
    ) : OrderDiscount

    /** Percentage off the subtotal, up to [maxDiscount], while server time is before [expiresAt]. */
    @Serializable
    @SerialName("coupon")
    data class Coupon(
        override val id: String,
        val code: String,
        val basisPoints: Int,
        val maxDiscount: Long,
        /** Epoch milliseconds. */
        val expiresAt: Long,
    ) : OrderDiscount
}
