package se.cuplex.bowerbird.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.data.Download
import se.cuplex.bowerbird.data.DownloadState
import se.cuplex.bowerbird.download.DownloadProgress
import se.cuplex.bowerbird.model.Video

/** The downloads by video ID, and what can be done with them. */
internal class DownloadActions(
    val all: Map<String, Download>,
    val progress: StateFlow<DownloadProgress?>,
    /** Also starts one again that failed. */
    val start: (Video) -> Unit,
    /** Deletes or stops a download. */
    val remove: (Video) -> Unit,
    val export: (Video) -> Unit,
)

@Composable
internal fun DownloadsScreen(
    downloads: List<Download>?,
    progress: StateFlow<DownloadProgress?>,
    isWaitingForWifi: Boolean,
    picture: (Video) -> String?,
    actions: VideoActions,
    padding: PaddingValues,
) {
    val list = downloads ?: return
    if (list.isEmpty()) {
        Message(
            "No downloads yet",
            "Choose Download in the menu of any video to watch it without internet later.",
            Modifier.padding(padding),
        )
        return
    }
    val now by progress.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LazyVerticalGrid(
        GridCells.Adaptive(380.dp), Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            val size = Formatter.formatShortFileSize(context, list.sumOf { it.bytes ?: 0 })
            Text(
                "${videoCount(list.size)}, $size",
                Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(list, key = { it.video.id }) { download ->
            val video = download.video
            val shown = remember(download) { video.copy(thumbnailUrl = picture(video)) }
            VideoRow(
                shown,
                onClick = { actions.play(video) },
                onMenu = { actions.menu(MenuTarget(video, canTurnDown = false)) },
                modifier = Modifier.animateItem(),
                progress = actions.progress(video),
                note = when (download.state) {
                    DownloadState.DONE ->
                        Formatter.formatShortFileSize(context, download.bytes ?: 0)
                    DownloadState.FAILED -> "Not downloaded. ${download.error.orEmpty()}"
                    DownloadState.WAITING -> {
                        val percent = now?.takeIf { it.videoId == video.id }?.percent
                        when {
                            percent != null -> "Downloading, $percent%"
                            now == null && isWaitingForWifi -> "Waiting for Wi-Fi"
                            else -> "Waiting"
                        }
                    }
                },
                noteIsError = download.state == DownloadState.FAILED,
            )
        }
    }
}

/** What the menu of a video offers. */
@Composable
internal fun DownloadMenuItems(
    video: Video,
    actions: DownloadActions,
    run: (action: () -> Unit) -> () -> Unit,
) = when (actions.all[video.id]?.state) {
    null -> if (video.isLive) {
        Unit
    } else {
        MenuItem(R.drawable.ic_download, "Download", run { actions.start(video) })
    }
    DownloadState.WAITING ->
        MenuItem(R.drawable.ic_close, "Stop the download", run { actions.remove(video) })
    DownloadState.FAILED -> {
        MenuItem(R.drawable.ic_download, "Try the download again", run { actions.start(video) })
        MenuItem(R.drawable.ic_delete, "Remove from downloads", run { actions.remove(video) })
    }
    DownloadState.DONE -> {
        MenuItem(R.drawable.ic_copy, "Save a copy as a file", run { actions.export(video) })
        MenuItem(R.drawable.ic_delete, "Delete the download", run { actions.remove(video) })
    }
}

/** The same for the page of the player. */
@Composable
internal fun DownloadChip(video: Video, actions: DownloadActions) {
    val state = actions.all[video.id]?.state
    val now by actions.progress.collectAsStateWithLifecycle()
    var asking by remember(video.id) { mutableStateOf(false) }
    FilterChip(
        selected = state == DownloadState.DONE,
        onClick = {
            if (state == null || state == DownloadState.FAILED) actions.start(video) else asking = true
        },
        label = {
            Text(
                when (state) {
                    null, DownloadState.FAILED -> "Download"
                    DownloadState.WAITING ->
                        now?.takeIf { it.videoId == video.id }?.let { "${it.percent}%" } ?: "Waiting"
                    DownloadState.DONE -> "Downloaded"
                },
            )
        },
        leadingIcon = { Icon(painterResource(R.drawable.ic_download), null, Modifier.size(18.dp)) },
    )
    if (asking) {
        val isDone = state == DownloadState.DONE
        AlertDialog(
            { asking = false },
            confirmButton = {
                TextButton({
                    asking = false
                    actions.remove(video)
                }) { Text(if (isDone) "Delete" else "Stop") }
            },
            dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
            title = { Text(if (isDone) "Delete the download?" else "Stop the download?") },
            text = { Text("You can still watch the video over the internet.") },
        )
    }
}
