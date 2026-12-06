package pl.sroki.cci.android.ui.statistics.verification

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.compose.AsyncImage
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import pl.sroki.cci.android.data.CatalogRateLimiter
import pl.sroki.cci.android.data.ScanProgress
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.model.binder.CatalogStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionVerificationScreen(
    onBack: () -> Unit,
    onCapClick: (Long) -> Unit,
) {
    val viewModel = hiltViewModel<CollectionVerificationViewModel>()
    val flagged by viewModel.flaggedCaps.collectAsStateWithLifecycle()
    val scan by viewModel.scan.collectAsStateWithLifecycle()
    val waitSeconds by viewModel.waitSeconds.collectAsStateWithLifecycle()
    val resume by viewModel.resume.collectAsStateWithLifecycle()

    // Od Androida 13 powiadomienie wymaga zgody. Bez niej przebieg i tak rusza (usługa działa,
    // a status widać na tym ekranie), więc odmowa niczego nie blokuje — pytamy tylko raz przy
    // starcie, żeby postęp był widoczny także poza aplikacją.
    val context = LocalContext.current
    var pendingResume by remember { mutableStateOf<Boolean?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        pendingResume?.let { viewModel.start(it) }
        pendingResume = null
    }
    fun startScan(resumeRun: Boolean) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingResume = resumeRun
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.start(resumeRun)
        }
    }

    // „Odepnij" mutuje kolekcję w API i Firestore, i nie da się tego cofnąć — pytamy najpierw.
    var doOdpiecia by remember { mutableStateOf<CachedCap?>(null) }

    doOdpiecia?.let { cap ->
        AlertDialog(
            onDismissRequest = { doOdpiecia = null },
            title = { Text("Odpiąć kapsel?") },
            text = {
                Text(
                    "${cap.name.ifBlank { "Kapsel ${cap.capId}" }} zniknie z klasera i wróci " +
                        "na listę Zakupione. Tej operacji nie można cofnąć."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.unlink(cap.capId)
                    doOdpiecia = null
                }) { Text("Odepnij") }
            },
            dismissButton = {
                TextButton(onClick = { doOdpiecia = null }) { Text("Anuluj") }
            },
        )
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Weryfikacja kolekcji") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Wstecz")
                }
            }
        )
    }) { innerPadding ->
        Column(Modifier.padding(innerPadding).fillMaxSize()) {
            if (scan.running) {
                // Dopóki nie znamy liczby kapsli, pasek ma być nieokreślony. Wyliczony postęp
                // 0/0 stał nieruchomo na zerze i faza zbierania listy wyglądała jak zawieszenie.
                if (scan.total > 0) {
                    LinearProgressIndicator(
                        progress = { scan.done.toFloat() / scan.total },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (scan.total > 0) "Sprawdzono ${scan.done} z ${scan.total}" else "Przygotowanie…"
                        )
                        if (scan.total > 0) {
                            Text(
                                "Ok. ${minutesLeft(scan.total - scan.done)} min do końca",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (waitSeconds > 0) {
                            Text(
                                "Limit zapytań serwera — czekam $waitSeconds s",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (scan.failed > 0) {
                            Text(
                                "Niesprawdzone: ${scan.failed}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    TextButton(onClick = viewModel::cancelScan) { Text("Anuluj") }
                }
            } else {
                val pending = resume
                if (pending != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { startScan(true) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Wznów (${pending.done}/${pending.total})") }
                        OutlinedButton(
                            onClick = { startScan(false) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Zacznij od nowa") }
                    }
                } else {
                    Button(
                        onClick = { startScan(false) },
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    ) { Text("Zweryfikuj całość") }
                }
                ScanResultNote(scan)
            }

            if (flagged.isEmpty()) {
                // „Brak rozjazdów" tylko po przebiegu, który naprawdę sprawdził wszystko —
                // wcześniej ten sam napis pokazywał się także po skanie, który po cichu
                // pominął większość kolekcji.
                if (!scan.running) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (scan.finished && !scan.cancelled && !scan.aborted && scan.failed == 0) {
                                "Brak rozjazdów"
                            } else {
                                "Brak znanych rozjazdów. Uruchom weryfikację, żeby sprawdzić całą kolekcję."
                            },
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn {
                    items(flagged, key = { it.capId }) { cap ->
                        FlaggedRow(
                            cap = cap,
                            onClick = { onCapClick(cap.capId) },
                            onKeep = { viewModel.keep(cap.capId) },
                            onAccept = { viewModel.acceptNew(cap.capId) },
                            onUnlink = { doOdpiecia = cap },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun FlaggedRow(
    cap: CachedCap,
    onClick: () -> Unit,
    onKeep: () -> Unit,
    onAccept: () -> Unit,
    onUnlink: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = cap.imageUrl,
                contentDescription = null,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(4.dp))
            )
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(
                    text = cap.name.ifBlank { "Kapsel ${cap.capId}" },
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = statusLabel(cap.catalogStatus),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        ChangesSummary(cap)
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            // Te same reguły co baner w szczegółach kapsla (CapDetailScreen): PRODUCER_REMOVED
            // rozwiązuje tylko wybór producenta albo „Odepnij", a z usuniętego kapsla nie ma
            // czego pobrać.
            if (cap.catalogStatus != CatalogStatus.PRODUCER_REMOVED) {
                TextButton(onClick = onKeep) { Text("Zachowaj") }
            }
            if (cap.catalogStatus != CatalogStatus.MISSING &&
                cap.catalogStatus != CatalogStatus.PRODUCER_REMOVED
            ) {
                TextButton(onClick = onAccept) { Text("Zaakceptuj nowy") }
            }
            TextButton(onClick = onUnlink) { Text("Odepnij") }
        }
    }
}

/** Zapytania idą co ok. 1,1 s (limit serwera 60/min) — stąd szacunek czasu do końca. */
private fun minutesLeft(remaining: Int): Int =
    kotlin.math.ceil(remaining * (CatalogRateLimiter.MIN_INTERVAL_MS / 1000.0) / 60.0).toInt().coerceAtLeast(1)

/** Wynik ostatniego przebiegu: nigdy „wszystko w porządku", jeśli coś zostało niesprawdzone. */
@Composable
private fun ScanResultNote(scan: ScanProgress) {
    if (!scan.finished) return
    val (text, isProblem) = when {
        scan.challengeBlocked ->
            "Cloudflare wymaga potwierdzenia, że jesteś człowiekiem. Zostań w aplikacji i kliknij " +
                "„Wznów\" — test przejdzie się sam. Sprawdzono ${scan.done} z ${scan.total}." to true
        scan.aborted ->
            "Przerwano — katalog nie odpowiada. Sprawdzono ${scan.done} z ${scan.total}." to true
        scan.cancelled ->
            "Anulowano. Sprawdzono ${scan.done} z ${scan.total}." to false
        scan.failed > 0 ->
            "Sprawdzono ${scan.done} z ${scan.total}, niesprawdzone: ${scan.failed}. " +
                "„Wznów\" spróbuje ich ponownie." to true
        else -> "Sprawdzono całą kolekcję (${scan.total})." to false
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp)
    )
}

/** „Co się zmieniło" pod nazwą kapsla: tekst „było → jest", dla zdjęcia dwie miniatury. */
@Composable
private fun ChangesSummary(cap: CachedCap) {
    val changes = cap.changes()
    if (changes.isEmpty()) {
        // MISSING i PRODUCER_REMOVED nie mają pary „było → jest"; rozjazd sprzed zapamiętywania
        // świeżych wartości ma ją dopiero po ponownej weryfikacji albo otwarciu kapsla.
        if (!cap.hasFresh && (cap.catalogStatus == CatalogStatus.UPDATED ||
                cap.catalogStatus == CatalogStatus.SWAPPED)
        ) {
            Text(
                text = "Szczegóły zmiany po ponownej weryfikacji lub po otwarciu kapsla",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        return
    }
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        changes.forEach { change ->
            if (change.isImage) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Zdjęcie:", style = MaterialTheme.typography.bodySmall)
                    ChangeThumbnail(change.before, "było")
                    Text("→", modifier = Modifier.padding(horizontal = 6.dp))
                    ChangeThumbnail(change.after, "jest")
                }
            } else {
                Text(
                    text = "${change.label}: ${change.before} → ${change.after}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun ChangeThumbnail(url: String, description: String) {
    Column(
        Modifier.padding(start = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AsyncImage(
            model = url.ifBlank { null },
            contentDescription = "Zdjęcie: $description",
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(4.dp))
        )
        Text(description, style = MaterialTheme.typography.labelSmall)
    }
}

// Wyczerpujacy when bez galezi else: dodanie statusu do CatalogStatus przestanie sie
// kompilowac, dopoki nie dostanie tu etykiety.
private fun statusLabel(status: CatalogStatus): String = when (status) {
    CatalogStatus.SWAPPED -> "Podmieniony — inny kapsel pod tym ID"
    CatalogStatus.UPDATED -> "Zmieniony w katalogu"
    CatalogStatus.MISSING -> "Usunięty z katalogu"
    CatalogStatus.PRODUCER_REMOVED -> "Wybrany producent/kraj już nie istnieje"
    CatalogStatus.OK -> "Zgodny z katalogiem"
    CatalogStatus.UNKNOWN -> "Niesprawdzony"
}
