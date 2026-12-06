package pl.sroki.cci.android.ui.catalog.purchased

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import pl.sroki.cci.android.model.Cap
import pl.sroki.cci.android.ui.catalog.caps.CapGridCard
import pl.sroki.cci.android.ui.components.ErrorWithRetry
import pl.sroki.cci.android.ui.components.FullSizeLoader

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurchasedScreen(
    onBack: () -> Unit,
    onCapClick: (Cap) -> Unit,
) {
    val viewModel = hiltViewModel<PurchasedViewModel>()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val total = (uiState as? PurchasedUiState.Success)?.total ?: 0
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (total > 0) "Zakupione ($total)" else "Zakupione") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Wstecz"
                    )
                }
            }
        )
    }) { innerPadding ->
        Box(Modifier.padding(innerPadding)) {
            when (val state = uiState) {
                is PurchasedUiState.Loading -> FullSizeLoader()
                is PurchasedUiState.Error ->
                    ErrorWithRetry(message = state.message, onRetry = viewModel::load)
                is PurchasedUiState.Success ->
                    if (state.caps.isEmpty()) EmptyPurchased()
                    else PurchasedGrid(state.caps, state.unavailable, viewModel::load, onCapClick)
            }
        }
    }
}

/**
 * Pusta zakładka to normalny stan, nie awaria — wszystkie zakupione kapsle mogą już siedzieć
 * w klaserach. Bez tego komunikatu wyglądała identycznie jak nieudane pobieranie.
 */
@Composable
private fun EmptyPurchased() {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            text = "Brak zakupionych kapsli poza klaserami",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun PurchasedGrid(
    caps: List<Cap>,
    unavailable: Int,
    onRetry: () -> Unit,
    onCapClick: (Cap) -> Unit
) {
    val grouped = remember(caps) {
        caps.groupBy { it.country }
            .entries
            .sortedBy { it.key }
            .map { (country, kapsle) -> country to kapsle.sortedByDescending { it.id } }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(8.dp)
    ) {
        if (unavailable > 0) {
            item(key = "unavailable", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Nie udało się pobrać $unavailable kapsli",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRetry) { Text("Ponów") }
                }
            }
        }
        grouped.forEach { (country, kapsle) ->
            item(
                key = "header_$country",
                span = { GridItemSpan(maxLineSpan) }
            ) {
                Text(
                    text = country,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 4.dp)
                )
            }
            items(kapsle, key = { it.id }) { cap ->
                CapGridCard(cap = cap, onClick = { onCapClick(cap) })
            }
        }
    }
}
