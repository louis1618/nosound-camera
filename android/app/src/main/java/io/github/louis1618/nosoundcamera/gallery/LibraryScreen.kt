package io.github.louis1618.nosoundcamera.gallery

import android.content.IntentSender
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Gif
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Panorama
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Portrait
import androidx.compose.material.icons.rounded.RawOn
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.Timelapse
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.ui.GlassButton
import io.github.louis1618.nosoundcamera.ui.GlassChip
import io.github.louis1618.nosoundcamera.ui.GlassToasts
import io.github.louis1618.nosoundcamera.ui.GlassIconButton
import io.github.louis1618.nosoundcamera.ui.GlassMenuItem
import io.github.louis1618.nosoundcamera.ui.GlassOverlayHost
import io.github.louis1618.nosoundcamera.ui.GlassSection
import io.github.louis1618.nosoundcamera.ui.GlassSegmented
import io.github.louis1618.nosoundcamera.ui.GlassStyle
import io.github.louis1618.nosoundcamera.ui.GlassSurface
import io.github.louis1618.nosoundcamera.ui.GlassTabBar
import io.github.louis1618.nosoundcamera.ui.GlassToolbar
import io.github.louis1618.nosoundcamera.ui.GlassValueRow
import io.github.louis1618.nosoundcamera.ui.IosBlue
import io.github.louis1618.nosoundcamera.ui.IosOrange
import io.github.louis1618.nosoundcamera.ui.IosRed
import io.github.louis1618.nosoundcamera.ui.LabelSecondary
import io.github.louis1618.nosoundcamera.ui.LocalBackdrop
import io.github.louis1618.nosoundcamera.ui.LocalGlassOverlay
import io.github.louis1618.nosoundcamera.ui.ToolbarIcon
import io.github.louis1618.nosoundcamera.ui.anchor
import io.github.louis1618.nosoundcamera.ui.capsule
import io.github.louis1618.nosoundcamera.ui.glass
import io.github.louis1618.nosoundcamera.ui.rememberAnchor
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val TileBackground = Color(0xFF1C1C1E)
private val GridGap = 1.5.dp

/** What the gallery is showing on top of the tabs. */
data class ViewerRequest(val album: Album?, val startId: Long, val fromCamera: Boolean = false, val external: MediaItem? = null, val info: Boolean = false)

/** Actions the gallery needs from its activity. */
interface GalleryHost {
    fun launch(sender: IntentSender, after: (() -> Unit)? = null)
    fun share(items: List<MediaItem>)
    fun edit(item: MediaItem)
    fun requestAccess()
    fun unlock()
    fun finishGallery()
    fun openWith(item: MediaItem)
    fun useAs(item: MediaItem)
    fun copy(item: MediaItem)
    fun openMap(lat: Double, lon: Double)
    fun saveLiveAsVideo(item: MediaItem)
    val access: MediaAccess
}

enum class MediaAccess { FULL, PARTIAL, NONE }

/**
 * The in-app Photos: a Library tab (Years · Months · All) and a Collections tab with albums,
 * media types and Recently Deleted, an album browser and the full-screen viewer, all with
 * Liquid Glass chrome over the content.
 */
@Composable
fun GalleryRoot(vm: GalleryViewModel, host: GalleryHost, start: ViewerRequest?, initialTab: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab) }
    var album by remember { mutableStateOf<Album?>(null) }
    var viewer by remember { mutableStateOf(start) }
    var searching by remember { mutableStateOf(false) }
    val libraryGrid = rememberLazyGridState()

    GalleryToastEffect(vm)

    GlassOverlayHost {
        val backdrop = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                if (tab == 0 || vm.secure) {
                    LibraryContent(vm, host, libraryGrid) { item -> viewer = ViewerRequest(null, item.id) }
                } else {
                    CollectionsContent(vm, host, onOpenAlbum = { album = it })
                }
            }
            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                if (tab == 0 || vm.secure) {
                    LibraryChrome(vm, host, libraryGrid)
                } else {
                    CollectionsChrome()
                }
                BottomBar(vm, host, tab, onTab = { tab = it }, onSearch = { searching = true })
            }

            AnimatedVisibility(
                album != null,
                enter = slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = 500f)) { it },
                exit = slideOutHorizontally(tween(260)) { it },
            ) {
                val shown = remember { mutableStateOf(album) }
                if (album != null) shown.value = album
                shown.value?.let { a ->
                    AlbumScreen(vm, host, a, onBack = { album = null; vm.endSelection() }, onOpen = { viewer = ViewerRequest(a, it.id) })
                }
            }

            AnimatedVisibility(searching, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
                SearchScreen(vm, onClose = { searching = false }, onOpen = { viewer = ViewerRequest(null, it.id) }, onOpenAlbum = { searching = false; album = it })
            }

            AnimatedVisibility(viewer != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(200))) {
                val shown = remember { mutableStateOf(viewer) }
                if (viewer != null) shown.value = viewer
                // Wait for the first load so the pager opens on the requested item instead of item 0.
                if (shown.value != null && !vm.loaded && shown.value?.external == null) Box(Modifier.fillMaxSize().background(Color.Black))
                shown.value?.takeIf { vm.loaded || it.external != null }?.let { req ->
                    MediaViewer(
                        vm = vm,
                        host = host,
                        request = req,
                        onClose = {
                            if (req.fromCamera || req.external != null) host.finishGallery()
                            viewer = null
                        },
                        onShowLibrary = {
                            viewer = null
                            album = null
                            tab = 0
                        },
                    )
                }
            }
            GalleryToast(vm)
        }
    }
    BackHandler(enabled = vm.selecting && viewer == null) { vm.endSelection() }
}

// MARK: library

private enum class LibraryScale { YEARS, MONTHS, ALL }

private val scaleState = mutableStateOf(LibraryScale.ALL)
private val columnsState = mutableIntStateOf(3)
private val columnSteps = listOf(1, 3, 5, 9)

@Composable
private fun LibraryContent(vm: GalleryViewModel, host: GalleryHost, grid: LazyGridState, onOpen: (MediaItem) -> Unit) {
    val items = vm.library
    val scope = rememberCoroutineScope()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val padding = PaddingValues(top = top + 92.dp, bottom = bottom + 132.dp)

    if (vm.loaded && items.isEmpty()) {
        EmptyLibrary(vm, host)
        return
    }
    when (scaleState.value) {
        LibraryScale.ALL -> {
            // Like Photos, the newest item is at the bottom and the grid opens there.
            var scrolledToEnd by remember { mutableStateOf(false) }
            LaunchedEffect(items.size) {
                if (items.isEmpty()) return@LaunchedEffect
                val atEnd = !grid.canScrollForward
                if (!scrolledToEnd || atEnd) {
                    grid.scrollToItem(items.size - 1 + accessHeaderCount(vm, host))
                    scrolledToEnd = true
                }
            }
            MediaGrid(
                items = items,
                columns = columnsState.intValue,
                onColumns = { columnsState.intValue = it },
                state = grid,
                contentPadding = padding,
                vm = vm,
                onOpen = onOpen,
                header = if (!vm.secure && host.access != MediaAccess.FULL) {
                    { AccessBanner(host) }
                } else {
                    null
                },
            )
        }
        LibraryScale.MONTHS -> PeriodCards(items, byYear = false, padding = padding) { first ->
            scaleState.value = LibraryScale.ALL
            scope.launch { grid.scrollToItem(items.indexOf(first).coerceAtLeast(0) + accessHeaderCount(vm, host)) }
        }
        LibraryScale.YEARS -> PeriodCards(items, byYear = true, padding = padding) { first ->
            scaleState.value = LibraryScale.ALL
            scope.launch { grid.scrollToItem(items.indexOf(first).coerceAtLeast(0) + accessHeaderCount(vm, host)) }
        }
    }
}

private fun accessHeaderCount(vm: GalleryViewModel, host: GalleryHost) = if (!vm.secure && host.access != MediaAccess.FULL) 1 else 0

@Composable
private fun LibraryChrome(vm: GalleryViewModel, host: GalleryHost, grid: LazyGridState) {
    val items = vm.library
    val subtitle by remember(items) {
        derivedStateOf {
            val visible = grid.layoutInfo.visibleItemsInfo
            val mid = visible.getOrNull(visible.size / 2)?.index ?: (items.size - 1)
            val item = items.getOrNull((mid - accessHeaderCount(vm, host)).coerceIn(0, max(0, items.size - 1)))
            item?.let { monthTitle(it.date) } ?: ""
        }
    }
    val countText = stringResource(R.string.items_count, items.size)
    TopScrim()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Row(
        Modifier.fillMaxWidth().padding(top = top + 6.dp, start = 18.dp, end = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(if (vm.secure) R.string.session_title else R.string.library),
                color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, style = shadowed,
            )
            Text(
                if (scaleState.value == LibraryScale.ALL) subtitle.ifEmpty { countText } else countText,
                color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = shadowed,
            )
        }
        if (vm.secure) {
            GlassButton(stringResource(R.string.unlock_to_view), onClick = host::unlock, icon = Icons.Rounded.Lock)
        } else if (scaleState.value == LibraryScale.ALL && items.isNotEmpty()) {
            if (vm.selecting) {
                GlassButton(stringResource(R.string.cancel), onClick = vm::endSelection)
            } else {
                GlassButton(stringResource(R.string.select), onClick = { vm.selecting = true })
            }
        }
    }
}

@Composable
private fun CollectionsChrome() {
    TopScrim()
}

@Composable
private fun TopScrim() {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        Modifier
            .fillMaxWidth()
            .height(top + 110.dp)
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Black.copy(alpha = 0.35f), Color.Transparent))),
    )
}

private val shadowed = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1f), 6f))

@Composable
private fun BottomBar(vm: GalleryViewModel, host: GalleryHost, tab: Int, onTab: (Int) -> Unit, onSearch: () -> Unit) {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(bottom + 150.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))),
        )
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottom + 10.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (vm.selecting) {
                SelectionToolbar(vm, host, trashMode = false)
                return@Column
            }
            if ((tab == 0 || vm.secure) && vm.library.isNotEmpty()) {
                GlassSurface(Modifier.width(260.dp), shape = capsule()) {
                    Box(Modifier.padding(3.dp)) {
                        GlassSegmented(
                            listOf(stringResource(R.string.years), stringResource(R.string.months), stringResource(R.string.all_photos)),
                            scaleState.value.ordinal,
                            onSelect = { scaleState.value = LibraryScale.entries[it] },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!vm.secure) {
                    GlassTabBar(
                        listOf(
                            Icons.Rounded.PhotoLibrary to stringResource(R.string.library),
                            Icons.Rounded.Collections to stringResource(R.string.collections),
                        ),
                        selected = tab,
                        onSelect = onTab,
                    )
                } else {
                    GlassIconButton(Icons.Rounded.CameraAlt, stringResource(R.string.camera), size = 54.dp, rotateWithDevice = false, onClick = host::finishGallery)
                }
                Spacer(Modifier.weight(1f))
                if (!vm.secure) {
                    GlassIconButton(Icons.Rounded.Search, stringResource(R.string.search), size = 58.dp, rotateWithDevice = false, onClick = onSearch)
                }
            }
        }
    }
}

/** Share · "N Selected" · Favourite · Delete (or Recover/Delete in Recently Deleted). */
@Composable
private fun SelectionToolbar(vm: GalleryViewModel, host: GalleryHost, trashMode: Boolean) {
    val selected = vm.selected()
    val count = selected.size
    val overlay = LocalGlassOverlay.current
    val more = rememberAnchor()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (trashMode) {
            GlassButton(stringResource(R.string.delete), destructive = true, enabled = count > 0, onClick = {
                vm.deleteForever(selected)?.let { host.launch(it) { vm.endSelection() } }
            })
        } else {
            GlassIconButton(Icons.Rounded.IosShare, stringResource(R.string.share), size = 50.dp, rotateWithDevice = false, onClick = {
                if (count > 0) host.share(selected)
            })
        }
        Spacer(Modifier.weight(1f))
        GlassSurface(shape = capsule()) {
            Text(
                if (count == 0) stringResource(R.string.select_items) else stringResource(R.string.n_selected, count),
                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        if (trashMode) {
            GlassButton(stringResource(R.string.recover), enabled = count > 0, onClick = {
                vm.restore(selected)?.let { host.launch(it) { vm.endSelection() } }
            })
        } else {
            GlassIconButton(Icons.Rounded.MoreHoriz, stringResource(R.string.more), size = 50.dp, rotateWithDevice = false, modifier = Modifier.anchor(more), onClick = {
                if (count == 0) return@GlassIconButton
                val allFavorite = selected.all { it.favorite }
                overlay?.showMenu(
                    more.bounds,
                    listOf(
                        listOf(
                            GlassMenuItem(
                                stringResource0(if (allFavorite) R.string.unfavorite else R.string.favorite, vm),
                                if (allFavorite) Icons.Rounded.FavoriteBorder else Icons.Rounded.Favorite,
                            ) { vm.setFavorite(selected, !allFavorite)?.let { host.launch(it) } },
                        ),
                    ),
                )
            })
            Spacer(Modifier.width(10.dp))
            GlassIconButton(Icons.Rounded.DeleteOutline, stringResource(R.string.delete), size = 50.dp, rotateWithDevice = false, iconTint = if (count > 0) Color.White else LabelSecondary, onClick = {
                if (count > 0) vm.trash(selected)?.let { host.launch(it) { vm.endSelection() } } ?: vm.endSelection()
            })
        }
    }
}

private fun stringResource0(id: Int, vm: GalleryViewModel): String = vm.getApplication<android.app.Application>().getString(id)

@Composable
private fun AccessBanner(host: GalleryHost) {
    GlassSurface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), shape = RoundedCornerShape(22.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PhotoLibrary, null, tint = IosBlue, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(if (host.access == MediaAccess.PARTIAL) R.string.limited_access else R.string.photo_access),
                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(if (host.access == MediaAccess.PARTIAL) R.string.limited_body else R.string.no_access_body),
                    color = LabelSecondary, fontSize = 13.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassButton(stringResource(if (host.access == MediaAccess.PARTIAL) R.string.manage else R.string.allow_access), onClick = host::requestAccess, prominent = true)
        }
    }
}

@Composable
private fun EmptyLibrary(vm: GalleryViewModel, host: GalleryHost) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.PhotoLibrary, null, tint = LabelSecondary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.no_photos), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.no_photos_body), color = LabelSecondary, fontSize = 15.sp)
        if (!vm.secure && host.access != MediaAccess.FULL) {
            Spacer(Modifier.height(20.dp))
            GlassButton(stringResource(R.string.allow_all), onClick = host::requestAccess, prominent = true)
        }
    }
}

// MARK: grid

/**
 * The Photos grid: square tiles with hairline gaps, video durations and favourite hearts,
 * pinch to change the number of columns, tap or drag across tiles to select.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaGrid(
    items: List<MediaItem>,
    columns: Int,
    onColumns: (Int) -> Unit,
    state: LazyGridState,
    contentPadding: PaddingValues,
    vm: GalleryViewModel,
    onOpen: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    trashMode: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    val density = LocalDensity.current
    val screenPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val thumbPx = when {
        columns <= 1 -> 1024
        columns <= 3 -> 384
        columns <= 5 -> 256
        else -> 160
    }.coerceAtMost((screenPx / columns * 1.2f).toInt().coerceAtLeast(96))
    val headerCount = if (header != null) 1 else 0
    val currentColumns by rememberUpdatedState(columns)
    val currentItems by rememberUpdatedState(items)
    val scope = rememberCoroutineScope()

    // Pinch: change the zoom level, keeping the item under the fingers in view.
    val pinch = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            var zoom = 1f
            var done = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    zoom *= event.calculateZoom()
                    event.changes.forEach { it.consume() }
                    if (!done && (zoom > 1.28f || zoom < 0.78f)) {
                        val i = columnSteps.indexOf(currentColumns).coerceAtLeast(0)
                        val next = columnSteps[(if (zoom > 1f) i - 1 else i + 1).coerceIn(0, columnSteps.lastIndex)]
                        if (next != currentColumns) {
                            val visible = state.layoutInfo.visibleItemsInfo
                            val anchor = visible.getOrNull(visible.size / 2)?.index ?: 0
                            Haptics.tick()
                            onColumns(next)
                            scope.launch { state.scrollToItem(max(0, anchor - next * 3)) }
                        }
                        done = true
                    }
                }
            } while (event.changes.any { it.pressed })
        }
    }

    // Drag across tiles in select mode to select a run, like Photos.
    val dragSelect = if (vm.selecting) {
        Modifier.pointerInput(items) {
            var startIndex = -1
            var adding = true
            fun indexAt(pos: Offset): Int? = state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                pos.x >= info.offset.x && pos.x < info.offset.x + info.size.width &&
                    pos.y >= info.offset.y && pos.y < info.offset.y + info.size.height
            }?.index?.minus(headerCount)?.takeIf { it in currentItems.indices }
            detectHorizontalDragGestures(
                onDragStart = { pos ->
                    startIndex = indexAt(pos) ?: -1
                    if (startIndex >= 0) {
                        val id = currentItems[startIndex].id
                        adding = id !in vm.selection
                        if (adding) vm.selection.add(id) else vm.selection.remove(id)
                        Haptics.tick()
                    }
                },
                onDragEnd = { startIndex = -1 },
            ) { change, _ ->
                if (startIndex < 0) return@detectHorizontalDragGestures
                val i = indexAt(change.position) ?: return@detectHorizontalDragGestures
                change.consume()
                val range = if (i >= startIndex) startIndex..i else i..startIndex
                for (k in range) {
                    val id = currentItems[k].id
                    if (adding && id !in vm.selection) vm.selection.add(id)
                    if (!adding) vm.selection.remove(id)
                }
            }
        }
    } else {
        Modifier
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(GridGap),
        verticalArrangement = Arrangement.spacedBy(GridGap),
        modifier = modifier.fillMaxSize().then(pinch).then(dragSelect),
    ) {
        if (header != null) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
        }
        items(items, key = { it.id }, contentType = { "tile" }) { item ->
            MediaTile(
                item = item,
                px = thumbPx,
                fit = columns == 1,
                selected = if (vm.selecting) item.id in vm.selection else null,
                trashMode = trashMode,
                small = columns >= 9,
                modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                onClick = { if (vm.selecting) vm.toggleSelection(item) else onOpen(item) },
                onLongClick = {
                    if (!vm.selecting) {
                        Haptics.tap()
                        vm.selecting = true
                        vm.toggleSelection(item)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaTile(
    item: MediaItem,
    px: Int,
    fit: Boolean,
    selected: Boolean?,
    trashMode: Boolean,
    small: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        modifier
            .aspectRatio(if (fit) item.aspect.coerceIn(0.5f, 2f) else 1f)
            .background(TileBackground)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        AsyncImage(
            model = item.thumb(px),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (selected == true) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.22f)))
        if (!small) {
            val bottomGradient = item.isVideo || item.favorite || trashMode
            if (bottomGradient) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(26.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)))),
                )
            }
            if (item.isVideo) {
                Text(
                    formatDuration(item.durationMs),
                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 3.dp),
                )
            }
            if (item.favorite) {
                Icon(Icons.Rounded.Favorite, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(14.dp))
            }
            if (trashMode && item.expires > 0) {
                val days = ((item.expires * 1000 - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
                Text(
                    stringResource(R.string.days_left, days.toInt()),
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp),
                )
            }
        }
        if (selected != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .size(22.dp)
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(if (selected) IosBlue else Color.Black.copy(alpha = 0.2f))
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
        }
    }
}

// MARK: years / months

@Composable
private fun PeriodCards(items: List<MediaItem>, byYear: Boolean, padding: PaddingValues, onOpen: (MediaItem) -> Unit) {
    val groups = remember(items, byYear) {
        items.groupBy { if (byYear) it.yearKey() else it.monthKey() }.toList().sortedBy { it.first }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(groups.size) { if (groups.isNotEmpty()) listState.scrollToItem(groups.size - 1) }
    LazyColumn(state = listState, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(groups, key = { it.first }) { (_, list) ->
            val cover = list[list.size / 2]
            Box(
                Modifier
                    .padding(horizontal = 12.dp)
                    .fillMaxWidth()
                    .aspectRatio(if (byYear) 1.05f else 1.4f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(TileBackground)
                    .clickable { onOpen(list.first()) },
            ) {
                AsyncImage(cover.thumb(768), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier.fillMaxWidth().height(110.dp)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent))),
                )
                Column(Modifier.padding(18.dp)) {
                    Text(
                        if (byYear) yearTitle(cover.date) else monthTitle(cover.date),
                        color = Color.White, fontSize = if (byYear) 30.sp else 24.sp, fontWeight = FontWeight.Bold, style = shadowed,
                    )
                    Text(
                        stringResource(R.string.items_count, list.size),
                        color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, fontWeight = FontWeight.Medium, style = shadowed,
                    )
                }
            }
        }
    }
}

// MARK: collections

@Composable
private fun CollectionsContent(vm: GalleryViewModel, host: GalleryHost, onOpenAlbum: (Album) -> Unit) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(contentPadding = PaddingValues(top = top + 8.dp, bottom = bottom + 110.dp)) {
        item {
            Text(
                stringResource(R.string.collections), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 18.dp, bottom = 8.dp),
            )
        }
        item { SectionHeader(stringResource(R.string.pinned)) }
        item {
            val pinned = buildList {
                add(vm.favorites())
                add(vm.recents())
                vm.smartAlbums.firstOrNull { it.kind == AlbumKind.VIDEOS }?.let { add(it) }
                vm.smartAlbums.firstOrNull { it.kind == AlbumKind.SCREENSHOTS }?.let { add(it) }
                if (vm.repo.trashSupported) add(vm.recentlyDeleted())
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(pinned, key = { it.key }) { AlbumCard(it, 150.dp) { onOpenAlbum(it) } }
            }
        }
        if (vm.albums.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.albums)) }
            item {
                val rows = if (vm.albums.size > 2) 2 else 1
                LazyHorizontalGrid(
                    rows = GridCells.Fixed(rows),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.height(if (rows == 2) 420.dp else 204.dp),
                ) {
                    items(vm.albums, key = { it.key }) { AlbumCard(it, 160.dp) { onOpenAlbum(it) } }
                }
            }
        }
        if (vm.smartAlbums.isNotEmpty()) {
            item { Spacer(Modifier.height(18.dp)) }
            item {
                GlassSection(title = stringResource(R.string.media_types), modifier = Modifier.padding(horizontal = 4.dp)) {
                    vm.smartAlbums.forEach { a ->
                        row { GlassValueRow(a.title, a.count.toString(), onClick = { onOpenAlbum(a) }, icon = iconFor(a.kind), iconColor = IosBlue) }
                    }
                }
            }
        }
        item {
            GlassSection(title = stringResource(R.string.utilities), modifier = Modifier.padding(horizontal = 4.dp)) {
                val fav = vm.favorites()
                row { GlassValueRow(fav.title, fav.count.toString(), onClick = { onOpenAlbum(fav) }, icon = Icons.Rounded.Favorite, iconColor = IosRed) }
                if (vm.repo.trashSupported) {
                    val del = vm.recentlyDeleted()
                    row { GlassValueRow(del.title, del.count.toString(), onClick = { onOpenAlbum(del) }, icon = Icons.Rounded.Delete, iconColor = IosOrange) }
                }
            }
        }
    }
}

private fun iconFor(kind: AlbumKind): ImageVector = when (kind) {
    AlbumKind.VIDEOS -> Icons.Rounded.Videocam
    AlbumKind.LIVE -> Icons.Rounded.MotionPhotosOn
    AlbumKind.PORTRAIT -> Icons.Rounded.Portrait
    AlbumKind.PANORAMAS -> Icons.Rounded.Panorama
    AlbumKind.TIMELAPSE -> Icons.Rounded.Timelapse
    AlbumKind.SLOMO -> Icons.Rounded.SlowMotionVideo
    AlbumKind.SCREENSHOTS -> Icons.Rounded.Screenshot
    AlbumKind.SCREEN_RECORDINGS -> Icons.Rounded.ScreenshotMonitor
    AlbumKind.RAW -> Icons.Rounded.RawOn
    AlbumKind.ANIMATED -> Icons.Rounded.Gif
    AlbumKind.FAVORITES -> Icons.Rounded.Favorite
    AlbumKind.RECENTLY_DELETED -> Icons.Rounded.Delete
    else -> Icons.Rounded.PhotoLibrary
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 18.dp, top = 18.dp, bottom = 10.dp),
    )
}

@Composable
private fun AlbumCard(album: Album, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Column(Modifier.width(size).clickable(onClick = onClick)) {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(18.dp)).background(TileBackground),
            contentAlignment = Alignment.Center,
        ) {
            if (album.cover != null && album.kind != AlbumKind.RECENTLY_DELETED) {
                AsyncImage(album.cover.thumb(384), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(iconFor(album.kind), null, tint = LabelSecondary, modifier = Modifier.size(44.dp))
            }
            if (album.kind == AlbumKind.FAVORITES) {
                Icon(Icons.Rounded.Favorite, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).size(18.dp))
            }
        }
        Text(album.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(album.count.toString(), color = LabelSecondary, fontSize = 13.sp)
    }
}

// MARK: album

@Composable
private fun AlbumScreen(vm: GalleryViewModel, host: GalleryHost, album: Album, onBack: () -> Unit, onOpen: (MediaItem) -> Unit) {
    BackHandler { if (vm.selecting) vm.endSelection() else onBack() }
    val items = vm.itemsOf(album)
    val trashMode = album.kind == AlbumKind.RECENTLY_DELETED
    val grid = rememberLazyGridState()
    var columns by remember { mutableIntStateOf(3) }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LaunchedEffect(album.key) { if (items.isNotEmpty() && !trashMode) grid.scrollToItem(items.size - 1) }
    GlassOverlayHost {
        val backdrop = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                if (items.isEmpty()) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(iconFor(album.kind), null, tint = LabelSecondary, modifier = Modifier.size(52.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.no_photos), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    MediaGrid(
                        items = items,
                        columns = columns,
                        onColumns = { columns = it },
                        state = grid,
                        contentPadding = PaddingValues(top = top + 64.dp, bottom = bottom + 96.dp),
                        vm = vm,
                        onOpen = onOpen,
                        trashMode = trashMode,
                        header = if (trashMode) {
                            {
                                Text(
                                    stringResource(R.string.trash_footer), color = LabelSecondary, fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                TopScrim()
                Row(
                    Modifier.fillMaxWidth().padding(top = top + 6.dp, start = 12.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBackIos, stringResource(R.string.back), rotateWithDevice = false, onClick = onBack)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(album.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = shadowed)
                        Text(stringResource(R.string.items_count, items.size), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, style = shadowed)
                    }
                    if (items.isNotEmpty()) {
                        if (vm.selecting) {
                            GlassButton(stringResource(R.string.cancel), onClick = vm::endSelection)
                        } else {
                            GlassButton(stringResource(R.string.select), onClick = { vm.selecting = true })
                        }
                    } else {
                        Spacer(Modifier.width(44.dp))
                    }
                }
                if (vm.selecting) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 10.dp, start = 16.dp, end = 16.dp)) {
                            SelectionToolbar(vm, host, trashMode)
                        }
                    }
                } else if (trashMode && items.isNotEmpty()) {
                    Box(Modifier.fillMaxSize()) {
                        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottom + 10.dp, start = 16.dp, end = 16.dp)) {
                            GlassButton(stringResource(R.string.delete_all), destructive = true, onClick = {
                                vm.deleteForever(items)?.let { host.launch(it) }
                            })
                            Spacer(Modifier.weight(1f))
                            GlassButton(stringResource(R.string.recover_all), onClick = { vm.restore(items)?.let { host.launch(it) } })
                        }
                    }
                }
            }
        }
    }
}

// MARK: search

@Composable
private fun SearchScreen(vm: GalleryViewModel, onClose: () -> Unit, onOpen: (MediaItem) -> Unit, onOpenAlbum: (Album) -> Unit) {
    BackHandler(onBack = onClose)
    var query by remember { mutableStateOf("") }
    val context = LocalContext.current
    val keywords = remember {
        mapOf(
            AlbumKind.VIDEOS to listOf("video", context.getString(R.string.album_videos)),
            AlbumKind.LIVE to listOf("live", context.getString(R.string.album_live)),
            AlbumKind.PANORAMAS to listOf("pano", context.getString(R.string.album_panoramas)),
            AlbumKind.PORTRAIT to listOf("portrait", context.getString(R.string.album_portrait)),
            AlbumKind.SCREENSHOTS to listOf("screenshot", context.getString(R.string.album_screenshots)),
            AlbumKind.FAVORITES to listOf("favorite", context.getString(R.string.album_favorites)),
        )
    }
    var results by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var albumHits by remember { mutableStateOf<List<Album>>(emptyList()) }
    LaunchedEffect(Unit) {
        snapshotFlow { query.trim().lowercase() }.distinctUntilChanged().collect { q ->
            delay(120)
            if (q.isEmpty()) {
                results = emptyList(); albumHits = emptyList(); return@collect
            }
            val kinds = keywords.filter { (_, words) -> words.any { it.lowercase().contains(q) || q.contains(it.lowercase()) } }.keys
            results = vm.library.filter { item ->
                item.name.lowercase().contains(q) || item.bucket.lowercase().contains(q) ||
                    monthTitle(item.date).lowercase().contains(q) || kinds.any { it.matches(item) }
            }
            albumHits = (vm.albums + vm.smartAlbums).filter { it.title.lowercase().contains(q) }
        }
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val grid = rememberLazyGridState()
    GlassOverlayHost {
        val backdrop = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                Column(Modifier.fillMaxSize().padding(top = top + 8.dp)) {
                    Text(stringResource(R.string.search), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 18.dp, bottom = 8.dp))
                    if (albumHits.isNotEmpty()) {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                            items(albumHits, key = { it.key }) { a -> GlassChip(a.title, icon = iconFor(a.kind), onClick = { onOpenAlbum(a) }) }
                        }
                    }
                    if (query.isNotBlank() && results.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.no_results), color = LabelSecondary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        MediaGrid(
                            items = results,
                            columns = 3,
                            onColumns = {},
                            state = grid,
                            contentPadding = PaddingValues(bottom = bottom + 90.dp),
                            vm = vm,
                            onOpen = onOpen,
                        )
                    }
                }
            }
            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottom + 10.dp, start = 16.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).height(50.dp).glass(capsule(), style = GlassStyle.Regular).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = LabelSecondary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) Text(stringResource(R.string.search_hint), color = LabelSecondary, fontSize = 17.sp)
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 17.sp),
                                cursorBrush = SolidColor(IosBlue),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    GlassIconButton(Icons.Rounded.Close, stringResource(R.string.close), size = 50.dp, rotateWithDevice = false, onClick = onClose)
                }
            }
        }
    }
}

// MARK: toast

@Composable
private fun GalleryToastEffect(vm: GalleryViewModel) {
    // A message from a screen that has just closed (the editor's "Saved").
    LaunchedEffect(GlassToasts.id) {
        GlassToasts.message?.let { msg ->
            vm.toast = msg
            GlassToasts.clear(GlassToasts.id)
        }
    }
    LaunchedEffect(vm.toast) {
        if (vm.toast != null) {
            delay(2200)
            vm.toast = null
        }
    }
}

@Composable
private fun GalleryToast(vm: GalleryViewModel) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(vm.toast != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.offset(y = top + 70.dp)) {
            val text = remember { mutableStateOf("") }
            vm.toast?.let { text.value = it }
            GlassChip(text.value)
        }
    }
}

// MARK: dates

fun monthTitle(date: Long, locale: Locale = Locale.getDefault()): String =
    SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMMyyyy"), locale).format(Date(date))

fun yearTitle(date: Long): String = Calendar.getInstance().apply { timeInMillis = date }.get(Calendar.YEAR).toString()

/** "Today", "Yesterday", a weekday this week, or a full date — the viewer's title. */
fun dayTitle(date: Long, today: String, yesterday: String, locale: Locale = Locale.getDefault()): String {
    val now = Calendar.getInstance()
    val c = Calendar.getInstance().apply { timeInMillis = date }
    fun dayIndex(cal: Calendar) = cal.get(Calendar.YEAR) * 400 + cal.get(Calendar.DAY_OF_YEAR)
    val diff = dayIndex(now) - dayIndex(c)
    return when {
        diff == 0 -> today
        diff == 1 -> yesterday
        diff in 2..6 -> SimpleDateFormat("EEEE", locale).format(Date(date))
        now.get(Calendar.YEAR) == c.get(Calendar.YEAR) -> SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMMd"), locale).format(Date(date))
        else -> SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMMdyyyy"), locale).format(Date(date))
    }
}

/** Identifies a MediaStore uri's row id (content://media/.../123). */
fun Uri.mediaId(): Long? = if (authority == "media") lastPathSegment?.toLongOrNull() else null
