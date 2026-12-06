package pl.sroki.cci.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoExportTest {

    @Test
    fun `znaki zakazane w nazwie pliku znikaja`() {
        assertEquals("a b c d", sanitizeFileName("a/b:c*d"))
        assertEquals("Kapsel - Przód etykiety", sanitizeFileName("Kapsel - Przód etykiety"))
    }

    @Test
    fun `pusta lub bialoznakowa nazwa daje domyslna`() {
        assertEquals("kapsel", sanitizeFileName(""))
        assertEquals("kapsel", sanitizeFileName("  /// "))
    }

    @Test
    fun `bardzo dluga nazwa jest przycinana`() {
        assertEquals(80, sanitizeFileName("x".repeat(300)).length)
    }
}
