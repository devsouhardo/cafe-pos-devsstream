package com.devsstream.cafepos.domain

import com.devsstream.cafepos.data.fake.fakeCatalog
import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionValidatorTest {

    private val appendixA = fakeCatalog(version = 1)

    @Test
    fun `TC-01 a sized product needs a size`() {
        assertEquals(listOf(Violation("Choose a size: Regular or Large", groupId = "size")), check("latte", size = null))
        assertEquals(emptyList<Violation>(), check("latte", "large"))
    }

    @Test
    fun `TC-02 three shots are too many`() {
        assertEquals(
            listOf(Violation("Shots: choose at most 2 in total, not 3", groupId = "shots")),
            check("americano", "regular", "shot" to 3),
        )
        assertEquals(emptyList<Violation>(), check("americano", "regular", "shot" to 2))
    }

    @Test
    fun `TC-03 hazelnut needs either milk`() {
        assertEquals(
            listOf(Violation("Hazelnut needs Oat or Almond", ruleId = "R1")),
            check("latte", "regular", "hazelnut" to 1),
        )
        assertEquals(emptyList<Violation>(), check("latte", "regular", "hazelnut" to 1, "oat" to 1))
        assertEquals(emptyList<Violation>(), check("latte", "regular", "hazelnut" to 1, "almond" to 1))
    }

    @Test
    fun `TC-04 the syrup limit and R2 are both reported`() {
        assertEquals(
            listOf(
                Violation("Syrup: choose at most 2 different, not 3", groupId = "syrup"),
                Violation("Almond cannot be combined with Caramel", ruleId = "R2"),
            ),
            check("latte", "large", "almond" to 1, "caramel" to 1, "hazelnut" to 1, "vanilla" to 1),
        )
    }

    @Test
    fun `a size must belong to the product`() {
        assertEquals(
            listOf(Violation("Size huge is not available for Latte", groupId = "size")),
            check("latte", "huge"),
        )
        assertEquals(
            listOf(Violation("Size large is not available for Brownie", groupId = "size")),
            check("brownie", "large"),
        )
        assertEquals(emptyList<Violation>(), check("brownie", size = null))
    }

    @Test
    fun `an option from a group the product does not have is rejected and cannot meet a rule`() {
        assertEquals(
            listOf(
                Violation("Oat is not available for Iced Tea", groupId = "milk"),
                Violation("Hazelnut needs Oat or Almond, not available for Iced Tea", ruleId = "R1"),
            ),
            check("iced-tea", "regular", "oat" to 1, "hazelnut" to 1),
        )
    }

    @Test
    fun `an option that is not in the catalog is rejected`() {
        assertEquals(
            listOf(Violation("soy is not available for Latte")),
            check("latte", "regular", "soy" to 1),
        )
    }

    @Test
    fun `a replacement catalog brings its own limits and rules`() {
        val other = fakeCatalog(version = 3)

        assertEquals(
            emptyList<Violation>(),
            check("p-901", "s-1", "o-1" to 1, "o-2" to 4, catalog = other),
        )
        // At 5 units of one option, only the limit per option is broken.
        assertEquals(
            listOf(Violation("Extras: choose at most 4 of Soy, not 5", groupId = "g-5")),
            check("p-901", "s-1", "o-2" to 5, catalog = other),
        )
        // At 6 units of two options, only the total is.
        assertEquals(
            listOf(Violation("Extras: choose at most 5 in total, not 6", groupId = "g-5")),
            check("p-901", "s-1", "o-1" to 3, "o-2" to 3, catalog = other),
        )
        assertEquals(
            listOf(
                Violation("Cocoa needs Soy", ruleId = "r-7"),
                Violation("Cinnamon cannot be combined with Cocoa", ruleId = "r-8"),
            ),
            check("p-901", "s-1", "o-1" to 1, "o-3" to 1, catalog = other),
        )
    }

    @Test
    fun `one group can break all three limits at once`() {
        val strict = appendixA.copy(
            modifierGroups = appendixA.modifierGroups.map { if (it.id == "syrup") it.copy(max = 3) else it },
        )

        assertEquals(
            listOf(
                Violation("Syrup: choose at most 3 in total, not 4", groupId = "syrup"),
                Violation("Syrup: choose at most 2 different, not 3", groupId = "syrup"),
                Violation("Syrup: choose at most 1 of Vanilla, not 2", groupId = "syrup"),
            ),
            check("latte", "regular", "oat" to 1, "vanilla" to 2, "caramel" to 1, "hazelnut" to 1, catalog = strict),
        )
    }

    private fun check(
        productId: String,
        size: String?,
        vararg options: Pair<String, Int>,
        catalog: Catalog = appendixA,
    ) = validate(Selection(size, mapOf(*options)), catalog.products.single { it.id == productId }, catalog)
}
