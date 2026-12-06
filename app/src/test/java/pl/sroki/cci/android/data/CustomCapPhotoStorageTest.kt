package pl.sroki.cci.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomCapPhotoStorageTest {

    @Test
    fun `male zdjecie nie jest zmniejszane przy dekodowaniu`() {
        assertEquals(1, computeSampleSize(800, 600))
        assertEquals(1, computeSampleSize(1024, 1024))
    }

    @Test
    fun `zdjecie z aparatu schodzi do potegi dwojki z zachowaniem co najmniej 1024 px`() {
        // 4000x3000: /2 = 2000x1500 (oba >= 1024), /4 = 1000x750 (za mało) -> 2
        assertEquals(2, computeSampleSize(4000, 3000))
        // 8000x6000: /4 = 2000x1500 OK, /8 = 1000x750 za mało -> 4
        assertEquals(4, computeSampleSize(8000, 6000))
    }

    @Test
    fun `krotszy bok decyduje o zmniejszeniu`() {
        // Panorama 6000x1200: /2 daje 600 na krótszym boku, więc zostaje 1.
        assertEquals(1, computeSampleSize(6000, 1200))
    }
}
