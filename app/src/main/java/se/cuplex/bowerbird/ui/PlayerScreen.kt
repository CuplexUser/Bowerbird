package se.cuplex.bowerbird.ui

import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.Settings
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.ChatMessage
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.player.NowPlaying
import se.cuplex.bowerbird.player.PlayerController
import se.cuplex.bowerbird.source.OpenedVideo
import se.cuplex.bowerbird.source.VideoSource
import se.cuplex.bowerbird.source.qualityOf

internal class PlayerActions(
    val collapse: () -> Unit,
    val setFullscreen: (Boolean) -> Unit,
    /** Whether the picture fills the whole screen, which cuts off what doesn't fit. */
    val fillsScreen: Boolean,
    val setFillsScreen: (Boolean) -> Unit,
    /** Whether a finger on the left side of the picture can change the brightness. */
    val slidesForBrightness: Boolean,
    val hasUsedBrightness: Boolean,
    val onBrightnessUsed: () -> Unit,
    val setSubscribed: (Channel, Boolean) -> Unit,
    val setLiked: (Video, Boolean) -> Unit,
    val save: (Video) -> Unit,
    val share: (Video) -> Unit,
    val downloads: DownloadActions,
    val nest: NestActions,
)

/** What the chat next to a stream needs. */
internal class PlayerChat(
    val model: ChatViewModel,
    val settings: Settings,
    val writer: ChatWriter,
)

@Composable
internal fun PlayerScreen(
    controller: PlayerController,
    now: NowPlaying,
    source: VideoSource,
    subscribed: Boolean,
    liked: Boolean,
    /** Shows nothing but the picture. */
    videoOnly: Boolean,
    showControls: Boolean,
    player: PlayerActions,
    videos: VideoActions,
    comments: CommentsViewModel,
    chat: PlayerChat,
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var videoBottom by remember { mutableFloatStateOf(0f) }
    val canFill = videoOnly && showControls && rememberIsWide(controller.player)
    val slides = videoOnly && showControls && player.slidesForBrightness
    val brightness = rememberBrightness(slides)
    val haptics = LocalHapticFeedback.current
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        delay(1_200)
        notice = null
    }
    // Counts up, so that another try shows the hint for the whole time again.
    var hint by remember { mutableIntStateOf(0) }
    LaunchedEffect(hint) {
        delay(3_000)
        hint = 0
    }
    val density = LocalDensity.current
    val farEnough = with(density) { 120.dp.toPx() }
    val fastEnough = with(density) { 800.dp.toPx() }
    // The gesture is on a box that doesn't move, so the finger and the player stay together.
    Box(
        Modifier.fillMaxSize().then(
            if (!showControls) {
                Modifier
            } else {
                val fills by rememberUpdatedState(player.fillsScreen)
                val setFills by rememberUpdatedState(player.setFillsScreen)
                val onPinch = remember {
                    { apart: Boolean ->
                        if (apart != fills) {
                            setFills(apart)
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            notice = if (apart) "Fills the screen" else "Whole picture"
                        }
                    }
                }
                val hasUsed by rememberUpdatedState(player.hasUsedBrightness)
                val slide = if (slides) {
                    Modifier.slideForBrightness(
                        brightness,
                        onStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            hint = 0
                            player.onBrightnessUsed()
                        },
                        // Down also leaves fullscreen, so then it only helps those who are new.
                        onTooSoon = { up -> if (up || !hasUsed) hint++ },
                    )
                } else {
                    Modifier
                }
                slide.then(if (canFill) Modifier.pinch(onPinch) else Modifier).dragDown(
                    videoOnly, { videoBottom },
                    onDrag = { if (!videoOnly) scope.launch { offset.snapTo(it) } },
                    onEnd = { distance, velocity ->
                        if (distance > farEnough || velocity > fastEnough) {
                            if (videoOnly) player.setFullscreen(false) else player.collapse()
                        } else {
                            scope.launch { offset.animateTo(0f) }
                        }
                    },
                )
            },
        ),
    ) {
        Surface(Modifier.fillMaxSize().graphicsLayer { translationY = offset.value }) {
            PlayerContent(
                controller, now, source, subscribed, liked, videoOnly, showControls,
                fills = canFill && player.fillsScreen, player, videos, comments, chat,
                onVideoBottom = { videoBottom = it },
            )
        }
        brightness.level?.let {
            BrightnessBar(it, Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        }
        // Outside fullscreen, it would explain something that doesn't work there.
        if (hint > 0 && slides) {
            BrightnessHint(Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        }
        notice?.let {
            Text(
                it,
                Modifier.align(Alignment.TopCenter).padding(top = 24.dp).clip(CircleShape)
                    .background(Color(0xCC0B0E22)).padding(horizontal = 16.dp, vertical = 8.dp),
                color = Color.White, style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/**
 * Whether the picture is wider than it is high. An upright one would lose most of itself if it
 * had to fill a screen on its side.
 */
@Composable
private fun rememberIsWide(player: Player): Boolean {
    var size by remember(player) { mutableStateOf(player.videoSize) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                size = videoSize
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return size.width * size.pixelWidthHeightRatio > size.height
}

@Composable
private fun PlayerContent(
    controller: PlayerController,
    now: NowPlaying,
    source: VideoSource,
    subscribed: Boolean,
    liked: Boolean,
    videoOnly: Boolean,
    showControls: Boolean,
    fills: Boolean,
    player: PlayerActions,
    videos: VideoActions,
    comments: CommentsViewModel,
    chat: PlayerChat,
    onVideoBottom: (Float) -> Unit,
) {
    val queue by controller.queue.collectAsStateWithLifecycle()
    // The video keeps its place in the tree, so it doesn't restart when the layout changes.
    Column(Modifier.background(if (videoOnly) Color.Black else MaterialTheme.colorScheme.surface)) {
        Box(
            Modifier.onGloballyPositioned { onVideoBottom(it.boundsInParent().bottom) }
                .background(Color.Black).then(
                    if (videoOnly) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.statusBarsPadding().fillMaxWidth().aspectRatio(16f / 9f)
                    },
                ),
        ) {
            var controlsVisible by remember { mutableStateOf(true) }
            val listening by controller.listening.collectAsStateWithLifecycle()
            val isLoading = now.opened == null && now.error == null
            VideoSurface(controller, showControls, videoOnly, player.setFullscreen, fills) {
                controlsVisible = it
            }
            when {
                now.error != null -> PlaybackError(now.error!!, controller::retry)
                isLoading -> VideoLoading(Modifier.align(Alignment.Center))
            }
            if (!videoOnly && (controlsVisible || now.opened == null || now.error != null)) {
                IconButton(player.collapse, Modifier.align(Alignment.TopStart)) {
                    Icon(painterResource(R.drawable.ic_expand), "Minimize", tint = Color.White)
                }
            }
            // The menu stays open when the controls disappear.
            var choosingQuality by remember { mutableStateOf(false) }
            if (showControls && now.error == null &&
                (controlsVisible || listening || choosingQuality)
            ) {
                Row(Modifier.align(Alignment.TopEnd), verticalAlignment = Alignment.CenterVertically) {
                    if (!listening && now.opened != null) {
                        QualityButton(controller, now.opened!!, choosingQuality) {
                            choosingQuality = it
                        }
                    }
                    ListenButton(listening, Modifier, controller::setListening)
                }
            }
            if (videoOnly && showControls && (controlsVisible || isLoading || now.error != null)) {
                queue?.let {
                    // The space at the end is for the buttons above.
                    FullscreenQueueBar(
                        it, now.video.title, controller::skip,
                        Modifier.align(Alignment.TopStart).padding(end = 232.dp),
                    )
                }
            }
        }
        if (!videoOnly) {
            queue?.let { QueueBar(it, controller::skip) }
            Details(controller, now, source, subscribed, liked, player, videos, comments, chat)
        }
    }
}

/**
 * Covers the play button, which still belongs to the previous video in a queue. Loading can take
 * several seconds, and with that button it would look as if everything had stopped.
 */
@Composable
private fun VideoLoading(modifier: Modifier) = Box(
    modifier.size(72.dp).clip(CircleShape).background(Color.Black)
        .pointerInput(Unit) { detectTapGestures { } },
    contentAlignment = Alignment.Center,
) { CircularProgressIndicator(color = Color.White) }

/** Shows the size of the picture, and offers the others there are. */
@Composable
private fun QualityButton(
    controller: PlayerController,
    opened: OpenedVideo,
    isOpen: Boolean,
    onOpen: (Boolean) -> Unit,
) {
    val player = controller.player
    var size by remember(player) { mutableStateOf(player.videoSize) }
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                size = videoSize
            }

            override fun onTracksChanged(new: Tracks) {
                tracks = new
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val qualities = remember(opened, tracks) { opened.qualities.ifEmpty { tracks.qualities() } }
    if (qualities.size < 2 || size.height == 0) return
    val now = qualityOf(size.width, size.height)
    Box(Modifier.padding(start = 8.dp)) {
        Text(
            "${now}p",
            Modifier.clip(CircleShape).background(Color(0x800B0E22))
                .clickable(onClickLabel = "Choose the quality", role = Role.Button) { onOpen(true) }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            color = Color.White, style = MaterialTheme.typography.labelLarge,
        )
        DropdownMenu(isOpen, { onOpen(false) }) {
            qualities.forEach { quality ->
                DropdownMenuItem(
                    {
                        Text(
                            "${quality}p",
                            color = if (quality == now) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Unspecified
                            },
                        )
                    },
                    {
                        onOpen(false)
                        if (quality != now) controller.setQuality(quality)
                    },
                    Modifier.semantics { selected = quality == now },
                )
            }
        }
    }
}

/** The picture sizes in a stream that has several. */
private fun Tracks.qualities(): List<Int> =
    groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
        (0 until group.length).filter { group.isTrackSupported(it) }.map(group::getTrackFormat)
    }.filter { it.height > 0 }.map { qualityOf(it.width, it.height) }.distinct().sortedDescending()

/** Switches between watching and only hearing the video. */
@Composable
private fun ListenButton(listening: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) = Row(
    modifier.padding(8.dp).clip(CircleShape)
        .background(if (listening) MaterialTheme.colorScheme.primary else Color(0x800B0E22))
        .toggleable(listening, role = Role.Switch, onValueChange = onChange)
        .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val color = if (listening) MaterialTheme.colorScheme.onPrimary else Color.White
    Icon(painterResource(R.drawable.ic_headphones), null, Modifier.size(18.dp), color)
    Spacer(Modifier.width(8.dp))
    Text(
        if (listening) "Sound only" else "Listen", color = color,
        style = MaterialTheme.typography.labelLarge,
    )
}

@OptIn(UnstableApi::class)
@Composable
internal fun VideoSurface(
    controller: PlayerController,
    showControls: Boolean,
    fullscreen: Boolean,
    onFullscreen: ((Boolean) -> Unit)?,
    /** Whether to enlarge the picture until there are no bars next to it. */
    fills: Boolean = false,
    onControlsVisible: (Boolean) -> Unit = {},
) {
    val now by controller.state.collectAsStateWithLifecycle()
    val picture = thumbnail(now?.video?.thumbnailUrl)
    AndroidView(
        factory = {
            PlayerView(it).apply {
                layoutParams = ViewGroup.LayoutParams(-1, -1)
                setShowPreviousButton(false)
                setShowNextButton(false)
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setEnableComposeSurfaceSyncWorkaround(true)
                controllerShowTimeoutMs = 3_000
                setControllerVisibilityListener(
                    PlayerView.ControllerVisibilityListener {
                        onControlsVisible(it == View.VISIBLE)
                    },
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
        update = { view ->
            view.player = controller.player
            view.useController = showControls
            view.resizeMode = if (fills) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            // Shown while there is only sound.
            view.defaultArtwork = picture
            if (onFullscreen != null) {
                // The view also calls this when the state is set below, which is not a tap.
                view.setFullscreenButtonClickListener { if (it != fullscreen) onFullscreen(it) }
                view.setFullscreenButtonState(fullscreen)
            }
        },
        onRelease = { it.player = null },
    )
}

@Composable
private fun thumbnail(url: String?): Drawable? {
    val context = LocalContext.current
    val picture by produceState<Drawable?>(null, url) {
        value = null
        if (url == null) return@produceState
        val request = ImageRequest.Builder(context).data(url).build()
        value = context.imageLoader.execute(request).image?.asDrawable(context.resources)
    }
    return picture
}

@Composable
private fun PlaybackError(text: String, onRetry: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Color(0xE60B0E22)).padding(24.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(
        "This video could not be played", color = Color.White,
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        text, Modifier.padding(vertical = 8.dp), color = Color(0xFFB4BAD6),
        style = MaterialTheme.typography.bodySmall, maxLines = 3,
        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
    )
    Button(onRetry) { Text("Try again") }
}

private enum class DetailsTab { CHAT, ABOUT, COMMENTS }

@kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Details(
    controller: PlayerController,
    now: NowPlaying,
    source: VideoSource,
    subscribed: Boolean,
    liked: Boolean,
    player: PlayerActions,
    videos: VideoActions,
    comments: CommentsViewModel,
    chat: PlayerChat,
) {
    val video = now.video
    val isOpen = now.opened != null
    val hasReplay by produceState(false, video.id, isOpen) {
        value = false
        // Streams are long, so there is no need to ask for every short video.
        if (isOpen && !video.isLive && (video.durationSeconds ?: 0) > 10 * 60) {
            value = try {
                source.hasChatReplay(video.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }
    val hasChat = isOpen && (video.isLive || hasReplay)
    val tabs = listOfNotNull(
        DetailsTab.CHAT.takeIf { hasChat },
        DetailsTab.ABOUT,
        DetailsTab.COMMENTS.takeIf { source.hasComments && !video.isLive },
    )
    var chosen by rememberSaveable(video.id) { mutableStateOf<DetailsTab?>(null) }
    // A live chat is why people open a stream, but a recorded one is only an extra.
    val tab = chosen?.takeIf { it in tabs }
        ?: if (hasChat && video.isLive) DetailsTab.CHAT else DetailsTab.ABOUT
    val position = remember(video.id) { AtomicLong(controller.player.currentPosition) }
    if (hasChat && !video.isLive) {
        LaunchedEffect(video.id) {
            while (true) {
                position.set(controller.player.currentPosition)
                delay(250)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (tabs.size > 1) {
            PrimaryTabRow(tabs.indexOf(tab)) {
                tabs.forEach {
                    val title = when (it) {
                        DetailsTab.CHAT -> if (video.isLive) "Live chat" else "Chat replay"
                        DetailsTab.ABOUT -> "About"
                        DetailsTab.COMMENTS -> "Comments"
                    }
                    Tab(it == tab, { chosen = it }, text = { Text(title) })
                }
            }
        }
        when (tab) {
            DetailsTab.CHAT -> ChatPanel(
                chat.model, video.id,
                events = {
                    if (video.isLive) {
                        source.chat(video.id)
                    } else {
                        source.chatReplay(video.id, position::get)
                    }
                },
                chat.settings, chat.writer.takeIf { video.isLive },
            )
            DetailsTab.ABOUT -> About(now, subscribed, liked, player, videos)
            DetailsTab.COMMENTS -> CommentsPanel(
                comments, source, video.id, video.channelId, videos.openChannel,
                seekTo = { controller.player.seekTo(it * 1_000) },
            )
        }
    }
}

@Composable
private fun About(
    now: NowPlaying,
    subscribed: Boolean,
    liked: Boolean,
    player: PlayerActions,
    videos: VideoActions,
) {
    val video = now.video
    val opened = now.opened
    val list = rememberLazyListState()
    LaunchedEffect(video.id) { list.scrollToItem(0) }
    var expanded by remember(video.id) { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), list) {
        item {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 16.dp)) {
                Text(video.title, style = MaterialTheme.typography.headlineSmall)
                val facts = video.facts(opened?.likeCount)
                if (facts.isNotEmpty()) {
                    Text(
                        facts, Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (opened == null) return@LazyColumn
        item {
            ChannelRow(opened.channel, { videos.openChannel(opened.channel) }) {
                SubscribeButton(subscribed) { player.setSubscribed(opened.channel, it) }
            }
        }
        item {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    liked, { player.setLiked(video, !liked) }, { Text("Like") },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_like), null, Modifier.size(18.dp))
                    },
                )
                AssistChip(
                    { player.save(video) }, { Text("Save") },
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_playlist_add), null, Modifier.size(18.dp),
                        )
                    },
                )
                NestChip(opened.channel, player.nest, add = "Nest", added = "Nest")
                if (!video.isLive) DownloadChip(video, player.downloads)
                AssistChip(
                    { player.share(video) }, { Text("Share") },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_share), null, Modifier.size(18.dp))
                    },
                )
            }
        }
        if (opened.description.isNotBlank()) {
            item {
                Text(
                    opened.description.trim(),
                    Modifier.padding(16.dp).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(onClickLabel = if (expanded) "Show less" else "Show more") {
                            expanded = !expanded
                        }
                        .animateContentSize().fillMaxWidth().padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        items(opened.related, key = { it.id }) {
            VideoRow(
                it, onClick = { videos.play(it) }, onMenu = { videos.menu(MenuTarget(it)) },
                progress = videos.progress(it),
            )
        }
    }
}

/** The small bar above the navigation while something plays. A tap or a swipe up opens it. */
@Composable
internal fun MiniPlayer(
    controller: PlayerController,
    now: NowPlaying,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playing by rememberIsPlaying(controller)
    var moved by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val farEnough = with(density) { 48.dp.toPx() }
    val fastEnough = with(density) { 400.dp.toPx() }
    val drag = rememberDraggableState {
        moved = (moved + it).coerceAtMost(0f)
        if (moved < -farEnough) onExpand()
    }
    Surface(
        modifier.graphicsLayer { translationY = moved }
            .draggable(
                drag, Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (velocity < -fastEnough) onExpand()
                    animate(moved, 0f) { value, _ -> moved = value }
                },
            )
            .padding(horizontal = 8.dp).padding(bottom = 8.dp)
            .clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Open", onClick = onExpand),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(Modifier.height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).background(Color.Black)) {
                VideoSurface(controller, showControls = false, fullscreen = false, null)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    now.video.title.ifEmpty { "Loading" }, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    if (now.error != null) "Could not be played" else now.video.channelName,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            IconButton({
                if (playing) controller.player.pause() else controller.player.play()
            }) {
                Icon(
                    painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                    if (playing) "Pause" else "Play",
                )
            }
            IconButton(controller::close) {
                Icon(painterResource(R.drawable.ic_close), "Close")
            }
        }
    }
}

@Composable
internal fun rememberIsPlaying(controller: PlayerController): androidx.compose.runtime.State<Boolean> {
    val playing = remember { mutableStateOf(controller.player.isPlaying) }
    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing.value = isPlaying
            }
        }
        controller.player.addListener(listener)
        playing.value = controller.player.isPlaying
        onDispose { controller.player.removeListener(listener) }
    }
    return playing
}

/** Keeps the screen on while the video is visible and playing. */
@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}
