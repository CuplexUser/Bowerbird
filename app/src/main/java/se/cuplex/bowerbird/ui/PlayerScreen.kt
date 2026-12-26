package se.cuplex.bowerbird.ui

import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.ChatMessage
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.player.NowPlaying
import se.cuplex.bowerbird.player.PlayerController
import se.cuplex.bowerbird.source.VideoSource

internal class PlayerActions(
    val collapse: () -> Unit,
    val setFullscreen: (Boolean) -> Unit,
    val setSubscribed: (Channel, Boolean) -> Unit,
    val setLiked: (Video, Boolean) -> Unit,
    val share: (Video) -> Unit,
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
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var videoBottom by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val farEnough = with(density) { 120.dp.toPx() }
    val fastEnough = with(density) { 800.dp.toPx() }
    // The gesture is on a box that doesn't move, so the finger and the player stay together.
    Box(
        Modifier.fillMaxSize().then(
            if (!showControls) {
                Modifier
            } else {
                Modifier.dragDown(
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
                controller, now, source, subscribed, liked, videoOnly, showControls, player,
                videos, onVideoBottom = { videoBottom = it },
            )
        }
    }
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
    player: PlayerActions,
    videos: VideoActions,
    onVideoBottom: (Float) -> Unit,
) {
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
            VideoSurface(controller, showControls, videoOnly, player.setFullscreen) {
                controlsVisible = it
            }
            when {
                now.error != null -> PlaybackError(now.error!!, controller::retry)
                now.opened == null ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center), Color.White)
            }
            if (!videoOnly && (controlsVisible || now.opened == null || now.error != null)) {
                IconButton(player.collapse, Modifier.align(Alignment.TopStart)) {
                    Icon(painterResource(R.drawable.ic_expand), "Minimize", tint = Color.White)
                }
            }
        }
        if (!videoOnly) Details(now, source, subscribed, liked, player, videos)
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun VideoSurface(
    controller: PlayerController,
    showControls: Boolean,
    fullscreen: Boolean,
    onFullscreen: ((Boolean) -> Unit)?,
    onControlsVisible: (Boolean) -> Unit = {},
) = AndroidView(
    factory = {
        PlayerView(it).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            setShowPreviousButton(false)
            setShowNextButton(false)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setEnableComposeSurfaceSyncWorkaround(true)
            controllerShowTimeoutMs = 3_000
            setControllerVisibilityListener(
                PlayerView.ControllerVisibilityListener { onControlsVisible(it == View.VISIBLE) },
            )
        }
    },
    modifier = Modifier.fillMaxSize(),
    update = { view ->
        view.player = controller.player
        view.useController = showControls
        if (onFullscreen != null) {
            // The view also calls this when the state is set below, which is not a tap.
            view.setFullscreenButtonClickListener { if (it != fullscreen) onFullscreen(it) }
            view.setFullscreenButtonState(fullscreen)
        }
    },
    onRelease = { it.player = null },
)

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

@kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Details(
    now: NowPlaying,
    source: VideoSource,
    subscribed: Boolean,
    liked: Boolean,
    player: PlayerActions,
    videos: VideoActions,
) {
    val opened = now.opened
    if (now.video.isLive && opened != null) {
        var tab by remember(now.video.id) { mutableStateOf(0) }
        Column(Modifier.fillMaxSize()) {
            PrimaryTabRow(tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Live chat") })
                Tab(tab == 1, { tab = 1 }, text = { Text("About") })
            }
            if (tab == 0) {
                Chat(source, now.video.id)
            } else {
                About(now, subscribed, liked, player, videos)
            }
        }
    } else {
        About(now, subscribed, liked, player, videos)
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
                val facts = video.facts()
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
                Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    liked, { player.setLiked(video, !liked) }, { Text("Like") },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_like), null, Modifier.size(18.dp))
                    },
                )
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

@Composable
private fun Chat(source: VideoSource, videoId: String) {
    val messages = remember(videoId) { mutableStateListOf<ChatMessage>() }
    var status by remember(videoId) { mutableStateOf<String?>("Connecting to the chat") }
    LaunchedEffect(videoId) {
        try {
            source.chat(videoId).collect {
                status = null
                messages += it
                if (messages.size > 500) messages.removeRange(0, 100)
            }
            status = "The chat has ended"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "The chat could not be loaded. ${errorText(e)}"
        }
    }
    // Reversed, so new messages push old ones up and the list stays put while scrolled back.
    LazyColumn(
        Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp),
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
    ) {
        status?.let {
            item {
                Text(
                    it, Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(messages.asReversed(), key = { it.id }) { ChatLine(it) }
    }
}

@Composable
private fun ChatLine(message: ChatMessage) {
    val paid = message.paidAmount
    Text(
        buildAnnotatedString {
            withStyle(
                SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium),
            ) { append(message.author) }
            if (paid != null) append(" $paid")
            append("  ")
            append(message.text)
        },
        if (paid == null) {
            Modifier
        } else {
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.tertiaryContainer).padding(12.dp)
        },
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** The small bar above the navigation while something plays. */
@Composable
internal fun MiniPlayer(
    controller: PlayerController,
    now: NowPlaying,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playing by rememberIsPlaying(controller)
    Surface(
        modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp)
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
