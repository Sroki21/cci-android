package pl.sroki.cci.android.ui.outsidecatalog

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import android.widget.Toast
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import coil.compose.AsyncImage
import pl.sroki.cci.android.model.CustomCapPhotoKind
import pl.sroki.cci.android.ui.catalog.picturesearch.CropScreen
import pl.sroki.cci.android.ui.catalog.picturesearch.newCameraFile
import pl.sroki.cci.android.ui.components.FullSizeLoader
import pl.sroki.cci.android.ui.components.PhotoViewerDialog
import pl.sroki.cci.android.ui.components.canExportPhotos
import pl.sroki.cci.android.ui.components.exportPhotoToGallery
import pl.sroki.cci.android.ui.components.ViewerPhoto
import pl.sroki.cci.android.ui.theme.ImageBackground

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomCapEditScreen(onBack: () -> Unit) {
    val viewModel = hiltViewModel<CustomCapEditViewModel>()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.events.collect { if (it is CustomCapEditEvent.Finished) onBack() }
    }

    // rememberSaveable z tego samego powodu co w PictureSearch: aparat to osobna aktywność,
    // a po odtworzeniu ekranu zwykłe remember gubiło adres i zrobione zdjęcie przepadało.
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // Do czego trafi następne zdjęcie: null = zdjęcie główne (kadrowane do koła), inaczej
    // dodatkowe danego rodzaju. Nazwa enuma, bo stan ma przeżyć odtworzenie ekranu.
    var targetKind by rememberSaveable { mutableStateOf<String?>(null) }
    var cropSource by rememberSaveable { mutableStateOf<Uri?>(null) }
    var sourceDialogFor by rememberSaveable { mutableStateOf<String?>(null) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }

    fun onPhotoReady(uri: Uri) {
        val kind = targetKind
        if (kind == null) cropSource = uri
        else viewModel.addExtraPhoto(uri, CustomCapPhotoKind.fromName(kind))
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) cameraUri?.let(::onPhotoReady)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val uri = createCameraUri(context)
            cameraUri = uri
            cameraLauncher.launch(uri)
        }
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::onPhotoReady)
    }

    fun launchGallery(kind: String?) {
        targetKind = kind
        galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    fun launchCamera(kind: String?) {
        targetKind = kind
        val hasPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            val uri = createCameraUri(context)
            cameraUri = uri
            cameraLauncher.launch(uri)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Kadrowanie zastępuje cały ekran, więc launchery muszą być zadeklarowane wyżej.
    cropSource?.let { source ->
        CropScreen(
            sourceUri = source,
            onConfirm = { cropped ->
                viewModel.onPhotoPicked(cropped)
                cropSource = null
            },
            onDismiss = { cropSource = null }
        )
        return
    }

    Scaffold(
        bottomBar = {
            if (!viewModel.isLoading) SaveBar(viewModel)
        },
        topBar = {
            TopAppBar(
                title = { Text(if (viewModel.isNew) "Nowy kapsel" else "Kapsel spoza katalogu") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Wstecz")
                    }
                },
                actions = {
                    if (!viewModel.isNew) {
                        IconButton(onClick = { confirmDelete = true }, enabled = !viewModel.isSaving) {
                            Icon(Icons.Filled.Delete, contentDescription = "Usuń")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        if (viewModel.isLoading) {
            Box(Modifier.padding(innerPadding)) { FullSizeLoader() }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Zdjęcie obok przycisków zamiast nad nimi — oszczędza ponad 200 dp wysokości.
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PhotoPreview(viewModel, onClick = { viewerIndex = 0 })
                PhotoSourceButtons(
                    onGallery = { launchGallery(null) },
                    onCamera = { launchCamera(null) },
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = viewModel.name,
                onValueChange = { viewModel.name = it },
                label = { Text("Nazwa (opcjonalnie)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = viewModel.country,
                    onValueChange = { viewModel.country = it },
                    label = { Text("Kraj") },
                    singleLine = true,
                    modifier = Modifier.weight(0.62f)
                )
                OutlinedTextField(
                    value = viewModel.yearText,
                    onValueChange = viewModel::onYearChange,
                    label = { Text("Rok") },
                    singleLine = true,
                    isError = !viewModel.yearValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.38f)
                )
            }
            if (!viewModel.yearValid) {
                Text(
                    "Rok podaj czterocyfrowo, np. 1998",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            OutlinedTextField(
                value = viewModel.producer,
                onValueChange = { viewModel.producer = it },
                label = { Text("Producent (opcjonalnie)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                "Dodatkowe zdjęcia",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 4.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CustomCapPhotoKind.entries.forEach { kind ->
                    AssistChip(
                        onClick = { sourceDialogFor = kind.name },
                        label = { Text(kind.label) }
                    )
                }
            }
            ExtraPhotos(viewModel, onOpen = { viewerIndex = it })
        }
    }

    sourceDialogFor?.let { kindName ->
        val kind = CustomCapPhotoKind.fromName(kindName)
        AlertDialog(
            onDismissRequest = { sourceDialogFor = null },
            title = { Text(kind.label) },
            text = { Text("Skąd wziąć zdjęcie?") },
            confirmButton = {
                TextButton(onClick = { sourceDialogFor = null; launchCamera(kindName) }) { Text("Aparat") }
            },
            dismissButton = {
                TextButton(onClick = { sourceDialogFor = null; launchGallery(kindName) }) { Text("Galeria") }
            }
        )
    }

    viewerIndex?.let { index ->
        PhotoViewerDialog(
            photos = remember(viewModel.newPhoto, viewModel.existing, viewModel.savedExtras, viewModel.pendingExtras) {
                viewerPhotos(viewModel)
            },
            startIndex = index,
            onDismiss = { viewerIndex = null },
            onDownload = if (canExportPhotos) { photo ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        exportPhotoToGallery(context, photo.model, photo.downloadName)
                    }
                    Toast.makeText(
                        context,
                        if (ok) "Zapisano w galerii (album CCI)" else "Nie udało się pobrać zdjęcia",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else null
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Usunąć kapsel?") },
            text = { Text("Zdjęcie i dane zostaną usunięte z telefonu. Tego nie da się cofnąć.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; viewModel.delete() }) { Text("Usuń") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Anuluj") } }
        )
    }
}

@Composable
private fun PhotoSourceButtons(onGallery: () -> Unit, onCamera: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onCamera, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.CameraAlt, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Aparat")
        }
        OutlinedButton(onClick = onGallery, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.PhotoLibrary, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Galeria")
        }
    }
}

/** Przycisk Zapisz przypięty do dołu — widoczny bez przewijania i nad klawiaturą. */
@Composable
private fun SaveBar(viewModel: CustomCapEditViewModel) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.navigationBarsPadding().imePadding()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            viewModel.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (!viewModel.hasPhoto) {
                Text(
                    "Dodaj zdjęcie, żeby zapisać kapsel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = viewModel::save,
                enabled = viewModel.canSave,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (viewModel.isSaving) {
                    CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                }
                Text("Zapisz")
            }
        }
    }
}

/** Zdjęcie główne jako koło — tak samo wygląda na liście, więc od razu widać efekt kadrowania. */
@Composable
private fun PhotoPreview(viewModel: CustomCapEditViewModel, onClick: () -> Unit) {
    val model: Any? = viewModel.newPhoto ?: viewModel.existing?.photo
    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(132.dp)
                .clip(CircleShape)
                .background(ImageBackground)
                .clickable(enabled = model != null, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            if (model != null) {
                AsyncImage(
                    model = model,
                    contentDescription = "Zdjęcie kapsla",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text("Brak zdjęcia", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class ExtraItem(
    val model: Any,
    val kind: CustomCapPhotoKind,
    val onRemove: () -> Unit
)

@Composable
private fun ExtraPhotos(viewModel: CustomCapEditViewModel, onOpen: (Int) -> Unit) {
    val items = viewModel.savedExtras.map { photo ->
        ExtraItem(photo.file, photo.kind) { viewModel.removeSavedExtra(photo) }
    } + viewModel.pendingExtras.map { photo ->
        ExtraItem(photo.uri, photo.kind) { viewModel.removePendingExtra(photo) }
    }
    if (items.isEmpty()) {
        Text(
            "Np. przód i tył etykiety — przydadzą się, gdy kapsel trafi kiedyś do katalogu.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    // Zdjęcie główne zajmuje indeks 0 w przeglądarce, o ile już je wybrano.
    val base = if ((viewModel.newPhoto ?: viewModel.existing?.photo) != null) 1 else 0
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(items) { position, item ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    AsyncImage(
                        model = item.model,
                        contentDescription = item.kind.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ImageBackground)
                            .clickable { onOpen(base + position) }
                    )
                    IconButton(
                        onClick = item.onRemove,
                        modifier = Modifier.align(Alignment.TopEnd).size(28.dp)
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Usuń zdjęcie: ${item.kind.label}")
                    }
                }
                Text(item.kind.label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Kolejność jak na ekranie: główne, zapisane dodatkowe, dopiero co dodane. */
private fun viewerPhotos(viewModel: CustomCapEditViewModel): List<ViewerPhoto> {
    val base = viewModel.name.trim().ifEmpty { "Kapsel" }
    fun photo(model: Any, label: String) = ViewerPhoto(model, label, downloadName = "$base - $label")
    return buildList {
        (viewModel.newPhoto ?: viewModel.existing?.photo)?.let { add(photo(it, "Zdjęcie główne")) }
        viewModel.savedExtras.forEach { add(photo(it.file, it.kind.label)) }
        viewModel.pendingExtras.forEach { add(photo(it.uri, it.kind.label)) }
    }
}

private fun createCameraUri(context: Context): Uri {
    val file = newCameraFile(context.cacheDir)
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}
