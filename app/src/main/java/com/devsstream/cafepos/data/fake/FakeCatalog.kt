package com.devsstream.cafepos.data.fake

import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.ModifierGroup
import com.devsstream.cafepos.domain.ModifierOption
import com.devsstream.cafepos.domain.OptionRule
import com.devsstream.cafepos.domain.Product
import com.devsstream.cafepos.domain.ProductSize
import com.devsstream.cafepos.domain.Promotion

internal val FAKE_CATALOG_VERSIONS = 1..3

/**
 * Versions 1 and 2 are the Appendix A catalog; 2 only raises the Latte base price from 220 to 240
 * BDT. Version 3 shares no id, limit or promotion value with them, to prove that none is in code.
 * This is server data: the rest of the app must read it from replies, never from here.
 */
internal fun fakeCatalog(version: Int): Catalog = when (version) {
    1, 2 -> appendixA(version)
    3 -> OTHER_MENU
    else -> throw IllegalArgumentException("There is no catalog version $version")
}

private fun appendixA(version: Int) = Catalog(
    version = version,
    vatBasisPoints = 500,
    products = listOf(
        Product("americano", "Americano", "BEVERAGE", 180_00, sizes(large = 40_00), listOf("milk", "shots", "syrup")),
        Product(
            id = "latte",
            name = "Latte",
            category = "BEVERAGE",
            basePrice = if (version == 1) 220_00 else 240_00,
            sizes = sizes(large = 50_00),
            modifierGroupIds = listOf("milk", "shots", "syrup"),
        ),
        Product("iced-tea", "Iced Tea", "BEVERAGE", 120_00, sizes(large = 30_00), listOf("syrup")),
        Product("chicken-sandwich", "Chicken Sandwich", "FOOD", 320_00),
        Product("veg-wrap", "Veg Wrap", "FOOD", 260_00),
        Product("croissant", "Croissant", "BAKERY", 150_00),
        Product("brownie", "Brownie", "BAKERY", 120_00),
    ),
    modifierGroups = listOf(
        ModifierGroup(
            id = "milk",
            name = "Milk",
            max = 1,
            options = listOf(ModifierOption("oat", "Oat", 60_00), ModifierOption("almond", "Almond", 70_00)),
        ),
        ModifierGroup(
            id = "shots",
            name = "Shots",
            max = 2,
            options = listOf(ModifierOption("shot", "Extra shot", 50_00)),
        ),
        ModifierGroup(
            id = "syrup",
            name = "Syrup",
            maxDistinct = 2,
            maxPerOption = 1,
            options = listOf(
                ModifierOption("vanilla", "Vanilla", 30_00),
                ModifierOption("caramel", "Caramel", 30_00),
                ModifierOption("hazelnut", "Hazelnut", 35_00),
            ),
        ),
    ),
    rules = listOf(
        OptionRule.Requires("R1", "hazelnut", anyOf = listOf("oat", "almond")),
        OptionRule.Excludes("R2", "almond", noneOf = listOf("caramel")),
    ),
    promotions = listOf(
        Promotion.CheapestFree("P1", "BAKERY", groupSize = 3),
        Promotion.HappyHour("P2", "BEVERAGE", basisPoints = 1_000, startMinute = 15 * 60, endMinute = 17 * 60),
        // T1 is listed before C1 because it wins a tie.
        Promotion.Threshold("T1", minSubtotal = 1_000_00, amount = 80_00),
        Promotion.Coupon(
            id = "C1",
            code = "DEVS10",
            basisPoints = 1_000,
            maxDiscount = 120_00,
            expiresAt = 1_796_061_600_000, // 1 Dec 2026 00:00 in Dhaka
        ),
    ),
)

private fun sizes(large: Long) =
    listOf(ProductSize("regular", "Regular", 0), ProductSize("large", "Large", large))

private val OTHER_MENU = Catalog(
    version = 3,
    vatBasisPoints = 750,
    products = listOf(
        Product(
            id = "p-901",
            name = "Mocha",
            category = "HOT",
            basePrice = 199_50,
            sizes = listOf(ProductSize("s-1", "Tall", 15_25)),
            modifierGroupIds = listOf("g-5"),
        ),
        Product(id = "p-902", name = "Muffin", category = "SWEET", basePrice = 90_00),
    ),
    modifierGroups = listOf(
        ModifierGroup(
            id = "g-5",
            name = "Extras",
            max = 5,
            maxDistinct = 3,
            maxPerOption = 4,
            options = listOf(
                ModifierOption("o-1", "Cocoa", 12_00),
                ModifierOption("o-2", "Soy", 20_00),
                ModifierOption("o-3", "Cinnamon", 8_50),
            ),
        ),
    ),
    rules = listOf(
        OptionRule.Requires("r-7", "o-1", listOf("o-2")),
        OptionRule.Excludes("r-8", "o-3", listOf("o-1")),
    ),
    promotions = listOf(
        Promotion.CheapestFree("m-1", "SWEET", groupSize = 4),
        Promotion.HappyHour("m-2", "HOT", basisPoints = 1_250, startMinute = 570, endMinute = 630),
        Promotion.Threshold("m-3", minSubtotal = 500_00, amount = 25_00),
        Promotion.Coupon(
            id = "m-4",
            code = "NEW",
            basisPoints = 2_000,
            maxDiscount = 300_00,
            expiresAt = 1_798_740_000_000, // 1 Jan 2027 00:00 in Dhaka
        ),
    ),
)
