package com.devsstream.cafepos.data.fake

import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.ModifierGroup
import com.devsstream.cafepos.domain.ModifierOption
import com.devsstream.cafepos.domain.OptionRule
import com.devsstream.cafepos.domain.Product
import com.devsstream.cafepos.domain.ProductSize
import com.devsstream.cafepos.domain.Promotion

/**
 * The Appendix A catalog. Version 2 only raises the Latte base price from 220 to 240 BDT.
 * This is server data: the rest of the app must read it from replies, never from here.
 */
internal fun fakeCatalog(version: Int) = Catalog(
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
