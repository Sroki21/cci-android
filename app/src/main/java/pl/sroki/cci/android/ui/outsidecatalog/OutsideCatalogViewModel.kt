package pl.sroki.cci.android.ui.outsidecatalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import pl.sroki.cci.android.data.CustomCapRepository
import pl.sroki.cci.android.model.CustomCap
import javax.inject.Inject

@HiltViewModel
class OutsideCatalogViewModel @Inject constructor(
    repository: CustomCapRepository
) : ViewModel() {

    /** null = jeszcze nie wczytano (inaczej niż pusta lista, która jest normalnym stanem). */
    val caps: StateFlow<List<CustomCap>?> = repository.caps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
