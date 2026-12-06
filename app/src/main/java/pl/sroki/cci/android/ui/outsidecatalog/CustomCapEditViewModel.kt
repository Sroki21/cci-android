package pl.sroki.cci.android.ui.outsidecatalog

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import pl.sroki.cci.android.data.CustomCapRepository
import pl.sroki.cci.android.model.CustomCap
import pl.sroki.cci.android.model.CustomCapDetails
import pl.sroki.cci.android.model.CustomCapPhoto
import pl.sroki.cci.android.model.CustomCapPhotoKind
import pl.sroki.cci.android.model.NewCustomCapPhoto
import javax.inject.Inject

/** Argument trasy: id edytowanego kapsla, [NEW_CAP_ID] = dodawanie nowego. */
const val NEW_CAP_ID = -1L

private const val TAG = "CCI_CUSTOM_CAP"

sealed interface CustomCapEditEvent {
    /** Zapisano albo usunięto — ekran ma się zamknąć. */
    data object Finished : CustomCapEditEvent
}

@HiltViewModel
class CustomCapEditViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CustomCapRepository
) : ViewModel() {

    val capId: Long = savedStateHandle.get<Long>("capId") ?: NEW_CAP_ID
    val isNew: Boolean get() = capId == NEW_CAP_ID

    var name by mutableStateOf("")
    var country by mutableStateOf("")
    var producer by mutableStateOf("")
    var yearText by mutableStateOf("")

    /** Zdjęcie wybrane teraz (aparat/galeria); null przy edycji = zostaje dotychczasowe. */
    var newPhoto by mutableStateOf<Uri?>(null)
        private set

    /** Dodatkowe zdjęcia wybrane teraz, jeszcze niezapisane. */
    var pendingExtras by mutableStateOf<List<NewCustomCapPhoto>>(emptyList())
        private set

    /** Zapisane dodatkowe zdjęcia, które użytkownik usunął w formularzu (kasujemy przy zapisie). */
    private var removedExtraIds by mutableStateOf<Set<Long>>(emptySet())

    /** Zapisane dodatkowe zdjęcia bez tych, które właśnie usunięto. */
    val savedExtras: List<CustomCapPhoto>
        get() = existing?.extraPhotos.orEmpty().filter { it.id !in removedExtraIds }

    /** Dotychczasowe zdjęcie edytowanego kapsla. */
    var existing by mutableStateOf<CustomCap?>(null)
        private set

    var isLoading by mutableStateOf(!isNew)
        private set
    var isSaving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private val _events = Channel<CustomCapEditEvent>(Channel.BUFFERED)
    val events: Flow<CustomCapEditEvent> = _events.receiveAsFlow()

    val hasPhoto: Boolean get() = newPhoto != null || existing != null

    /** Rok pusty jest poprawny; niepusty musi być czterocyfrową liczbą. */
    val yearValid: Boolean get() = yearText.isEmpty() || parseYear(yearText) != null

    val canSave: Boolean get() = hasPhoto && yearValid && !isSaving && !isLoading

    init {
        if (!isNew) {
            viewModelScope.launch {
                val cap = repository.get(capId)
                if (cap == null) {
                    _events.send(CustomCapEditEvent.Finished)
                } else {
                    existing = cap
                    name = cap.name.orEmpty()
                    country = cap.country.orEmpty()
                    producer = cap.producer.orEmpty()
                    yearText = cap.year?.toString().orEmpty()
                    isLoading = false
                }
            }
        }
    }

    fun onPhotoPicked(uri: Uri) {
        newPhoto = uri
        error = null
    }

    fun addExtraPhoto(uri: Uri, kind: CustomCapPhotoKind) {
        pendingExtras = pendingExtras + NewCustomCapPhoto(uri, kind)
    }

    fun removePendingExtra(photo: NewCustomCapPhoto) {
        pendingExtras = pendingExtras - photo
    }

    fun removeSavedExtra(photo: CustomCapPhoto) {
        removedExtraIds = removedExtraIds + photo.id
    }

    fun onYearChange(text: String) {
        yearText = text.filter(Char::isDigit).take(4)
    }

    fun save() {
        if (!canSave) return
        isSaving = true
        error = null
        val details = CustomCapDetails(
            name = name,
            country = country,
            year = parseYear(yearText),
            producer = producer
        )
        val photo = newPhoto
        viewModelScope.launch {
            try {
                if (isNew) repository.add(checkNotNull(photo), details, pendingExtras)
                else repository.update(capId, details, photo, pendingExtras, removedExtraIds)
                _events.send(CustomCapEditEvent.Finished)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "zapis kapsla spoza katalogu nie powiódł się", e)
                error = "Nie udało się zapisać zdjęcia"
            } finally {
                isSaving = false
            }
        }
    }

    fun delete() {
        if (isNew || isSaving) return
        isSaving = true
        viewModelScope.launch {
            try {
                repository.delete(capId)
                _events.send(CustomCapEditEvent.Finished)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "usuwanie kapsla spoza katalogu nie powiodło się", e)
                error = "Nie udało się usunąć kapsla"
            } finally {
                isSaving = false
            }
        }
    }

    private fun parseYear(text: String): Int? =
        text.takeIf { it.length == 4 }?.toIntOrNull()?.takeIf { it in 1800..2100 }
}
