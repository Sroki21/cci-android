package pl.sroki.cci.android.ui.catalog.caps.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import pl.sroki.cci.android.ui.components.FullSizeLoader
import pl.sroki.cci.android.ui.theme.StatusInCollection
import pl.sroki.cci.android.ui.theme.StatusMissing
import pl.sroki.cci.android.ui.theme.StatusPurchased
import pl.sroki.cci.android.model.binder.CatalogStatus
import pl.sroki.cci.android.model.binder.FieldChange
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.model.Cap
import android.widget.Toast
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import coil.compose.AsyncImage

/** Jedno pole rozjazdu: etykieta, a pod nią „było" i „jest" (dla zdjęcia dwa obrazy obok siebie). */
@Composable
private fun ChangeRow(change: FieldChange) {
    val color = MaterialTheme.colorScheme.onErrorContainer
    Column {
        Text(
            text = change.label,
            color = color,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
        if (change.isImage) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top
            ) {
                ChangeImage(change.before, "Było")
                ChangeImage(change.after, "Jest")
            }
        } else {
            Text("Było: ${change.before}", color = color, style = MaterialTheme.typography.bodyMedium)
            Text("Jest: ${change.after}", color = color, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ChangeImage(url: String, caption: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AsyncImage(
            model = url.ifBlank { null },
            contentDescription = "Zdjęcie: ${caption.lowercase()}",
            modifier = Modifier.size(120.dp).clip(RoundedCornerShape(6.dp))
        )
        Text(
            text = caption,
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/** Okno „Znajdź w katalogu": zapisany kapsel (do porównania wzrokiem) i lista kandydatów z katalogu. */
@Composable
private fun FindInCatalogDialog(
    source: CachedCap,
    candidates: List<Cap>?,
    loading: Boolean,
    error: String?,
    onPick: (Cap) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Znajdź w katalogu") },
        text = {
            Column {
                Text("Szukam kapsla, który zastąpił zapisany:", style = MaterialTheme.typography.bodySmall)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    AsyncImage(
                        model = source.imageUrl.ifBlank { null },
                        contentDescription = "Zapisany kapsel",
                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(6.dp))
                    )
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(
                            source.name.ifBlank { "Kapsel ${source.capId}" },
                            fontWeight = FontWeight.Bold
                        )
                        Text(source.country, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
                when {
                    loading -> Box(
                        Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator() }
                    error != null -> Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    candidates.isNullOrEmpty() -> Text(
                        "Nic nie znaleziono pod tą nazwą.",
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(candidates, key = { it.id }) { candidate ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(candidate) }
                                    .padding(vertical = 8.dp)
                            ) {
                                AsyncImage(
                                    model = candidate.imageUrl.ifBlank { null },
                                    contentDescription = "Zdjęcie kapsla ${candidate.id}",
                                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(4.dp))
                                )
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(
                                        "${candidate.id} · ${candidate.description.orEmpty().ifBlank { "bez nazwy" }}",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        if (candidate.country.equals(source.country, ignoreCase = true)) {
                                            "${candidate.country} · ten sam kraj"
                                        } else {
                                            candidate.country
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zamknij") } },
    )
}

@Composable
private fun DriftBanner(
    status: CatalogStatus?,
    changes: List<FieldChange>,
    onKeep: () -> Unit,
    onAccept: () -> Unit,
    onUnlink: () -> Unit,
    onFindInCatalog: () -> Unit,
) {
    // Wyczerpujacy when — nowy status w CatalogStatus wymusi decyzje, czy pokazac tu baner.
    val message = when (status) {
        CatalogStatus.SWAPPED -> "Uwaga: pod tym ID jest teraz inny kapsel niż zapisany."
        CatalogStatus.UPDATED -> "Ten kapsel zmienił się w katalogu."
        CatalogStatus.MISSING -> "Ten kapsel zniknął z katalogu."
        CatalogStatus.PRODUCER_REMOVED ->
            "Wybrany producent/kraj już nie istnieje w katalogu — wybierz ponownie w polu \"Kraj\"."
        CatalogStatus.OK, CatalogStatus.UNKNOWN, null -> return
    }
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        androidx.compose.foundation.layout.Column(Modifier.padding(12.dp)) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium
            )
            if ((status == CatalogStatus.UPDATED || status == CatalogStatus.SWAPPED) && changes.isNotEmpty()) {
                // Przewijalne i z limitem wysokości: zdjęcia „było / jest" są duże, a pod banerem
                // musi się jeszcze zmieścić reszta szczegółów kapsla.
                androidx.compose.foundation.layout.Column(
                    Modifier
                        .padding(top = 8.dp)
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    changes.forEach { change -> ChangeRow(change) }
                }
            }
            if (status == CatalogStatus.SWAPPED) {
                // Pod tym ID jest inny kapsel; właściwy mógł dostać inny numer. Szukamy go po
                // zapisanej nazwie i kraju, żeby użytkownik nie musiał zgadywać numeru.
                TextButton(onClick = onFindInCatalog) { Text("Znajdź w katalogu") }
            }
            Row {
                // PRODUCER_REMOVED wynika z wiszącego selectedProducerId, którego ani „Zachowaj",
                // ani „Zaakceptuj nowy" nie ruszają — oba tylko ustawiłyby OK w Roomie, a następny
                // skan kolekcji znów by oflagował. Trwale rozwiązuje to wybór producenta w polu
                // „Kraj" (zgodnie z treścią banera) albo „Odepnij"; te dwa przyciski chowamy.
                if (status != CatalogStatus.PRODUCER_REMOVED) {
                    TextButton(onClick = onKeep) { Text("Zachowaj") }
                }
                // Kapsla usuniętego z katalogu nie da się "zaakceptować" — nie ma czego pobrać.
                if (status != CatalogStatus.MISSING && status != CatalogStatus.PRODUCER_REMOVED) {
                    TextButton(onClick = onAccept) { Text("Zaakceptuj nowy") }
                }
                TextButton(onClick = onUnlink) { Text("Odepnij") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapDetailScreen(
    id: Int,
    onBack: () -> Unit,
    onProducerClick: (String) -> Unit = {},
    onCapNumberClick: (Long) -> Unit = {},
) {
    val viewModel = hiltViewModel<CapDetailViewModel>()
    val uiState = viewModel.capDetailUiState
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    var statusMenuExpanded by remember { mutableStateOf(false) }
    val snackbarState = remember { SnackbarHostState() }

    LaunchedEffect(id) {
        viewModel.getCap(id)
    }

    var confirmCandidate by remember { mutableStateOf<Cap?>(null) }
    var showFind by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // Po podmianie ten numer nie ma już miejsca w klaserze — informujemy i wracamy do listy.
    LaunchedEffect(viewModel.replacedWithId) {
        val newId = viewModel.replacedWithId ?: return@LaunchedEffect
        Toast.makeText(
            context, "Podmieniono na kapsel $newId. Stary wrócił na listę Zakupione.",
            Toast.LENGTH_LONG
        ).show()
        onBack()
    }

    LaunchedEffect(viewModel.assignmentError) {
        val err = viewModel.assignmentError ?: return@LaunchedEffect
        snackbarState.showSnackbar(err)
        viewModel.dismissError()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = "$id")
                        Spacer(Modifier.weight(1f))
                        if (uiState is CapDetailUiState.Success && isLoggedIn) {
                            val (label, color) = when (uiState.status) {
                                CapStatus.IN_COLLECTION -> "W kolekcji" to StatusInCollection
                                CapStatus.PURCHASED -> "Zakupiony" to StatusPurchased
                                CapStatus.MISSING -> "Brak" to StatusMissing
                            }
                            Box {
                                Text(
                                    text = label,
                                    color = color,
                                    modifier = Modifier.clickable { statusMenuExpanded = true }
                                )
                                DropdownMenu(
                                    expanded = statusMenuExpanded,
                                    onDismissRequest = { statusMenuExpanded = false }
                                ) {
                                    if (uiState.status != CapStatus.PURCHASED) {
                                        DropdownMenuItem(
                                            text = { Text("Zakupiony", color = StatusPurchased) },
                                            onClick = {
                                                viewModel.setStatus(CapStatus.PURCHASED)
                                                statusMenuExpanded = false
                                            }
                                        )
                                    }
                                    if (uiState.status != CapStatus.MISSING) {
                                        DropdownMenuItem(
                                            text = { Text("Brak", color = StatusMissing) },
                                            onClick = {
                                                viewModel.setStatus(CapStatus.MISSING)
                                                statusMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Wstecz"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding)) {
            when (uiState) {
                is CapDetailUiState.Error -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("Nie udało się załadować kapsla")
                    TextButton(onClick = { viewModel.getCap(id) }) { Text("Spróbuj ponownie") }
                }
                is CapDetailUiState.Loading -> FullSizeLoader()
                is CapDetailUiState.Success -> Column {
                    viewModel.storedForSearch?.let { source ->
                        if (showFind && (viewModel.candidates != null || viewModel.candidatesLoading)) {
                            FindInCatalogDialog(
                                source = source,
                                candidates = viewModel.candidates,
                                loading = viewModel.candidatesLoading,
                                error = viewModel.candidatesError,
                                onPick = { confirmCandidate = it },
                                onDismiss = { showFind = false; viewModel.dismissFind() },
                            )
                        }
                        confirmCandidate?.let { candidate ->
                            val place = uiState.binderInfo?.let {
                                "klaser \"${it.binderName}\", strona ${it.pageNumber}, pozycja ${it.position}"
                            } ?: "to samo miejsce w klaserze"
                            AlertDialog(
                                onDismissRequest = { confirmCandidate = null },
                                title = { Text("Podmienić kapsel?") },
                                text = {
                                    Text(
                                        "W miejscu: $place\n\n" +
                                            "kapsel ${source.capId} zostanie zastąpiony kapslem ${candidate.id} " +
                                            "(${candidate.description.orEmpty().ifBlank { "bez nazwy" }}, ${candidate.country}).\n\n" +
                                            "Stary kapsel zostaje w kolekcji i wraca na listę Zakupione."
                                    )
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        viewModel.replaceWith(candidate)
                                        confirmCandidate = null
                                        showFind = false
                                    }) { Text("Podmień") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { confirmCandidate = null }) { Text("Anuluj") }
                                },
                            )
                        }
                    }
                    DriftBanner(
                        status = viewModel.catalogStatus,
                        changes = viewModel.catalogChanges,
                        onKeep = viewModel::keepSnapshot,
                        onAccept = viewModel::acceptNew,
                        onUnlink = viewModel::unlinkFlagged,
                        onFindInCatalog = {
                            showFind = true
                            viewModel.findInCatalog()
                        },
                    )
                    CapDetailView(
                        cap = uiState.cap,
                        status = uiState.status,
                        binderInfo = uiState.binderInfo,
                        binders = if (isLoggedIn) viewModel.binders else emptyList(),
                        binderPages = viewModel.binderPages,
                        selectedBinderId = viewModel.selectedBinderId,
                        selectedPageId = viewModel.selectedPageId,
                        selectedPosition = viewModel.selectedPosition,
                        isSaving = viewModel.isSaving,
                        binderSuggestion = viewModel.binderSuggestion,
                        onSuggestionClick = viewModel::applySuggestion,
                        onBinderSelected = viewModel::onBinderSelected,
                        onPageSelected = viewModel::onPageSelected,
                        onPositionSelected = viewModel::onPositionSelected,
                        onProducerClick = onProducerClick,
                        onProducerSelected = viewModel::selectProducer,
                        onCapNumberClick = onCapNumberClick,
                    )
                }
            }
        }
    }
}
