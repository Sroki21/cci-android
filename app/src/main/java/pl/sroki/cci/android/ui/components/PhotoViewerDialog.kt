package pl.sroki.cci.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

/** Zdjęcie do pokazania w przeglądarce; [model] to cokolwiek, co przyjmie Coil (plik, Uri, URL). */
data class ViewerPhoto(
    val model: Any,
    val label: String,
    /** Nazwa pliku podpowiadana przy pobieraniu (bez rozszerzenia). */
    val downloadName: String = label
)

private const val MAX_ZOOM = 6f
private const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * Pełnoekranowa przeglądarka: przesuwanie w bok między zdjęciami, szczypanie do przybliżenia,
 * dwukrotne dotknięcie przełącza powiększenie. Przy przybliżeniu przesuwanie w bok działa
 * na zdjęcie, nie na przełączanie zdjęć.
 */
@Composable
fun PhotoViewerDialog(
    photos: List<ViewerPhoto>,
    startIndex: Int,
    onDismiss: () -> Unit,
    /** Niepuste = w rogu pojawia się przycisk pobrania bieżącego zdjęcia. */
    onDownload: ((ViewerPhoto) -> Unit)? = null
) {
    if (photos.isEmpty()) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val pagerState = rememberPagerState(initialPage = startIndex.coerceIn(photos.indices)) { photos.size }
        var zoomed by remember { mutableStateOf(false) }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !zoomed,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                ZoomableImage(
                    model = photos[page].model,
                    contentDescription = photos[page].label,
                    onZoomedChange = { if (page == pagerState.currentPage) zoomed = it }
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Zamknij", tint = Color.White)
            }
            if (onDownload != null) {
                IconButton(
                    onClick = { onDownload(photos[pagerState.currentPage]) },
                    modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)
                ) {
                    Icon(Icons.Filled.Download, contentDescription = "Pobierz zdjęcie", tint = Color.White)
                }
            }
            val current = photos[pagerState.currentPage]
            Text(
                text = if (photos.size > 1) "${current.label} (${pagerState.currentPage + 1}/${photos.size})"
                else current.label,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(16.dp)
            )
        }
    }
}

@Composable
private fun ZoomableImage(
    model: Any,
    contentDescription: String,
    onZoomedChange: (Boolean) -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    // Przy skali k obraz może wyjechać poza środek o co najwyżej rozmiar·(k−1)/2 na oś.
    fun clamp(o: Offset, k: Float): Offset {
        val maxX = size.width * (k - 1f) / 2f
        val maxY = size.height * (k - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    fun update(newScale: Float, newOffset: Offset) {
        scale = newScale
        offset = clamp(newOffset, newScale)
        onZoomedChange(newScale > 1f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) update(1f, Offset.Zero) else update(DOUBLE_TAP_ZOOM, Offset.Zero)
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoomChange = event.calculateZoom()
                        val pan = event.calculatePan()
                        // Jednym palcem przy skali 1 nie przechwytujemy gestu — zostaje pagerowi.
                        if (scale > 1f || event.changes.size > 1) {
                            val newScale = (scale * zoomChange).coerceIn(1f, MAX_ZOOM)
                            // Punkt pod środkiem gestu ma zostać w miejscu, stąd offset
                            // liczony względem środka widoku: o' = d + pan − (k'/k)(d − o).
                            val d = event.changes.map { it.position }.let { pts ->
                                Offset(pts.map { it.x }.average().toFloat(), pts.map { it.y }.average().toFloat())
                            } - Offset(size.width / 2f, size.height / 2f)
                            val ratio = newScale / scale
                            update(newScale, d + pan - (d - offset) * ratio)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
    }
}
