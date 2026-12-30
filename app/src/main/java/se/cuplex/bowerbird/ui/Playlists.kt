package se.cuplex.bowerbird.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.data.Download
import se.cuplex.bowerbird.data.Playlist
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.player.Queue

internal fun videoCount(count: Int) = if (count == 1) "1 video" else "$count videos"

/** What the user kept: the history, the downloads and the playlists. */
@Composable
internal fun LibraryScreen(
    app: BowerbirdApp,
    onOpen: (Playlist) -> Unit,
    history: List<Video>?,
    onHistory: () -> Unit,
    downloads: List<Download>?,
    onDownloads: () -> Unit,
    onConnect: () -> Unit,
    padding: PaddingValues,
) {
    val playlists by app.library.playlists.collectAsStateWithLifecycle(null)
    val account by app.account.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var naming by rememberSaveable { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    val list = playlists
    // Something that comes later would end up above what is on screen, where nobody sees it.
    if (list == null || history == null || downloads == null) return
    LazyVerticalGrid(
        GridCells.Adaptive(380.dp), Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(key = "history") {
            PlaylistRow(
                "History", history.size, history.firstOrNull()?.thumbnailUrl, onHistory,
                R.drawable.ic_history,
            )
        }
        item(key = "downloads") {
            PlaylistRow(
                "Downloads", downloads.size, downloads.firstOrNull()?.video?.let(app.downloads::picture),
                onDownloads, R.drawable.ic_download,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 8.dp)) {
                Text(
                    "Playlists", Modifier.padding(bottom = 8.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ naming = true }) { Text("New playlist") }
                    if (account.connected) {
                        FilledTonalButton(
                            {
                                importing = true
                                scope.launch {
                                    result = app.account.importPlaylists()
                                    importing = false
                                }
                            },
                            enabled = !importing,
                        ) { Text("Import from YouTube") }
                    } else {
                        TextButton(onConnect) { Text("Connect YouTube to import") }
                    }
                }
                if (importing) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                }
                result?.let {
                    Text(it, Modifier.padding(top = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (list.isEmpty()) {
                    Text(
                        "You have no playlists yet. Make one here, or tap Save on any video.",
                        Modifier.padding(top = 24.dp),
                    )
                }
            }
        }
        items(list, key = { it.id }) {
            PlaylistRow(it.name, it.count, it.thumbnailUrl, { onOpen(it) })
        }
    }
    if (naming) {
        NameDialog("New playlist", "", "Create", { naming = false }) { name ->
            app.scope.launch { app.library.createPlaylist(name) }
        }
    }
}

@Composable
private fun PlaylistRow(
    name: String,
    count: Int,
    pictureUrl: String?,
    onClick: () -> Unit,
    icon: Int? = null,
) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(contentAlignment = Alignment.Center) {
        Picture(pictureUrl, Modifier.width(120.dp))
        if (icon != null && pictureUrl == null) Icon(painterResource(icon), null)
    }
    Spacer(Modifier.width(16.dp))
    Column {
        Text(
            name, style = MaterialTheme.typography.titleMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            videoCount(count), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun PlaylistScreen(
    id: Long,
    name: String,
    app: BowerbirdApp,
    actions: VideoActions,
    onRenamed: (String) -> Unit,
    onDeleted: () -> Unit,
    padding: PaddingValues,
) {
    val videos by remember(id) { app.library.playlistVideos(id) }.collectAsStateWithLifecycle(null)
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var sorting by rememberSaveable { mutableStateOf(false) }
    // The order while the user drags, until the library has it too.
    var moved by remember(id) { mutableStateOf<List<Video>?>(null) }
    val grid = rememberLazyGridState()
    val saved = videos ?: return
    val list = moved ?: saved
    val current by rememberUpdatedState(list)
    fun move(from: Int, to: Int) {
        if (from !in current.indices || to !in current.indices) return
        moved = current.toMutableList().apply { add(to, removeAt(from)) }
    }
    val reordering = remember(grid, id) {
        Reordering(grid) { from, to ->
            move(current.indexOfFirst { it.id == from }, current.indexOfFirst { it.id == to })
        }
    }
    fun save() {
        val ids = moved?.map { it.id } ?: return
        app.scope.launch { app.library.orderPlaylist(id, ids) }
    }
    LaunchedEffect(saved) { if (reordering.dragged == null) moved = null }
    ScrollWhileDragging(reordering)
    BackHandler(sorting) { sorting = false }
    Column(Modifier.fillMaxSize().padding(padding)) {
        if (sorting) {
            Row(
                Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Drag the videos into the order you want.", Modifier.weight(1f))
                Button({ sorting = false }, Modifier.padding(start = 16.dp)) { Text("Done") }
            }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(380.dp), Modifier.fillMaxSize(), grid,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (!sorting) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.padding(start = 16.dp, end = 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button({ actions.playAll(name, list, 0) }, enabled = list.isNotEmpty()) {
                        Icon(painterResource(R.drawable.ic_play), null, Modifier.size(18.dp))
                        Text("Play", Modifier.padding(start = 8.dp))
                    }
                    FilledTonalButton(
                        { actions.playAll(name, list.shuffled(), 0) },
                        Modifier.padding(horizontal = 8.dp), enabled = list.size > 1,
                    ) {
                        Icon(painterResource(R.drawable.ic_shuffle), null, Modifier.size(18.dp))
                        Text("Shuffle", Modifier.padding(start = 8.dp))
                    }
                    Text(
                        videoCount(list.size), Modifier.weight(1f), maxLines = 1,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box {
                        var open by remember { mutableStateOf(false) }
                        IconButton({ open = true }) {
                            Icon(painterResource(R.drawable.ic_more), "More for this playlist")
                        }
                        DropdownMenu(open, { open = false }) {
                            DropdownMenuItem({ Text("Rename") }, {
                                open = false
                                renaming = true
                            })
                            if (list.size > 1) {
                                DropdownMenuItem({ Text("Change order") }, {
                                    open = false
                                    sorting = true
                                })
                            }
                            DropdownMenuItem({ Text("Delete") }, {
                                open = false
                                deleting = true
                            })
                        }
                    }
                }
                if (list.isEmpty()) {
                    Text(
                        "Nothing here yet. Tap Save on any video to add it.",
                        Modifier.padding(top = 72.dp).padding(horizontal = 16.dp),
                    )
                }
            }
            itemsIndexed(list, key = { _, it -> it.id }) { index, video ->
                VideoRow(
                    video, onClick = { actions.playAll(name, list, index) },
                    onMenu = {
                        actions.menu(
                            MenuTarget(
                                video,
                                onRemoveFromPlaylist = {
                                    app.scope.launch { app.library.setInPlaylist(id, video, false) }
                                },
                            ),
                        )
                    },
                    modifier = if (reordering.dragged == video.id) {
                        Modifier.dragged(reordering).background(MaterialTheme.colorScheme.surface)
                    } else {
                        Modifier.animateItem()
                    },
                    progress = actions.progress(video),
                    handle = if (!sorting) null else {
                        {
                            DragHandle(
                                video.id, reordering,
                                onStep = {
                                    move(index, index + it)
                                    save()
                                },
                                onDropped = ::save,
                            )
                        }
                    },
                )
            }
        }
    }
    if (renaming) {
        NameDialog("Rename playlist", name, "Rename", { renaming = false }) {
            app.scope.launch { app.library.renamePlaylist(id, it) }
            onRenamed(it)
        }
    }
    if (deleting) {
        AlertDialog(
            { deleting = false },
            confirmButton = {
                TextButton({
                    deleting = false
                    app.scope.launch { app.library.deletePlaylist(id) }
                    onDeleted()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
            title = { Text("Delete $name?") },
            text = { Text("The list is gone then, but not the videos in it.") },
        )
    }
}

/** Lets the user choose the playlists that a video is in. Nothing changes until they save. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SaveSheet(
    video: Video,
    app: BowerbirdApp,
    /** Called with what to tell the user. */
    onSaved: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val library = app.library
    val playlists by library.playlists.collectAsStateWithLifecycle(null)
    val before by remember(video.id) { library.playlistsWith(video.id) }
        .collectAsStateWithLifecycle(null)
    // Null until the user taps something.
    var chosen by remember(video.id) { mutableStateOf<Set<Long>?>(null) }
    var naming by rememberSaveable { mutableStateOf(false) }
    val list = playlists.orEmpty()
    fun save(newName: String? = null) {
        val old = before.orEmpty()
        val new = chosen ?: old
        app.scope.launch {
            (new - old).forEach { library.setInPlaylist(it, video, true) }
            (old - new).forEach { library.setInPlaylist(it, video, false) }
            newName?.let { library.setInPlaylist(library.createPlaylist(it), video, true) }
        }
        savedMessage(
            list.filter { it.id in new - old }.map { it.name } + listOfNotNull(newName),
            list.filter { it.id in old - new }.map { it.name },
        )?.let(onSaved)
        onDismiss()
    }
    ModalBottomSheet(onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                "Save to playlist", Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                style = MaterialTheme.typography.titleLarge,
            )
            // The button stays in view, however many playlists there are.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                list.forEach { playlist ->
                    val current = chosen ?: before.orEmpty()
                    val on = playlist.id in current
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(on, enabled = before != null, role = Role.Checkbox) {
                                chosen = if (it) current + playlist.id else current - playlist.id
                            }
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, null)
                        Text(
                            playlist.name, Modifier.padding(start = 16.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                MenuItem(R.drawable.ic_add, "New playlist") { naming = true }
            }
            if (list.isNotEmpty()) {
                Button(
                    { save() },
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                    enabled = before != null,
                ) { Text("Save") }
            }
        }
    }
    if (naming) {
        NameDialog("New playlist", "", "Create and save", { naming = false }) { save(it) }
    }
}

/** Says what changed, or null when nothing did. */
internal fun savedMessage(added: List<String>, removed: List<String>): String? = when {
    added.isEmpty() && removed.isEmpty() -> null
    added.isNotEmpty() && removed.isNotEmpty() -> "Playlists changed"
    added.size == 1 -> "Saved to ${added.single()}"
    added.isNotEmpty() -> "Saved to ${added.size} playlists"
    removed.size == 1 -> "Removed from ${removed.single()}"
    else -> "Removed from ${removed.size} playlists"
}

@Composable
private fun NameDialog(
    title: String,
    name: String,
    action: String,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(name) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    AlertDialog(
        onDismiss,
        confirmButton = {
            TextButton(
                {
                    onDismiss()
                    onDone(text.trim())
                },
                enabled = text.isNotBlank(),
            ) { Text(action) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.focusRequester(field), label = { Text("Name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            )
        },
    )
}

/** The same as [QueueBar] on top of the video, for when there is nothing but the video. */
@Composable
internal fun FullscreenQueueBar(
    queue: Queue,
    title: String,
    onSkip: (Int) -> Unit,
    modifier: Modifier = Modifier,
) = Surface(
    modifier.padding(8.dp).widthIn(max = 440.dp),
    shape = CircleShape, color = Color(0x800B0E22), contentColor = Color.White,
) {
    // The buttons come first, so that they stay in place when the title changes.
    Row(Modifier.padding(start = 4.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        SkipButtons(queue, onSkip)
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                title, style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${queue.index + 1} of ${queue.videos.size}",
                style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
        }
    }
}

@Composable
private fun SkipButtons(queue: Queue, onSkip: (Int) -> Unit) {
    IconButton({ onSkip(-1) }, enabled = queue.previous != null) {
        Icon(painterResource(R.drawable.ic_previous), "Previous video")
    }
    IconButton({ onSkip(1) }, enabled = queue.next != null) {
        Icon(painterResource(R.drawable.ic_next), "Next video")
    }
}

/** Shows what else is going to play, below the video. */
@Composable
internal fun QueueBar(queue: Queue, onSkip: (Int) -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_playlist), null, Modifier.size(20.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                queue.name, Modifier.padding(horizontal = 12.dp).weight(1f, fill = false),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${queue.index + 1} of ${queue.videos.size}",
                style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
        }
        SkipButtons(queue, onSkip)
    }
}
