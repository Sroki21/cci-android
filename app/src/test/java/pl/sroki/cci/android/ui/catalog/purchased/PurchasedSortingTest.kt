package pl.sroki.cci.android.ui.catalog.purchased

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.sroki.cci.android.model.Cap

class PurchasedSortingTest {

    private fun cap(id: Long, country: String, text: String? = "") = Cap(
        id = id, description = text, country = country, product = "", liner = "",
        purpose = "", imageUrl = ""
    )

    @Test
    fun `kraje alfabetycznie bez wzgledu na wielkosc liter`() {
        val result = groupPurchased(listOf(cap(1, "poland"), cap(2, "Austria"), cap(3, "Belgium")), emptyMap())
        assertEquals(listOf("Austria", "Belgium", "poland"), result.map { it.first })
    }

    @Test
    fun `w kraju kolejno producent, tekst, id`() {
        val caps = listOf(
            cap(5, "Poland", "b"),
            cap(4, "Poland", "a"),
            cap(3, "Poland", "a"),
            cap(2, "Poland", "z"),
            cap(1, "Poland", "a")
        )
        val producers = mapOf(1L to "Zubr", 2L to "Zubr", 3L to "Zubr", 4L to "Zubr", 5L to "Amber")

        val ids = groupPurchased(caps, producers).single().second.map { it.id }

        // Amber (5) przed Zubr; w Zubr: tekst a (id 1, 3, 4), potem z (2).
        assertEquals(listOf(5L, 1L, 3L, 4L, 2L), ids)
    }

    @Test
    fun `nieznany producent laduje na koncu kraju`() {
        val caps = listOf(cap(1, "Poland", "a"), cap(2, "Poland", "b"), cap(3, "Poland", "c"))
        val producers = mapOf(3L to "Zubr", 2L to "  ")

        val ids = groupPurchased(caps, producers).single().second.map { it.id }

        assertEquals(listOf(3L, 1L, 2L), ids) // znany Zubr, potem nieznani wg tekstu
    }

    @Test
    fun `brak opisu nie wywraca sortowania`() {
        val ids = groupPurchased(listOf(cap(2, "X", null), cap(1, "X", "a")), emptyMap()).single().second.map { it.id }
        assertEquals(listOf(2L, 1L), ids) // pusty tekst przed „a"
    }
}
