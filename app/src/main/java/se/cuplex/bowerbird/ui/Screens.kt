package se.cuplex.bowerbird.ui

import android.text.format.DateFormat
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import se.cuplex.bowerbird.LargeVideos
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.data.ChannelOrder
import se.cuplex.bowerbird.data.Subscription
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.source.Upcoming

/** What every list of videos needs from the rest of the app. */
internal class VideoActions(
    val play: (Video) -> Unit,
    /** Plays a named list, starting with the video at an index. */
    val playAll: (String, List<Video>, Int) -> Unit,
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
    /** False while the user swipes to or from it. */
    isOpen: Boolean,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    val large = LocalLook.current.largeVideos != LargeVideos.NOWHERE
    LaunchedEffect(grid, isOpen) {
        if (!isOpen) return@LaunchedEffect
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
                videoColumns(large), Modifier.fillMaxSize(), grid,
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
                        VideoItem(
                            item.video, large,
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
    channels: List<Subscription>?,
    order: ChannelOrder,
    onShowChannels: () -> Unit,
    videos: List<Video>?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    actions: VideoActions,
    padding: PaddingValues,
    onFindChannels: () -> Unit,
    onConnect: () -> Unit,
) = PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize().padding(padding)) {
    val large = LocalLook.current.largeVideos == LargeVideos.EVERYWHERE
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
        videoColumns(large), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            ChannelStrip(channels, order, onShowChannels, actions.openChannel)
        }
        videoItems(videos, large, actions)
    }
}

internal fun androidx.compose.foundation.lazy.grid.LazyGridScope.videoItems(
    videos: List<Video>,
    large: Boolean,
    actions: VideoActions,
) = items(videos, key = { it.id }) { video ->
    VideoItem(
        video, large,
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
                maxLines = 2, overflow = TextOverflow.Ellipsis,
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

/** There is nothing to play yet, so all it offers is not to forget it. */
@Composable
private fun UpcomingRow(upcoming: Upcoming, onRemind: () -> Unit) = VideoRow(
    upcoming.video, onClick = {}, onMenu = {},
    note = listOfNotNull(
        formatStart(upcoming.startsAt, DateFormat.is24HourFormat(LocalContext.current)),
        upcoming.waiting?.let { "${formatCount(it)} waiting" },
    ).joinToString(", "),
    handle = {
        IconButton(onRemind) {
            Icon(
                painterResource(R.drawable.ic_calendar), "Add to the calendar",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    },
)

@Composable
internal fun ChannelScreen(
    model: ChannelViewModel,
    subscribed: Boolean,
    onSubscribed: (Channel, Boolean) -> Unit,
    nest: NestActions,
    actions: VideoActions,
    /** Puts a planned stream in the calendar. */
    onRemind: (Upcoming) -> Unit,
    padding: PaddingValues,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    val large = LocalLook.current.largeVideos == LargeVideos.EVERYWHERE
    LoadMore(grid, model::loadMore)
    val channel = state.channel
    when {
        channel == null && state.error != null -> Message(
            "Could not open the channel", state.error!!, Modifier.padding(padding),
            action = "Try again", onAction = model::load,
        )
        channel == null -> Loading(Modifier.padding(padding))
        else -> LazyVerticalGrid(
            videoColumns(large), Modifier.fillMaxSize().padding(padding), grid,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = 8.dp)) {
                    ChannelRow(channel, onClick = {}) {
                        SubscribeButton(subscribed) { onSubscribed(channel, it) }
                    }
                    Row(Modifier.padding(horizontal = 16.dp)) { NestChip(channel, nest) }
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
            if (state.upcoming.isNotEmpty()) {
                item("upcoming", { GridItemSpan(maxLineSpan) }) { SectionTitle("Upcoming") }
                items(state.upcoming, key = { "upcoming ${it.video.id}" }) {
                    UpcomingRow(it) { onRemind(it) }
                }
                item("videos", { GridItemSpan(maxLineSpan) }) { SectionTitle("Videos") }
            }
            videoItems(state.videos, large, actions)
            loadingMore(state.loading)
        }
    }
}
