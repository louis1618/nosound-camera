package io.github.louis1618.nosoundcamera.gallery

import android.app.Activity
import android.net.Uri
import android.text.format.DateFormat
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.ui.GlassAction
import io.github.louis1618.nosoundcamera.ui.GlassActionRole
import io.github.louis1618.nosoundcamera.ui.GlassAlert
import io.github.louis1618.nosoundcamera.ui.GlassButton
import io.github.louis1618.nosoundcamera.ui.GlassChip
import io.github.louis1618.nosoundcamera.ui.GlassIconButton
import io.github.louis1618.nosoundcamera.ui.GlassMenuItem
import io.github.louis1618.nosoundcamera.ui.GlassOverlayHost
import io.github.louis1618.nosoundcamera.ui.GlassSection
import io.github.louis1618.nosoundcamera.ui.GlassSheet
import io.github.louis1618.nosoundcamera.ui.GlassSlider
import io.github.louis1618.nosoundcamera.ui.GlassStyle
import io.github.louis1618.nosoundcamera.ui.GlassSurface
import io.github.louis1618.nosoundcamera.ui.GlassToolbar
import io.github.louis1618.nosoundcamera.ui.GlassValueRow
import io.github.louis1618.nosoundcamera.ui.IosBlue
import io.github.louis1618.nosoundcamera.ui.IosRed
import io.github.louis1618.nosoundcamera.ui.LabelSecondary
import io.github.louis1618.nosoundcamera.ui.LocalBackdrop
import io.github.louis1618.nosoundcamera.ui.LocalGlassOverlay
import io.github.louis1618.nosoundcamera.ui.ToolbarIcon
import io.github.louis1618.nosoundcamera.ui.anchor
import io.github.louis1618.nosoundcamera.ui.capsule
import io.github.louis1618.nosoundcamera.ui.glass
import io.github.louis1618.nosoundcamera.ui.rememberAnchor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.ExperimentalTelephotoApi
import me.saket.telephoto.flick.FlickToDismiss
import me.saket.telephoto.flick.FlickToDismissState
import me.saket.telephoto.flick.rememberFlickToDismissState
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import java.util.Date
import java.util.Locale
import androidx.media3.common.MediaItem as ExoItem

/**
 * The Photos viewer: swipe between items, pinch / double-tap to zoom (sub-sampled, so a 50 MP
 * photo stays sharp), flick down to dismiss, Live Photos play on long-press, videos play with a
 * glass scrubber. Chrome hides on tap, like iOS.
 */
@OptIn(ExperimentalTelephotoApi::class)
@Composable
fun MediaViewer(
    vm: GalleryViewModel,
    host: GalleryHost,
    request: ViewerRequest,
    onClose: () -> Unit,
    onShowLibrary: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trashMode = request.album?.kind == AlbumKind.RECENTLY_DELETED
    val items = remember(vm.library, vm.trash, request) {
        request.external?.let { listOf(it) } ?: vm.itemsOf(request.album)
    }
    var currentId by remember { mutableLongStateOf(request.startId) }
    val startIndex = remember { items.indexOfFirst { it.id == request.startId }.let { if (it < 0) items.lastIndex else it }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = startIndex) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var showInfo by remember { mutableStateOf(request.info) }
    var confirmDelete by remember { mutableStateOf<MediaItem?>(null) }

    BackHandler { if (showInfo) showInfo = false else onClose() }

    // Follow the item the user is looking at when the list changes (deletions, new captures).
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { p -> items.getOrNull(p)?.let { currentId = it.id } } }
    LaunchedEffect(items, vm.loaded) {
        if (items.isEmpty()) {
            // Re-read the live list: this effect can start after a newer load than the one it captured.
            val live = request.external?.let { listOf(it) } ?: vm.itemsOf(request.album)
            if (vm.loaded && live.isEmpty()) onClose()
            return@LaunchedEffect
        }
        val idx = items.indexOfFirst { it.id == currentId }
        if (idx >= 0 && idx != pager.currentPage) pager.scrollToPage(idx)
    }
    val current = items.getOrNull(pager.currentPage)

    // MARK: player (videos and Live Photo movies)
    val player = remember { ExoPlayer.Builder(context).build() }
    var playerItemId by remember { mutableStateOf<Long?>(null) }
    var livePlaying by remember { mutableStateOf<Long?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var videoAspect by remember { mutableFloatStateOf(0f) }
    var muted by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                ended = playbackState == Player.STATE_ENDED
                if (ended && livePlaying != null) livePlaying = null
                if (playbackState == Player.STATE_READY) duration = player.duration.coerceAtLeast(0L)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    val settled = items.getOrNull(pager.settledPage)
    LaunchedEffect(settled?.id) {
        livePlaying = null
        position = 0L
        duration = 0L
        ended = false
        if (settled != null && settled.isVideo) {
            videoAspect = settled.aspect
            player.setMediaItem(ExoItem.fromUri(settled.uri))
            player.volume = if (muted) 0f else 1f
            player.prepare()
            player.playWhenReady = true
            playerItemId = settled.id
        } else {
            player.stop()
            player.clearMediaItems()
            playerItemId = null
        }
    }
    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            position = player.currentPosition
            delay(40)
        }
        position = player.currentPosition
    }
    fun playLive(item: MediaItem) {
        scope.launch {
            val file = withContext(Dispatchers.IO) { MotionPhotoReader.extract(context, item.uri, item.id) } ?: return@launch
            videoAspect = item.aspect
            player.setMediaItem(ExoItem.fromUri(Uri.fromFile(file)))
            player.volume = if (muted) 0f else 1f
            player.prepare()
            player.play()
            playerItemId = item.id
            livePlaying = item.id
        }
    }

    SystemBarsEffect(visible = chrome && dragFraction == 0f)

    GlassOverlayHost {
        val backdrop = rememberLayerBackdrop()
        val bgAlpha = (1f - dragFraction * 2.5f).coerceIn(0f, 1f)
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(Color.Black.copy(alpha = bgAlpha))) {
                HorizontalPager(
                    state = pager,
                    key = { items[it].id },
                    pageSpacing = 16.dp,
                    beyondViewportPageCount = 1,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val item = items[page]
                    val zoomState = rememberZoomableState(ZoomSpec(maxZoomFactor = if (item.isVideo) 4f else 12f))
                    val flick = rememberFlickToDismissState(dismissThresholdRatio = 0.08f, rotateOnDrag = false)
                    LaunchedEffect(flick) {
                        snapshotFlow { flick.gestureState }.collect { st ->
                            if (st is FlickToDismissState.GestureState.Dismissing) onClose()
                        }
                    }
                    if (page == pager.currentPage) {
                        LaunchedEffect(flick) { snapshotFlow { flick.offsetFraction }.collect { dragFraction = it } }
                    }
                    LaunchedEffect(pager.settledPage) { if (pager.settledPage != page) zoomState.resetZoom() }
                    FlickToDismiss(state = flick, enabled = (zoomState.zoomFraction ?: 0f) < 0.02f) {
                        if (item.isVideo) {
                            VideoPage(
                                item = item,
                                zoomState = zoomState,
                                showVideo = playerItemId == item.id,
                                player = player,
                                aspect = videoAspect.takeIf { it > 0f } ?: item.aspect,
                                onTap = { chrome = !chrome },
                            )
                        } else {
                            PhotoPage(
                                item = item,
                                zoomState = zoomState,
                                showMotion = livePlaying == item.id,
                                player = player,
                                onTap = { chrome = !chrome },
                                onLongPress = { playLive(item) },
                            )
                        }
                    }
                }
            }

            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                AnimatedVisibility(chrome && dragFraction == 0f && current != null, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
                    if (current != null) {
                        ViewerChrome(
                            vm = vm,
                            host = host,
                            item = current,
                            items = items,
                            index = pager.currentPage,
                            trashMode = trashMode,
                            fromCamera = request.fromCamera || request.external != null,
                            onBack = { if (request.fromCamera) onShowLibrary() else onClose() },
                            onSelect = { scope.launch { pager.scrollToPage(it) } },
                            onInfo = { showInfo = true },
                            onLive = { playLive(current) },
                            onDelete = {
                                if (vm.repo.trashSupported) {
                                    vm.trash(listOf(current))?.let { host.launch(it) }
                                } else {
                                    confirmDelete = current
                                }
                            },
                            onShowLibrary = onShowLibrary,
                            video = if (current.isVideo && playerItemId == current.id) {
                                VideoControls(
                                    playing = isPlaying,
                                    position = position,
                                    duration = duration,
                                    muted = muted,
                                    onPlayPause = {
                                        if (isPlaying) {
                                            player.pause()
                                        } else {
                                            if (ended) player.seekTo(0)
                                            player.play()
                                        }
                                    },
                                    onSeek = { f ->
                                        val t = (f * duration).toLong()
                                        position = t
                                        player.seekTo(t)
                                    },
                                    onMute = {
                                        muted = !muted
                                        player.volume = if (muted) 0f else 1f
                                    },
                                )
                            } else {
                                null
                            },
                        )
                    }
                }
                InfoSheet(vm, host, current, visible = showInfo && current != null, onDismiss = { showInfo = false })
                GlassAlert(
                    visible = confirmDelete != null,
                    title = stringResource(R.string.delete_item_title),
                    message = stringResource(R.string.delete_item_body),
                    actions = listOf(
                        GlassAction(stringResource(R.string.delete), GlassActionRole.DESTRUCTIVE) {
                            confirmDelete?.let { vm.trash(listOf(it))?.let { s -> host.launch(s) } }
                            confirmDelete = null
                        },
                        GlassAction(stringResource(R.string.cancel), GlassActionRole.CANCEL) { confirmDelete = null },
                    ),
                    onDismiss = { confirmDelete = null },
                )
            }
        }
    }
}

/** Hides the status and navigation bars together with the viewer chrome. */
@Composable
private fun SystemBarsEffect(visible: Boolean) {
    val view = LocalView.current
    DisposableEffect(visible) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            if (visible) controller.show(WindowInsetsCompat.Type.systemBars()) else controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (window != null) WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@OptIn(ExperimentalTelephotoApi::class)
@Composable
private fun PhotoPage(
    item: MediaItem,
    zoomState: ZoomableState,
    showMotion: Boolean,
    player: ExoPlayer,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val context = LocalContext.current
    val imageState = rememberZoomableImageState(zoomState)
    Box(Modifier.fillMaxSize()) {
        if (!imageState.isImageDisplayed) {
            AsyncImage(item.thumb(512), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        ZoomableAsyncImage(
            model = remember(item.uri, item.modified) { ImageRequest.Builder(context).data(item.uri).build() },
            contentDescription = item.name,
            state = imageState,
            modifier = Modifier.fillMaxSize(),
            onClick = { onTap() },
            onLongClick = { onLongPress() },
        )
        if (showMotion) {
            VideoSurface(player, item.aspect, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun VideoPage(
    item: MediaItem,
    zoomState: ZoomableState,
    showVideo: Boolean,
    player: ExoPlayer,
    aspect: Float,
    onTap: () -> Unit,
) {
    LaunchedEffect(item.id, aspect) {
        zoomState.setContentLocation(ZoomableContentLocation.scaledInsideAndCenterAligned(Size(aspect * 1000f, 1000f)))
    }
    Box(
        Modifier.fillMaxSize().zoomable(zoomState, onClick = { onTap() }),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(item.thumb(1024), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        if (showVideo) VideoSurface(player, aspect, Modifier.fillMaxSize())
    }
}

@Composable
private fun VideoSurface(player: ExoPlayer, aspect: Float, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
            onRelease = { player.clearVideoTextureView(it) },
            modifier = Modifier.aspectRatio(aspect.coerceIn(0.2f, 5f)),
        )
    }
}

class VideoControls(
    val playing: Boolean,
    val position: Long,
    val duration: Long,
    val muted: Boolean,
    val onPlayPause: () -> Unit,
    val onSeek: (Float) -> Unit,
    val onMute: () -> Unit,
)

@Composable
private fun ViewerChrome(
    vm: GalleryViewModel,
    host: GalleryHost,
    item: MediaItem,
    items: List<MediaItem>,
    index: Int,
    trashMode: Boolean,
    fromCamera: Boolean,
    onBack: () -> Unit,
    onSelect: (Int) -> Unit,
    onInfo: () -> Unit,
    onLive: () -> Unit,
    onDelete: () -> Unit,
    onShowLibrary: () -> Unit,
    video: VideoControls?,
) {
    val context = LocalContext.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val overlay = LocalGlassOverlay.current
    val moreAnchor = rememberAnchor()
    Box(Modifier.fillMaxSize()) {
        // MARK: top
        Column(Modifier.fillMaxWidth().padding(top = top + 6.dp, start = 12.dp, end = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBackIos, stringResource(R.string.back), rotateWithDevice = false, onClick = onBack)
                Spacer(Modifier.weight(1f))
                GlassSurface(shape = capsule()) {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            dayTitle(item.date, stringResource(R.string.today), stringResource(R.string.yesterday)),
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        )
                        Text(
                            if (trashMode && item.expires > 0) {
                                stringResource(R.string.days_left, ((item.expires * 1000 - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0).toInt())
                            } else {
                                DateFormat.getTimeFormat(context).format(Date(item.date))
                            },
                            color = LabelSecondary, fontSize = 12.sp, maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (!vm.secure && !trashMode) {
                    GlassIconButton(
                        Icons.Rounded.MoreHoriz, stringResource(R.string.more), rotateWithDevice = false,
                        modifier = Modifier.anchor(moreAnchor),
                        onClick = {
                            overlay?.showMenu(
                                moreAnchor.bounds,
                                listOf(
                                    listOf(
                                        GlassMenuItem(context.getString(R.string.copy), Icons.Rounded.ContentCopy) { host.copy(item) },
                                        GlassMenuItem(context.getString(R.string.duplicate), Icons.Rounded.FilterNone) { vm.duplicate(item) },
                                    ),
                                    buildList {
                                        if (!item.isVideo) add(GlassMenuItem(context.getString(R.string.use_as), Icons.Rounded.Wallpaper) { host.useAs(item) })
                                        add(GlassMenuItem(context.getString(R.string.open_in), Icons.AutoMirrored.Rounded.OpenInNew) { host.openWith(item) })
                                        if (item.isLive) add(GlassMenuItem(context.getString(R.string.save_as_video), Icons.Rounded.Videocam) { host.saveLiveAsVideo(item) })
                                    },
                                    if (fromCamera) {
                                        listOf(GlassMenuItem(context.getString(R.string.show_in_library), Icons.Rounded.PhotoLibrary) { onShowLibrary() })
                                    } else {
                                        emptyList()
                                    },
                                ).filter { it.isNotEmpty() },
                            )
                        },
                    )
                } else {
                    Spacer(Modifier.size(44.dp))
                }
            }
            if (item.isLive && !trashMode) {
                Spacer(Modifier.height(10.dp))
                GlassChip(stringResource(R.string.live_badge), icon = Icons.Rounded.MotionPhotosOn, onClick = onLive)
            }
        }

        // MARK: bottom
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottom + 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (video != null) {
                Row(
                    Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .glass(capsule(), style = GlassStyle.Regular)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolbarIcon(if (video.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(R.string.play), onClick = video.onPlayPause)
                    Text(formatDuration(video.position), color = Color.White, fontSize = 12.sp, modifier = Modifier.width(40.dp))
                    Box(Modifier.weight(1f)) {
                        GlassSlider(
                            value = if (video.duration > 0) (video.position.toFloat() / video.duration).coerceIn(0f, 1f) else 0f,
                            onValueChange = video.onSeek,
                        )
                    }
                    Text("-" + formatDuration((video.duration - video.position).coerceAtLeast(0)), color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp).width(44.dp))
                    ToolbarIcon(
                        if (video.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        stringResource(if (video.muted) R.string.unmute else R.string.mute),
                        onClick = video.onMute,
                    )
                }
                Spacer(Modifier.height(10.dp))
            } else if (items.size > 1) {
                Filmstrip(items, index, onSelect)
                Spacer(Modifier.height(10.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (trashMode) {
                    GlassButton(stringResource(R.string.delete), destructive = true, onClick = {
                        vm.deleteForever(listOf(item))?.let { host.launch(it) }
                    })
                    Spacer(Modifier.weight(1f))
                    GlassButton(stringResource(R.string.recover), onClick = { vm.restore(listOf(item))?.let { host.launch(it) } })
                } else {
                    if (!vm.secure) {
                        GlassIconButton(Icons.Rounded.IosShare, stringResource(R.string.share), size = 50.dp, rotateWithDevice = false, onClick = { host.share(listOf(item)) })
                    } else {
                        Spacer(Modifier.size(50.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    GlassToolbar {
                        if (vm.canFavorite) {
                            ToolbarIcon(
                                if (item.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                stringResource(if (item.favorite) R.string.unfavorite else R.string.favorite),
                                tint = if (item.favorite) IosRed else Color.White,
                            ) { vm.setFavorite(listOf(item), !item.favorite)?.let { host.launch(it) } }
                        }
                        ToolbarIcon(Icons.Rounded.Info, stringResource(R.string.info), onClick = onInfo)
                        if (!vm.secure) ToolbarIcon(Icons.Rounded.Tune, stringResource(R.string.edit)) { host.edit(item) }
                    }
                    Spacer(Modifier.weight(1f))
                    if (vm.canTrash && !vm.secure) {
                        GlassIconButton(Icons.Rounded.DeleteOutline, stringResource(R.string.delete), size = 50.dp, rotateWithDevice = false, onClick = onDelete)
                    } else {
                        Spacer(Modifier.size(50.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Filmstrip(items: List<MediaItem>, index: Int, onSelect: (Int) -> Unit) {
    val strip = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(index) { strip.animateScrollToItem(index) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side = maxWidth / 2 - 22.dp
        LazyRow(
            state = strip,
            contentPadding = PaddingValues(start = side, end = side),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.height(46.dp),
        ) {
            itemsIndexed(items, key = { _, it -> it.id }) { i, it ->
                val selected = i == index
                AsyncImage(
                    it.thumb(128), null, contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(horizontal = if (selected) 6.dp else 0.dp)
                        .width(if (selected) 44.dp else 28.dp)
                        .height(46.dp)
                        .clip(RoundedCornerShape(if (selected) 6.dp else 3.dp))
                        .background(Color(0xFF1C1C1E))
                        .clickable { onSelect(i) },
                )
            }
        }
    }
}

// MARK: info

@Composable
private fun InfoSheet(vm: GalleryViewModel, host: GalleryHost, item: MediaItem?, visible: Boolean, onDismiss: () -> Unit) {
    var details by remember { mutableStateOf<MediaDetails?>(null) }
    LaunchedEffect(item?.id, visible) {
        if (visible && item != null) details = vm.details(item)
    }
    val context = LocalContext.current
    GlassSheet(
        visible = visible,
        onDismiss = onDismiss,
        title = item?.let { dayTitle(it.date, stringResource(R.string.today), stringResource(R.string.yesterday)) },
    ) {
        if (item == null) return@GlassSheet
        val d = details
        Text(
            DateFormat.getLongDateFormat(context).format(Date(item.date)) + " · " + DateFormat.getTimeFormat(context).format(Date(item.date)),
            color = LabelSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 32.dp),
        )
        GlassSection {
            row {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(item.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.bucket.ifEmpty { item.relativePath }, color = LabelSecondary, fontSize = 13.sp)
                }
            }
            val device = listOfNotNull(d?.make, d?.model).distinct().joinToString(" ").ifBlank { null }
            if (device != null) {
                row {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(device, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        val lens = listOfNotNull(
                            d?.lens,
                            d?.focal35?.let { "$it mm" } ?: d?.focalLength?.let { "%.1f mm".format(Locale.US, it) },
                            d?.aperture?.let { "ƒ%.1f".format(Locale.US, it) },
                        ).joinToString(" · ")
                        if (lens.isNotEmpty()) Text(lens, color = LabelSecondary, fontSize = 13.sp)
                    }
                }
            }
            row {
                val mp = item.width.toLong() * item.height / 1_000_000.0
                val parts = buildList {
                    add(item.mime.substringAfter('/').uppercase().replace("JPEG", "JPEG").replace("X-ADOBE-DNG", "RAW"))
                    if (!item.isVideo && mp >= 0.1) add(if (mp >= 10) "%.0f MP".format(Locale.US, mp) else "%.1f MP".format(Locale.US, mp))
                    if (item.width > 0) add("${item.displayWidth} × ${item.displayHeight}")
                    add(formatSize(item.size))
                    if (item.isVideo) {
                        add(formatDuration(item.durationMs))
                        d?.frameRate?.let { add("%.0f fps".format(Locale.US, it)) }
                        if (d?.hdr == true) add("HDR")
                    }
                }
                Text(parts.joinToString(" · "), color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
            if (!item.isVideo && d != null && (d.iso != null || d.exposure != null)) {
                row {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf(
                            d.iso?.let { "ISO $it" },
                            d.focal35?.let { "$it mm" } ?: d.focalLength?.let { "%.0f mm".format(Locale.US, it) },
                            d.exposureBias?.let { "%.1f ev".format(Locale.US, it).replace("-0.0", "0").replace("0.0 ev", "0 ev") },
                            d.aperture?.let { "ƒ%.1f".format(Locale.US, it) },
                            d.exposure?.let { formatShutter(it) },
                        ).filterNotNull().forEach { Text(it, color = LabelSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                    }
                }
            }
        }
        val lat = d?.latitude
        val lon = d?.longitude
        GlassSection {
            row {
                if (lat != null && lon != null) {
                    GlassValueRow(
                        "%.5f, %.5f".format(Locale.US, lat, lon),
                        stringResource(R.string.open_in_maps),
                        onClick = { host.openMap(lat, lon) },
                        icon = Icons.Rounded.LocationOn,
                        iconColor = IosBlue,
                    )
                } else {
                    GlassValueRow(stringResource(R.string.location_none), icon = Icons.Rounded.LocationOn, iconColor = Color(0xFF8E8E93))
                }
            }
        }
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(Locale.US, bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(Locale.US, bytes / 1e6)
    bytes >= 1_000 -> "%.0f KB".format(Locale.US, bytes / 1e3)
    else -> "$bytes B"
}

private fun formatShutter(seconds: Double): String =
    if (seconds >= 1) "%.1f s".format(Locale.US, seconds).replace(".0 s", " s") else "1/${(1 / seconds).toInt()} s"
