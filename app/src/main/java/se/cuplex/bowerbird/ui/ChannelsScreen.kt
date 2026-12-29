package se.cuplex.bowerbird.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.cuplex.bowerbird.ChannelSize
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.data.ChannelOrder
import se.cuplex.bowerbird.data.Subscription
import se.cuplex.bowerbird.data.inOrder
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.sourceOf
import se.cuplex.bowerbird.source.VideoSource

private val ChannelOrder.label
    get() = when (this) {
        ChannelOrder.NEWEST -> "Newest video"
        ChannelOrder.LAST_WATCHED -> "Last watched"
        ChannelOrder.MOST_WATCHED -> "Most watched"
        ChannelOrder.NAME -> "Name"
    }

/** What says why a channel is where it is. Null for the name, which is there anyway. */
private fun Subscription.detail(order: ChannelOrder): String? = when (order) {
    ChannelOrder.NEWEST -> newestAt?.let { formatAge(it) } ?: "No videos"
    ChannelOrder.LAST_WATCHED -> lastWatchedAt?.let { formatAge(it) } ?: "Not yet"
    ChannelOrder.MOST_WATCHED -> if (watched > 0) "$watched watched" else "Not lately"
    ChannelOrder.NAME -> null
}

internal fun channelCount(count: Int) = if (count == 1) "1 channel" else "$count channels"

/** The channels in a row above the newest videos, and the way to all of them. */
@Composable
internal fun ChannelStrip(
    channels: List<Subscription>,
    order: ChannelOrder,
    onShowAll: () -> Unit,
    openChannel: (Channel) -> Unit,
) = Column {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            channelCount(channels.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
        )
        TextButton(onShowAll) { Text("Show all") }
    }
    val sorted = remember(channels, order) { channels.inOrder(order) }
    val row = rememberLazyListState()
    // The row holds on to the channel at its start, so one that moves before it would stay hidden.
    LaunchedEffect(sorted.firstOrNull()?.channel?.id) {
        if (row.firstVisibleItemIndex < 3) row.scrollToItem(0)
    }
    LazyRow(state = row, contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(sorted, key = { it.channel.id }) { (channel) ->
            Column(
                Modifier.width(84.dp).clip(RoundedCornerShape(12.dp))
                    .clickable { openChannel(channel) }.padding(6.dp),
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

/** Every subscription, large enough to recognize. */
@Composable
internal fun ChannelsScreen(
    channels: List<Subscription>?,
    sources: List<VideoSource>,
    order: ChannelOrder,
    onOrder: (ChannelOrder) -> Unit,
    openChannel: (Channel) -> Unit,
    history: SearchHistory,
    padding: PaddingValues,
) {
    if (channels == null) return
    val focus = LocalFocusManager.current
    val searches by remember(history) { history.searches }.collectAsStateWithLifecycle(emptyList())
    var typing by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var onlyFrom by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = onlyFrom.takeIf { id -> sources.any { it.id == id } }
    val shown = remember(channels, order, query, chosen) {
        channels.filter { (channel) ->
            (chosen == null || sourceOf(channel.id) == chosen) &&
                channel.name.contains(query.trim(), ignoreCase = true)
        }.inOrder(order)
    }
    val grid = rememberLazyGridState()
    // Another selection starts at the top, but coming back from a channel does not.
    val selection = "$order $chosen $query"
    var lastSelection by rememberSaveable { mutableStateOf(selection) }
    LaunchedEffect(selection) {
        if (selection != lastSelection) grid.scrollToItem(0)
        lastSelection = selection
    }
    // Takes the focus when a sheet closes, or the field would get it and open the keyboard.
    Column(Modifier.fillMaxSize().padding(padding).focusTarget()) {
        SearchField(
            query, { query = it }, "Find a channel",
            Modifier.onFocusChanged { typing = it.isFocused },
        ) {
            history.add(query)
            focus.clearFocus()
        }
        if (typing && query.isBlank() && searches.isNotEmpty()) {
            BackHandler { focus.clearFocus() }
            SearchList(searches, emptyList(), isComplete = true, history) {
                query = it
                history.add(it)
                focus.clearFocus()
            }
            return@Column
        }
        if (sources.size > 1) SourceChips(sources, chosen, "All") { onlyFrom = it }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                channelCount(shown.size), Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            OrderChip(order, onOrder)
        }
        if (shown.isEmpty()) {
            Message("No channels", "None of your channels fit this selection.")
            return@Column
        }
        LazyVerticalGrid(
            channelColumns(), Modifier.fillMaxSize(), grid,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        ) {
            items(shown, key = { it.channel.id }) { subscription ->
                ChannelTile(
                    subscription.channel, subscription.detail(order),
                    Modifier.clickable {
                        // What was typed is often only a few letters, and the name says more later.
                        if (query.isNotBlank()) history.add(subscription.channel.name)
                        openChannel(subscription.channel)
                    },
                )
            }
        }
    }
}

/** How large the picture of a channel is. */
internal val ChannelSize.picture: Dp
    get() = when (this) {
        ChannelSize.SMALL -> 60.dp
        ChannelSize.MEDIUM -> 80.dp
        ChannelSize.LARGE -> 120.dp
    }

/** Four, three or two next to each other on most phones. */
@Composable
internal fun channelColumns() = GridCells.Adaptive(
    when (LocalLook.current.channelSize) {
        ChannelSize.SMALL -> 84.dp
        ChannelSize.MEDIUM -> 108.dp
        ChannelSize.LARGE -> 150.dp
    },
)

@Composable
internal fun ChannelTile(channel: Channel, detail: String?, modifier: Modifier) =
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).then(modifier)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val size = LocalLook.current.channelSize
        Avatar(channel, Modifier.size(size.picture))
        Text(
            channel.name, Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.labelLarge, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        if (detail != null) {
            Text(
                // There is no room for all of "30 minutes ago" on a small one.
                if (size == ChannelSize.SMALL) detail.removeSuffix(" ago") else detail,
                style = MaterialTheme.typography.bodySmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

@Composable
private fun OrderChip(order: ChannelOrder, onOrder: (ChannelOrder) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    AssistChip(
        { open = true }, { Text(order.label) },
        leadingIcon = {
            Icon(painterResource(R.drawable.ic_sort), "Sorted by", Modifier.size(18.dp))
        },
    )
    DropdownMenu(open, { open = false }) {
        ChannelOrder.entries.forEach {
            DropdownMenuItem(
                {
                    Text(
                        it.label,
                        color = if (it == order) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                },
                {
                    open = false
                    onOrder(it)
                },
            )
        }
    }
}
