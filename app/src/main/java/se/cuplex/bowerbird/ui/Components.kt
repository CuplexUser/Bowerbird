package se.cuplex.bowerbird.ui

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Video

/** The picture of something that isn't a single video. */
@Composable
internal fun Picture(url: String?, modifier: Modifier) = AsyncImage(
    url, null,
    modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    contentScale = ContentScale.Crop,
)

@Composable
internal fun Thumbnail(
    video: Video,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    /** How much has been watched, from 0 to 1. */
    progress: Float? = null,
) {
    Box(
        modifier.aspectRatio(16f / 9f).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        AsyncImage(
            video.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
        )
        val badge = if (video.isLive) "Live" else video.durationSeconds?.let(::formatDuration)
        if (badge != null) {
            Text(
                badge,
                Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(6.dp))
                    .background(
                        if (video.isLive) Color(0xFFC62B3B) else Color(0xD90B0E22),
                    ).padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (progress != null) {
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp)
                    .background(Color(0x99000000)),
            ) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f))
                        .background(Color(0xFFFFD057)),
                )
            }
        }
    }
}

/** The large form, for the feeds. */
@Composable
internal fun VideoCard(
    video: Video,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    reason: String? = null,
) {
    Column(modifier.clickable(onClickLabel = "Play", onClick = onClick).padding(bottom = 16.dp)) {
        Thumbnail(video, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            RoundedCornerShape(20.dp), progress)
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    video.title, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                VideoFacts(video)
                if (reason != null) Reason(reason, Modifier.padding(top = 8.dp))
            }
            MenuButton(onMenu)
        }
    }
}

/** Says why a video is here. The straw-colored beak is the app's signature. */
@Composable
internal fun Reason(text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(R.drawable.ic_play), null, Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.tertiary,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun VideoFacts(video: Video, maxLines: Int = 2) {
    Text(
        listOf(video.channelName, video.facts()).filter { it.isNotEmpty() }.joinToString("\n"),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}

/** Columns for videos in one of the two forms. */
internal fun videoColumns(large: Boolean) = GridCells.Adaptive(if (large) 340.dp else 380.dp)

/** A video in a list where the user chooses the form. */
@Composable
internal fun VideoItem(
    video: Video,
    large: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    progress: Float? = null,
    reason: String? = null,
) = if (large) {
    VideoCard(video, onClick, onMenu, progress = progress, reason = reason)
} else {
    VideoRow(video, onClick, onMenu, progress = progress, note = reason)
}

/** The compact form, for lists that are scanned rather than browsed. */
@Composable
internal fun VideoRow(
    video: Video,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    /** Takes the place of the menu button. The row can't be tapped then. */
    handle: (@Composable () -> Unit)? = null,
    note: String? = null,
    noteIsError: Boolean = false,
) {
    Row(
        modifier.fillMaxWidth()
            .clickable(handle == null, onClickLabel = "Play", onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Thumbnail(video, Modifier.width(152.dp), progress = progress)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                video.title, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            VideoFacts(video)
            if (note != null) {
                Text(
                    note, Modifier.padding(top = 2.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noteIsError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    },
                )
            }
        }
        if (handle != null) handle() else MenuButton(onMenu)
    }
}

@Composable
private fun MenuButton(onClick: () -> Unit) {
    IconButton(onClick) {
        Icon(
            painterResource(R.drawable.ic_more), "More options",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun Avatar(channel: Channel, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            channel.name.take(1).uppercase(),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            style = MaterialTheme.typography.titleMedium,
        )
        AsyncImage(channel.avatarUrl, null, Modifier.fillMaxSize())
    }
}

/** Fills a screen that has nothing to show, and says what to do about it. */
@Composable
internal fun Message(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
    otherAction: String? = null,
    onOtherAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(112.dp).clip(CircleShape).background(Color(0xFF4460F7)),
        ) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            text, Modifier.widthIn(max = 420.dp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (action != null) {
            Spacer(Modifier.height(24.dp))
            Button(onAction) { Text(action) }
        }
        if (otherAction != null) TextButton(onOtherAction) { Text(otherAction) }
    }
}
