package pl.sroki.cci.android.ui.outsidecatalog

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.sroki.cci.android.data.CustomCapRepository
import pl.sroki.cci.android.model.CustomCap
import pl.sroki.cci.android.model.CustomCapDetails
import pl.sroki.cci.android.model.CustomCapPhoto
import pl.sroki.cci.android.model.CustomCapPhotoKind
import pl.sroki.cci.android.model.NewCustomCapPhoto
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class CustomCapEditViewModelTest {

    private val repository = mockk<CustomCapRepository>(relaxed = true)
    private val photo = mockk<Uri>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel(capId: Long = NEW_CAP_ID) =
        CustomCapEditViewModel(SavedStateHandle(mapOf("capId" to capId)), repository)

    @Test
    fun `nowy kapsel bez zdjecia nie moze byc zapisany`() = runTest {
        val vm = newViewModel()
        vm.name = "Bez zdjęcia"

        assertFalse(vm.canSave)
        vm.save()

        coVerify(exactly = 0) { repository.add(any(), any()) }
    }

    @Test
    fun `samo zdjecie wystarcza - reszta pol jest opcjonalna`() = runTest {
        val vm = newViewModel()
        vm.onPhotoPicked(photo)

        assertTrue(vm.canSave)
        vm.save()

        coVerify { repository.add(photo, CustomCapDetails(name = "", country = "", year = null, producer = "")) }
    }

    @Test
    fun `rok niepelny blokuje zapis a pusty nie`() = runTest {
        val vm = newViewModel()
        vm.onPhotoPicked(photo)

        vm.onYearChange("19")
        assertFalse(vm.yearValid)
        assertFalse(vm.canSave)

        vm.onYearChange("")
        assertTrue(vm.canSave)

        vm.onYearChange("1998")
        assertTrue(vm.canSave)
    }

    @Test
    fun `rok przyjmuje tylko cyfry i maksymalnie cztery`() = runTest {
        val vm = newViewModel()
        vm.onYearChange("19a9-8x7")
        assertEquals("1998", vm.yearText)
    }

    @Test
    fun `zapis przekazuje wpisane pola`() = runTest {
        val vm = newViewModel()
        vm.onPhotoPicked(photo)
        vm.name = "Kapsel"
        vm.country = "Polska"
        vm.producer = "Browar"
        vm.onYearChange("2001")
        val details = slot<CustomCapDetails>()
        coEvery { repository.add(photo, capture(details)) } returns 1L

        vm.save()

        assertEquals(CustomCapDetails("Kapsel", "Polska", 2001, "Browar"), details.captured)
    }

    @Test
    fun `blad zapisu pokazuje komunikat i odblokowuje przycisk`() = runTest {
        val vm = newViewModel()
        vm.onPhotoPicked(photo)
        coEvery { repository.add(any(), any()) } throws java.io.IOException("brak miejsca")

        vm.save()

        assertNotNull(vm.error)
        assertFalse(vm.isSaving)
        assertTrue(vm.canSave)
    }

    @Test
    fun `edycja wczytuje pola istniejacego kapsla i zapisuje bez nowego zdjecia`() = runTest {
        val cap = CustomCap(7, File("x.jpg"), "Nazwa", "Czechy", 1990, "Pilsner", 1L)
        coEvery { repository.get(7) } returns cap

        val vm = newViewModel(7)

        assertFalse(vm.isLoading)
        assertEquals("Czechy", vm.country)
        assertEquals("1990", vm.yearText)
        assertTrue(vm.canSave)

        vm.country = "Słowacja"
        vm.save()

        coVerify { repository.update(7, CustomCapDetails("Nazwa", "Słowacja", 1990, "Pilsner"), null) }
    }

    @Test
    fun `usuwanie dziala tylko dla istniejacego kapsla`() = runTest {
        newViewModel().delete()
        coVerify(exactly = 0) { repository.delete(any()) }

        val cap = CustomCap(3, File("y.jpg"), null, null, null, null, 1L)
        coEvery { repository.get(3) } returns cap
        newViewModel(3).delete()
        coVerify { repository.delete(3) }
    }

    @Test
    fun `nowy kapsel nie ma dotychczasowego zdjecia`() = runTest {
        assertNull(newViewModel().existing)
    }

    @Test
    fun `nowy kapsel zapisuje dodatkowe zdjecia z rodzajem`() = runTest {
        val front = mockk<Uri>()
        val back = mockk<Uri>()
        val vm = newViewModel()
        vm.onPhotoPicked(photo)
        vm.addExtraPhoto(front, CustomCapPhotoKind.FRONT_LABEL)
        vm.addExtraPhoto(back, CustomCapPhotoKind.BACK_LABEL)

        vm.save()

        coVerify {
            repository.add(
                photo,
                any(),
                listOf(
                    NewCustomCapPhoto(front, CustomCapPhotoKind.FRONT_LABEL),
                    NewCustomCapPhoto(back, CustomCapPhotoKind.BACK_LABEL)
                )
            )
        }
    }

    @Test
    fun `usuniecie niezapisanego dodatkowego zdjecia wyrzuca je z listy`() = runTest {
        val vm = newViewModel()
        vm.addExtraPhoto(photo, CustomCapPhotoKind.OTHER)
        vm.removePendingExtra(vm.pendingExtras.single())

        assertTrue(vm.pendingExtras.isEmpty())
    }

    @Test
    fun `edycja usuwa zapisane zdjecie dodatkowe dopiero przy zapisie`() = runTest {
        val extra = CustomCapPhoto(11, File("e.jpg"), CustomCapPhotoKind.BACK_LABEL)
        val keep = CustomCapPhoto(12, File("k.jpg"), CustomCapPhotoKind.FRONT_LABEL)
        coEvery { repository.get(7) } returns CustomCap(7, File("x.jpg"), null, null, null, null, 1L, listOf(extra, keep))
        val vm = newViewModel(7)

        vm.removeSavedExtra(extra)

        assertEquals(listOf(keep), vm.savedExtras)
        coVerify(exactly = 0) { repository.update(any(), any(), any(), any(), any()) }

        vm.save()

        coVerify { repository.update(7, any(), null, emptyList(), setOf(11L)) }
    }
}
