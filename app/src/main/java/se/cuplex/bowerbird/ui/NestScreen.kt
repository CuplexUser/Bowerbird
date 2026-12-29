package se.cuplex.bowerbird.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.model.Channel

/** Lets every place that shows a channel put it in the Nest or take it out. */
internal class NestActions(
    val ids: Set<String>,
    val change: (Channel, on: Boolean) -> Unit,
) {
    operator fun contains(channelId: String) = channelId in ids
}

/** The user's own choice of channels. Nothing gets in here by itself. */
@Composable
internal fun NestScreen(
    channels: List<Channel>?,
    openChannel: (Channel) -> Unit,
    onAdd: () -> Unit,
    onRemove: (Channel) -> Unit,
    onOrder: (ids: List<String>) -> Unit,
    padding: PaddingValues,
) {
    val saved = channels ?: return
    var editing by rememberSaveable { mutableStateOf(false) }
    // The order while the user drags, until the library has it too.
    var moved by remember { mutableStateOf<List<Channel>?>(null) }
    val list = moved ?: saved
    val current by rememberUpdatedState(list)
    val grid = rememberLazyGridState()
    fun move(from: Int, to: Int) {
        if (from !in current.indices || to !in current.indices) return
        moved = current.toMutableList().apply { add(to, removeAt(from)) }
    }
    val reordering = remember(grid) {
        Reordering(grid) { from, to ->
            move(current.indexOfFirst { it.id == from }, current.indexOfFirst { it.id == to })
        }
    }
    fun save() = moved?.let { onOrder(it.map(Channel::id)) } ?: Unit
    LaunchedEffect(saved) {
        if (reordering.dragged == null) moved = null
        if (saved.isEmpty()) editing = false
    }
    ScrollWhileDragging(reordering)
    BackHandler(editing) { editing = false }

    if (list.isEmpty()) {
        Message(
            "Your Nest is empty",
            "Keep the channels here that you come back to. Tap one to choose from its videos, " +
                "newest first. You don't have to be subscribed.",
            Modifier.padding(padding), action = "Add channels", onAction = onAdd,
        )
        return
    }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (editing) "Hold a channel to move it" else channelCount(list.size),
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            )
            TextButton({ editing = !editing }) { Text(if (editing) "Done" else "Edit") }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(108.dp), Modifier.fillMaxSize(), grid,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        ) {
            itemsIndexed(list, key = { _, it -> it.id }) { index, channel ->
                Box(
                    if (reordering.dragged == channel.id) {
                        Modifier.dragged(reordering, RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                    } else {
                        Modifier.animateItem()
                    },
                ) {
                    ChannelTile(
                        channel, null,
                        Modifier.fillMaxWidth()
                            .clickable(!editing) { openChannel(channel) }
                            .movable(
                                channel.id, reordering,
                                onStart = { editing = true },
                                onStep = {
                                    move(index, index + it)
                                    save()
                                },
                                onDropped = ::save,
                            ),
                    )
                    if (editing) {
                        FilledTonalIconButton(
                            { onRemove(channel) }, Modifier.align(Alignment.TopEnd).size(40.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                "Remove ${channel.name} from Nest", Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
            // The number as the key keeps channels from being dragged past it.
            if (!editing) item(key = 0) { AddTile(onAdd, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun AddTile(onClick: () -> Unit, modifier: Modifier) = Column(
    modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 10.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Box(
        Modifier.size(80.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(R.drawable.ic_add), null, Modifier.size(32.dp)) }
    Text(
        "Add", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge,
        textAlign = TextAlign.Center,
    )
}

/** For places with room for words. */
@Composable
internal fun NestChip(
    channel: Channel,
    nest: NestActions,
    add: String = "Add to Nest",
    added: String = "In your Nest",
) {
    val isIn = channel.id in nest
    FilterChip(
        isIn, { nest.change(channel, !isIn) }, { Text(if (isIn) added else add) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_nest), null, Modifier.size(18.dp)) },
    )
}

/** For lists, where there is only room for a picture. */
@Composable
internal fun NestButton(channel: Channel, nest: NestActions) {
    val isIn = channel.id in nest
    FilledTonalIconToggleButton(isIn, { nest.change(channel, it) }) {
        Icon(
            painterResource(R.drawable.ic_nest),
            if (isIn) "Remove ${channel.name} from Nest" else "Add ${channel.name} to Nest",
        )
    }
}
