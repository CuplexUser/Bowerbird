package se.cuplex.bowerbird.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video

/** What every list of videos needs from the rest of the app. */
internal class VideoActions(
    val play: (Video) -> Unit,
    val menu: (MenuTarget) -> Unit,
    val openChannel: (Channel) -> Unit,
    /** Watched share of a video, from 0 to 1, or null when it wasn't started. */
    val progress: (Video) -> Float?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedScreen(
    model: FeedViewModel,
    kind: FeedKind,
    actions: VideoActions,
    padding: PaddingValues,
    onFindChannels: () -> Unit,
    onConnect: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        // A video counts as shown once it has stayed on screen for a second.
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
            .collectLatest {
                delay(1_000)
                model.seen(it)
            }
    }
    PullToRefreshBox(
        state.refreshing, model::refresh, Modifier.fillMaxSize().padding(padding),
    ) {
        val items = state.items
        when {
            items == null -> Unit
            items.isEmpty() && kind == FeedKind.FOR_YOU && !state.hasSubscriptions -> Message(
                "Collect some channels",
                "Bring in your YouTube subscriptions, or find a few channels you like. This feed " +
                    "then learns what you enjoy.",
                action = "Connect YouTube", onAction = onConnect,
                otherAction = "Find channels", onOtherAction = onFindChannels,
            )
            items.isEmpty() && state.refreshing -> Unit
            items.isEmpty() && kind == FeedKind.NEW_TO_YOU -> Message(
                "Nothing new yet",
                "Watch a few videos first. What goes well with them shows up here.",
            )
            items.isEmpty() -> Message(
                "You're all caught up",
                "Pull down to check for new videos.",
            )
            else -> LazyVerticalGrid(
                GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), grid,
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            ) {
                if (state.failedChannels > 0) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "New videos from ${state.failedChannels} channels could not be " +
                                "loaded. Pull down to try again.",
                            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                items(items, key = { it.video.id }) { item ->
                    Column(Modifier.animateItem()) {
                        VideoCard(
                            item.video,
                            onClick = { actions.play(item.video) },
                            onMenu = { actions.menu(MenuTarget(item.video, item)) },
                            progress = actions.progress(item.video),
                            reason = item.reason(),
                        )
                        // Extra uploads are folded away, so that one channel can't fill the feed.
                        if (item.moreFromChannel > 0) {
                            TextButton(
                                {
                                    actions.openChannel(
                                        Channel(item.video.channelId, item.video.channelName),
                                    )
                                },
                                Modifier.padding(start = 8.dp, bottom = 8.dp),
                            ) {
                                Text(
                                    "${item.moreFromChannel} more from ${item.video.channelName}",
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubscriptionsScreen(
    channels: List<Channel>?,
    videos: List<Video>?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    actions: VideoActions,
    padding: PaddingValues,
    onFindChannels: () -> Unit,
    onConnect: () -> Unit,
) = PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize().padding(padding)) {
    if (channels == null || videos == null) return@PullToRefreshBox
    if (channels.isEmpty()) {
        Message(
            "No subscriptions yet",
            "Every new video from your channels appears here, newest first.",
            action = "Connect YouTube", onAction = onConnect,
                otherAction = "Find channels", onOtherAction = onFindChannels,
        )
        return@PullToRefreshBox
    }
    LazyVerticalGrid(
        GridCells.Adaptive(380.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            LazyRow(contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                items(channels, key = { it.id }) { channel ->
                    Column(
                        Modifier.width(84.dp).clickable { actions.openChannel(channel) }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Avatar(channel, Modifier.size(56.dp))
                        Text(
                            channel.name, Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.labelMedium, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        videoRows(videos, actions)
    }
}

internal fun androidx.compose.foundation.lazy.grid.LazyGridScope.videoRows(
    videos: List<Video>,
    actions: VideoActions,
) = items(videos, key = { it.id }) { video ->
    VideoRow(
        video,
        onClick = { actions.play(video) },
        onMenu = { actions.menu(MenuTarget(video)) },
        progress = actions.progress(video),
    )
}

@Composable
internal fun ChannelRow(channel: Channel, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(channel, Modifier.size(48.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                channel.name, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            channel.subscriberCount?.let {
                Text(
                    "${formatCount(it)} subscribers",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
internal fun SubscribeButton(subscribed: Boolean, onChange: (Boolean) -> Unit) =
    if (subscribed) {
        FilledTonalButton({ onChange(false) }) { Text("Subscribed") }
    } else {
        Button({ onChange(true) }) { Text("Subscribe") }
    }

@Composable
internal fun HistoryScreen(
    model: HistoryViewModel,
    actions: VideoActions,
    padding: PaddingValues,
) {
    val videos by model.videos.collectAsStateWithLifecycle()
    val list = videos ?: return
    if (list.isEmpty()) {
        Message(
            "No history yet",
            "Videos you watch are listed here. The history stays on this phone.",
            Modifier.padding(padding),
        )
        return
    }
    LazyVerticalGrid(
        GridCells.Adaptive(380.dp), Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        items(list, key = { it.id }) { video ->
            VideoRow(
                video,
                onClick = { actions.play(video) },
                onMenu = {
                    actions.menu(
                        MenuTarget(video, onRemoveFromHistory = { model.remove(video) }),
                    )
                },
                modifier = Modifier.animateItem(),
                progress = actions.progress(video),
            )
        }
    }
}

@Composable
internal fun ChannelScreen(
    model: ChannelViewModel,
    subscribed: Boolean,
    onSubscribed: (Channel, Boolean) -> Unit,
    actions: VideoActions,
    padding: PaddingValues,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    LoadMore(grid, model::loadMore)
    val channel = state.channel
    when {
        channel == null && state.error != null -> Message(
            "Could not open the channel", state.error!!, Modifier.padding(padding),
            action = "Try again", onAction = model::load,
        )
        channel == null -> Loading(Modifier.padding(padding))
        else -> LazyVerticalGrid(
            GridCells.Adaptive(380.dp), Modifier.fillMaxSize().padding(padding), grid,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = 8.dp)) {
                    ChannelRow(channel, onClick = {}) {
                        SubscribeButton(subscribed) { onSubscribed(channel, it) }
                    }
                    channel.description?.let {
                        Text(
                            it, Modifier.padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            videoRows(state.videos, actions)
            loadingMore(state.loading)
        }
    }
}
