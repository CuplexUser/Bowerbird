package se.cuplex.bowerbird.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.recommend.Recommendation
import kotlin.math.abs

internal class MenuTarget(
    val video: Video,
    val recommendation: Recommendation? = null,
    /** Set where the video can be removed from the history. */
    val onRemoveFromHistory: (() -> Unit)? = null,
    /** Set where the video can be removed from a playlist. */
    val onRemoveFromPlaylist: (() -> Unit)? = null,
    /** Whether to offer seeing less like this. Makes no sense for what the user downloaded. */
    val canTurnDown: Boolean = true,
)

internal class MenuActions(
    val openChannel: (Video) -> Unit,
    val save: (Video) -> Unit,
    val share: (Video) -> Unit,
    val react: (Video, Reaction) -> Unit,
    val block: (Video) -> Unit,
    val downloads: DownloadActions,
    val nest: NestActions,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoMenu(target: MenuTarget, actions: MenuActions, onDismiss: () -> Unit) {
    var explaining by remember(target) { mutableStateOf(false) }
    val video = target.video
    fun run(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
    }
    ModalBottomSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Text(
                video.title, Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (explaining && target.recommendation != null) {
                Explanation(target.recommendation)
                return@Column
            }
            if (target.recommendation != null) {
                MenuItem(R.drawable.ic_info, "Why am I seeing this?") { explaining = true }
            }
            MenuItem(R.drawable.ic_subscriptions, "Go to ${video.channelName}", run { actions.openChannel(video) })
            val isInNest = video.channelId in actions.nest
            MenuItem(
                R.drawable.ic_nest,
                if (isInNest) "Remove channel from Nest" else "Add channel to Nest",
                run {
                    actions.nest.change(Channel(video.channelId, video.channelName), !isInNest)
                },
            )
            MenuItem(R.drawable.ic_playlist_add, "Save to playlist", run { actions.save(video) })
            target.onRemoveFromPlaylist?.let {
                MenuItem(R.drawable.ic_delete, "Remove from this playlist", run(it))
            }
            DownloadMenuItems(video, actions.downloads, ::run)
            MenuItem(R.drawable.ic_share, "Share", run { actions.share(video) })
            target.onRemoveFromHistory?.let {
                MenuItem(R.drawable.ic_delete, "Remove from history", run(it))
            }
            if (!target.canTurnDown) return@Column
            MenuItem(
                R.drawable.ic_close, "Not interested",
                run { actions.react(video, Reaction.NOT_INTERESTED) },
            )
            MenuItem(
                R.drawable.ic_less, "Hide ${video.channelName} for 30 days",
                run { actions.react(video, Reaction.LESS_FROM_CHANNEL) },
            )
            MenuItem(R.drawable.ic_block, "Block ${video.channelName}", run { actions.block(video) })
        }
    }
}

@Composable
internal fun MenuItem(icon: Int, text: String, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    leadingContent = { Icon(painterResource(icon), null) },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    modifier = Modifier.clickable(onClick = onClick),
)

/** Shows the real numbers behind the ranking. */
@Composable
private fun Explanation(item: Recommendation) {
    val shown = item.reasons.filter { abs(it.second) > 0.05 }
    val largest = shown.maxOfOrNull { abs(it.second) } ?: 1.0
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
        Text(
            if (item.isExploration) {
                "This is outside your usual topics. A few of these are mixed in so that your " +
                    "feed can discover new interests."
            } else {
                "These things decided how high it ranked. Longer bars counted more."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        shown.forEach { (feature, amount) ->
            Column(Modifier.padding(top = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(feature.label, Modifier.weight(1f))
                    Text(
                        if (amount > 0) "Raised it" else "Lowered it",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box(
                    Modifier.padding(top = 6.dp).fillMaxWidth().height(8.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Box(
                        Modifier.fillMaxWidth((abs(amount) / largest).toFloat()).height(8.dp)
                            .clip(CircleShape).background(
                                if (amount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            ),
                    )
                }
            }
        }
    }
}
