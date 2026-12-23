package com.devsstream.cafepos.domain

import com.devsstream.cafepos.data.fake.fakeCatalog
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OrderPricingTest {

    private val appendixA = fakeCatalog(version = 1)

    private val x = Selection("large", mapOf("oat" to 1, "shot" to 1, "vanilla" to 1))
    private val tc06Lines = listOf(
        OrderLine("latte", x, 2),
        line("croissant", 2),
        line("brownie", 2),
    )

    @Test
    fun `TC-05 a unit price includes the size and every unit of an option`() {
        val y = Selection("regular", mapOf("shot" to 2, "caramel" to 1))
        val z = Selection("large", mapOf("vanilla" to 1))

        val priced = price(OrderLine("latte", x, 1), OrderLine("americano", y, 3), OrderLine("iced-tea", z, 2))

        assertEquals(listOf(410_00L, 310_00L, 180_00L), priced.lines.map { it.unitPrice })
        assertEquals(listOf(410_00L, 930_00L, 360_00L), priced.lines.map { it.lineTotal })
    }

    @Test
    fun `TC-06 the coupon wins during happy hour`() {
        assertEquals(tc06Breakdown(), priceOrder(tc06Lines, appendixA, "DEVS10", dhaka("2026-11-20T15:30:00")))
    }

    @Test
    fun `TC-07 at 17-00 there is no happy hour and the coupon reaches its cap`() {
        assertEquals(
            tc06Breakdown().copy(
                happyHourDiscount = 0,
                subtotal = 1_240_00,
                orderDiscount = 120_00,
                vat = 56_00,
                payable = 1_176_00,
            ),
            priceOrder(tc06Lines, appendixA, "DEVS10", dhaka("2026-11-20T17:00:00")),
        )
    }

    @Test
    fun `TC-08 an expired coupon is reported and the threshold discount applies`() {
        assertEquals(
            tc06Breakdown().copy(
                couponCode = null,
                couponProblem = CouponProblem.EXPIRED,
                orderDiscountId = "T1",
                orderDiscount = 80_00,
                vat = 53_90,
                payable = 1_132_00,
            ),
            priceOrder(tc06Lines, appendixA, "DEVS10", dhaka("2026-12-01T15:30:00")),
        )
    }

    @Test
    fun `happy hour includes its first moment and excludes its last`() {
        fun discountAt(time: String) = price(line("iced-tea", 1, "regular"), at = time).happyHourDiscount

        assertEquals(0, discountAt("2026-11-20T14:59:59.999"))
        assertEquals(12_00, discountAt("2026-11-20T15:00:00"))
        assertEquals(12_00, discountAt("2026-11-20T16:59:59.999"))
        assertEquals(0, discountAt("2026-11-20T17:00:00"))
    }

    @Test
    fun `a coupon works until the moment it expires`() {
        val before = price(line("veg-wrap", 1), coupon = "DEVS10", at = "2026-11-30T23:59:59.999")
        assertEquals("C1" to 26_00L, before.orderDiscountId to before.orderDiscount)
        assertEquals("DEVS10" to null, before.couponCode to before.couponProblem)

        val after = price(line("veg-wrap", 1), coupon = "DEVS10", at = "2026-12-01T00:00:00")
        assertEquals(null to 0L, after.orderDiscountId to after.orderDiscount)
        assertEquals(null to CouponProblem.EXPIRED, after.couponCode to after.couponProblem)
    }

    @Test
    fun `an unknown coupon is reported and no coupon is not a problem`() {
        assertEquals(CouponProblem.UNKNOWN, price(line("veg-wrap", 1), coupon = "NOPE").couponProblem)
        assertEquals(null, price(line("veg-wrap", 1), coupon = null).couponProblem)
    }

    @Test
    fun `one bakery unit is free for every full three`() {
        fun freeFor(brownies: Int) = price(line("brownie", brownies)).cheapestFreeDiscount

        assertEquals(
            listOf(0L, 120_00L, 120_00L, 120_00L, 240_00L, 240_00L),
            listOf(2, 3, 4, 5, 6, 7).map(::freeFor),
        )
    }

    @Test
    fun `the cheapest bakery units are free wherever they are in the order`() {
        // Six units make two free: the only brownie, then one croissant.
        val priced = price(line("croissant", 3), line("brownie", 1), line("croissant", 2), line("veg-wrap", 3))
        assertEquals(120_00L + 150_00, priced.cheapestFreeDiscount)
    }

    @Test
    fun `the threshold is met by the subtotal after the promotions`() {
        fun discountFor(minSubtotal: Long) =
            price(line("brownie", 3), catalog = withPromotions(p1, t1.copy(minSubtotal = minSubtotal))).orderDiscount

        assertEquals(80_00, discountFor(240_00))
        assertEquals(0, discountFor(240_01))
    }

    @Test
    fun `equal discounts go to the one listed first`() {
        // 10% of 800 BDT is the same 80 BDT as T1.
        val always = t1.copy(minSubtotal = 0)
        fun winner(price: Long, vararg promotions: Promotion) =
            price(line("brownie", 1), coupon = "DEVS10", catalog = withPromotions(*promotions, brownie = price))
                .orderDiscountId

        assertEquals("T1", winner(800_00, always, c1))
        assertEquals("C1", winner(800_00, c1, always))
        assertEquals("C1", winner(800_10, always, c1))
        assertEquals("T1", winner(799_90, always, c1))
    }

    @Test
    fun `an order discount cannot exceed the subtotal`() {
        val priced = price(line("brownie", 1), catalog = withPromotions(t1.copy(minSubtotal = 0), brownie = 50_00))
        assertEquals(listOf(50_00L, 0L, 0L), listOf(priced.orderDiscount, priced.vat, priced.payable))
    }

    @Test
    fun `C1 a VAT of exactly half a poisha rounds up`() {
        // 5% of 940.50 BDT is 47.025 BDT, and of 940.49 it is 47.0245.
        assertEquals(47_03, price(line("brownie", 1), catalog = withPromotions(brownie = 940_50)).vat)
        assertEquals(47_02, price(line("brownie", 1), catalog = withPromotions(brownie = 940_49)).vat)
    }

    @Test
    fun `half a taka of payable rounds up`() {
        // 10.00 + 0.50 is 10.50, and 9.99 + 0.50 is 10.49.
        assertEquals(11_00, price(line("brownie", 1), catalog = withPromotions(brownie = 10_00)).payable)
        assertEquals(10_00, price(line("brownie", 1), catalog = withPromotions(brownie = 9_99)).payable)
    }

    @Test
    fun `half a poisha of discount rounds up, on each happy hour line`() {
        val catalog = withPromotions(p2.copy(category = "BAKERY"), c1, brownie = 10_05)

        val priced = price(line("brownie", 1), line("brownie", 1), coupon = "DEVS10", catalog = catalog)

        // 10% of 10.05 is 1.005 on each line. Rounding their sum instead would give 2.01.
        assertEquals(2_02, priced.happyHourDiscount)
        assertEquals(1_81, priced.orderDiscount) // 10% of 18.08 is 1.808
        // Without happy hour the coupon itself lands on the half.
        assertEquals(
            1_01,
            price(line("brownie", 1), coupon = "DEVS10", catalog = withPromotions(c1, brownie = 10_05)).orderDiscount,
        )
    }

    @Test
    fun `a replacement catalog brings its own prices and promotions`() {
        val lines = arrayOf(
            OrderLine("p-901", Selection("s-1", mapOf("o-1" to 1, "o-2" to 2)), 2), // 266.75 each
            line("p-902", 4),
        )

        val priced = price(*lines, coupon = "NEW", at = "2026-12-23T10:00:00", catalog = fakeCatalog(version = 3))

        assertEquals(533_50, priced.lines.first().lineTotal)
        assertEquals(90_00, priced.cheapestFreeDiscount)
        assertEquals(66_69, priced.happyHourDiscount) // 12.5% is 66.6875
        assertEquals(736_81, priced.subtotal)
        assertEquals("m-4" to 147_36L, priced.orderDiscountId to priced.orderDiscount) // 20% is 147.362
        assertEquals(44_21, priced.vat) // 7.5% of 589.45 is 44.20875
        assertEquals(634_00, priced.payable) // 633.66
    }

    @Test
    fun `an order without lines costs nothing`() {
        assertEquals(PricedOrder(emptyList(), 0, 0, 0, null, null, null, 0, 0, 0), price())
    }

    @Test
    fun `a line that cannot be sold has no price`() {
        assertThrows(IllegalArgumentException::class.java) { price(line("latte", 1)) }
        assertThrows(IllegalArgumentException::class.java) { price(line("gone", 1)) }
    }

    private fun tc06Breakdown(): PricedOrder {
        fun product(id: String) = appendixA.products.single { it.id == id }
        return PricedOrder(
            lines = listOf(
                PricedLine(
                    product = product("latte"),
                    size = ProductSize("large", "Large", 50_00),
                    options = listOf(
                        PricedOption(ModifierOption("oat", "Oat", 60_00), 1),
                        PricedOption(ModifierOption("shot", "Extra shot", 50_00), 1),
                        PricedOption(ModifierOption("vanilla", "Vanilla", 30_00), 1),
                    ),
                    quantity = 2,
                    unitPrice = 410_00,
                    lineTotal = 820_00,
                ),
                PricedLine(product("croissant"), null, emptyList(), 2, 150_00, 300_00),
                PricedLine(product("brownie"), null, emptyList(), 2, 120_00, 240_00),
            ),
            cheapestFreeDiscount = 120_00,
            happyHourDiscount = 82_00,
            subtotal = 1_158_00,
            couponCode = "DEVS10",
            couponProblem = null,
            orderDiscountId = "C1",
            orderDiscount = 115_80,
            vat = 52_11,
            payable = 1_094_00,
        )
    }

    private fun price(
        vararg lines: OrderLine,
        coupon: String? = null,
        at: String = "2026-11-20T15:30:00",
        catalog: Catalog = appendixA,
    ) = priceOrder(lines.toList(), catalog, coupon, dhaka(at))

    private fun line(productId: String, quantity: Int, size: String? = null) =
        OrderLine(productId, Selection(size), quantity)

    /** Appendix A with only these promotions, and another price for the brownie. */
    private fun withPromotions(vararg promotions: Promotion, brownie: Long = 120_00) = appendixA.copy(
        products = appendixA.products.map { if (it.id == "brownie") it.copy(basePrice = brownie) else it },
        promotions = promotions.toList(),
    )

    private val p1 = promotion<Promotion.CheapestFree>()
    private val p2 = promotion<Promotion.HappyHour>()
    private val t1 = promotion<Promotion.Threshold>()
    private val c1 = promotion<Promotion.Coupon>()

    private inline fun <reified T : Promotion> promotion() = appendixA.promotions.filterIsInstance<T>().single()

    private fun dhaka(time: String) = Instant.parse("$time+06:00").toEpochMilli()
}
