package pl.sroki.cci.android.model.binder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldChangeTest {

    private val before = FieldValues(
        name = "Żywiec", country = "Polska", producer = "", imageUrl = "https://x/old.jpg",
        createdAt = "2022-01-01T10:00:00Z", updatedAt = "2022-06-15T10:00:00Z"
    )

    @Test
    fun `brak roznic daje pusta liste`() {
        assertTrue(diffFields(before, before, producerTracked = false).isEmpty())
    }

    @Test
    fun `zmiana kraju pokazuje stary i nowy`() {
        val changes = diffFields(before, before.copy(country = "Niemcy"), producerTracked = false)

        assertEquals(listOf(FieldChange("Kraj", "Polska", "Niemcy")), changes)
    }

    @Test
    fun `zmiana zdjecia niesie oba adresy i jest oznaczona jako obraz`() {
        val changes = diffFields(before, before.copy(imageUrl = "https://x/new.jpg"), producerTracked = false)

        assertEquals(
            listOf(FieldChange("Zdjęcie", "https://x/old.jpg", "https://x/new.jpg", isImage = true)),
            changes
        )
    }

    @Test
    fun `zmiana daty edycji pokazuje obie daty w czytelnej postaci`() {
        val changes = diffFields(
            before, before.copy(updatedAt = "2023-03-20T12:00:00Z"), producerTracked = false
        )

        assertEquals(
            listOf(FieldChange("Data edycji w katalogu", "2022-06-15 10:00", "2023-03-20 12:00")),
            changes
        )
    }

    @Test
    fun `producent liczy sie tylko przy recznym wyborze`() {
        val after = before.copy(producer = "Browar Y")
        val withProducer = before.copy(producer = "Browar X")

        assertTrue(diffFields(withProducer, after, producerTracked = false).isEmpty())
        assertEquals(
            listOf(FieldChange("Producent", "Browar X", "Browar Y")),
            diffFields(withProducer, after, producerTracked = true)
        )
    }

    @Test
    fun `pusta wartosc sprzed backfillu nie jest zglaszana jako zmiana`() {
        val changes = diffFields(before.copy(name = ""), before, producerTracked = false)

        assertTrue(changes.isEmpty())
    }

    @Test
    fun `wiele zmian naraz zachowuje kolejnosc pol`() {
        val changes = diffFields(
            before,
            before.copy(country = "Niemcy", imageUrl = "https://x/new.jpg", updatedAt = "2023-03-20T12:00:00Z"),
            producerTracked = false
        )

        assertEquals(listOf("Kraj", "Zdjęcie", "Data edycji w katalogu"), changes.map { it.label })
    }

    @Test
    fun `CachedCap bez swiezych wartosci nie ma zmian do pokazania`() {
        val cap = CachedCap(
            capId = 1, name = "A", country = "B", imageUrl = "u", createdAt = null,
            createdById = null, updatedAt = null, catalogStatus = CatalogStatus.UPDATED,
            selectedProducerId = null, producer = "", imageUnavailable = false
        )

        assertFalse(cap.hasFresh)
        assertTrue(cap.changes().isEmpty())
    }

    @Test
    fun `CachedCap ze swiezymi wartosciami zwraca roznice`() {
        val cap = CachedCap(
            capId = 1, name = "A", country = "Polska", imageUrl = "old", createdAt = null,
            createdById = null, updatedAt = null, catalogStatus = CatalogStatus.UPDATED,
            selectedProducerId = null, producer = "", imageUnavailable = false,
            freshName = "A", freshCountry = "Niemcy", freshImageUrl = "new"
        )

        assertEquals(listOf("Kraj", "Zdjęcie"), cap.changes().map { it.label })
    }

    @Test
    fun `formatCatalogDate obsluguje null i skraca ISO`() {
        assertEquals("—", formatCatalogDate(null))
        assertEquals("2026-08-05 17:36", formatCatalogDate("2026-08-05T17:36:42.123Z"))
    }

    @Test
    fun `sama zmiana hosta zdjecia nie jest zmiana`() {
        val changes = diffFields(
            before.copy(imageUrl = "https://ddxwnzii69fzh.cloudfront.net/caps/71046.9047210d.jpeg"),
            before.copy(imageUrl = "https://static.crowncaps.info/caps/71046.9047210d.jpeg"),
            producerTracked = false
        )

        assertTrue(changes.isEmpty())
    }

    @Test
    fun `inny plik zdjecia jest zmiana nawet przy tym samym hoscie`() {
        assertFalse(
            sameImage("https://static.crowncaps.info/caps/a.jpeg", "https://static.crowncaps.info/caps/b.jpeg")
        )
    }

    @Test
    fun `sameImage — ta sama sciezka pod roznymi hostami to to samo zdjecie`() {
        assertTrue(sameImage("https://a.example/caps/x.jpg", "https://b.example/caps/x.jpg"))
        assertTrue(sameImage("https://a.example/caps/x.jpg", "https://a.example/caps/x.jpg"))
    }

    private val extrasBefore = ExtraValues(year = 1998, producers = "Browar A", info = "stary opis")

    @Test
    fun `zmiana roku producentow i info jest pokazana z obiema wartosciami`() {
        val changes = diffFields(
            before.copy(extras = extrasBefore),
            before.copy(extras = ExtraValues(2001, "Browar A, Browar B", "nowy opis")),
            producerTracked = false
        )

        assertEquals(
            listOf(
                FieldChange("Rok", "1998", "2001"),
                FieldChange("Producenci", "Browar A", "Browar A, Browar B"),
                FieldChange("Info", "stary opis", "nowy opis"),
            ),
            changes
        )
    }

    @Test
    fun `dodatki bez wartosci przed nie sa porownywane`() {
        val changes = diffFields(
            before.copy(extras = null),
            before.copy(extras = ExtraValues(2001, "Browar A", "opis")),
            producerTracked = false
        )

        assertTrue(changes.isEmpty())
    }

    @Test
    fun `rok ktory pojawil sie z braku jest zmiana`() {
        // Baseline zapisał „brak roku" — pojawienie się roku to realna zmiana, w odróżnieniu od
        // pól tekstowych, gdzie pusta wartość „przed" znaczy „nie mieliśmy".
        val changes = diffFields(
            before.copy(extras = extrasBefore.copy(year = null)),
            before.copy(extras = extrasBefore.copy(year = 2001)),
            producerTracked = false
        )

        assertEquals(listOf(FieldChange("Rok", "—", "2001")), changes)
    }

    @Test
    fun `sama data edycji jest oznaczona etykieta do pominiecia`() {
        val changes = diffFields(
            before, before.copy(updatedAt = "2023-03-20T12:00:00Z"), producerTracked = false
        )

        assertEquals(listOf(LABEL_EDIT_DATE), changes.map { it.label })
    }
}
