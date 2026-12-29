package se.cuplex.bowerbird.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.data.ChannelOrder
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.data.inOrder
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.source.SearchResult
import se.cuplex.bowerbird.source.VideoSource

internal data class ChannelSearchState(
    val query: String = "",
    /** By the name of the site. */
    val found: Map<String, List<Channel>> = emptyMap(),
    val errors: Map<String, String> = emptyMap(),
    val loading: Boolean = false,
)

/** Looks for channels on every site at once. */
internal class ChannelSearchViewModel : ViewModel() {
    private val _state = MutableStateFlow(ChannelSearchState())
    val state = _state.asStateFlow()
    private var job: Job? = null

    fun search(text: String, sources: List<VideoSource>) {
        val query = text.trim()
        if (query.isEmpty()) return
        job?.cancel()
        _state.value = ChannelSearchState(query, loading = true)
        job = viewModelScope.launch {
            sources.map { source ->
                async {
                    try {
                        val channels = channelsIn(source.search(query).items)
                        _state.update { it.copy(found = it.found + (source.name to channels)) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _state.update {
                            it.copy(errors = it.errors + (source.name to errorText(e)))
                        }
                    }
                }
            }.awaitAll()
            _state.update { it.copy(loading = false) }
        }
    }
}

/** The channels that were found, followed by those of the videos that were found. */
internal fun channelsIn(results: List<SearchResult>): List<Channel> {
    val channels = results.filterIsInstance<SearchResult.OfChannel>().map { it.channel }
    val ofVideos = results.filterIsInstance<SearchResult.OfVideo>()
        .map { Channel(it.video.channelId, it.video.channelName) }
        .filter { it.id.substringAfter(':').isNotEmpty() && it.name.isNotEmpty() }
    return (channels + ofVideos).distinctBy { it.id }
}

/** Where the user picks channels for the Nest, from the ones they know or by searching. */
@Composable
internal fun NestAddScreen(
    model: ChannelSearchViewModel,
    library: Library,
    sources: List<VideoSource>,
    nest: NestActions,
    openChannel: (Channel) -> Unit,
    padding: PaddingValues,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val opened by remember(sources) { library.openedChannels() }.collectAsStateWithLifecycle(null)
    val subscriptions by remember(sources) { library.subscriptionDetails() }
        .collectAsStateWithLifecycle(null)
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    val recent = opened ?: return
    val known = subscriptions ?: return
    val words = query.trim()
    val others = remember(recent, known) {
        val shown = recent.map { it.id }.toSet()
        known.inOrder(ChannelOrder.LAST_WATCHED).map { it.channel }.filter { it.id !in shown }
    }
    val search = {
        focus.clearFocus()
        model.search(query, sources)
    }
    Column(Modifier.fillMaxSize().padding(padding).focusTarget()) {
        SearchField(query, { query = it }, "Find a channel", onSearch = search)
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            if (words.isEmpty()) {
                channels("Recently opened", recent, nest, openChannel)
                channels("Your subscriptions", others, nest, openChannel)
                if (recent.isEmpty() && others.isEmpty()) {
                    item { Note("Search for a channel by its name.") }
                }
                return@LazyColumn
            }
            val matching = (recent + others).filter { it.name.contains(words, ignoreCase = true) }
            channels("Channels you know", matching, nest, openChannel)
            if (state.query != words) {
                item(key = "search") {
                    ListItem(
                        { Text("Search ${sources.joinToString(" and ") { it.name }} for \"$words\"") },
                        Modifier.clickable(onClick = search),
                        leadingContent = { Icon(painterResource(R.drawable.ic_search), null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
                return@LazyColumn
            }
            if (state.loading) item(key = "loading") {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            }
            sources.forEach { source ->
                state.errors[source.name]?.let {
                    item(key = "error ${source.id}") {
                        Note("${source.name} could not be searched. $it", isError = true)
                    }
                }
                val found = state.found[source.name] ?: return@forEach
                channels("On ${source.name}", found, nest, openChannel)
                if (found.isEmpty()) item(key = "none ${source.id}") {
                    Note("Nothing found on ${source.name}.")
                }
            }
        }
    }
}

private fun LazyListScope.channels(
    title: String,
    channels: List<Channel>,
    nest: NestActions,
    openChannel: (Channel) -> Unit,
) {
    if (channels.isEmpty()) return
    item(key = title) {
        Text(
            title, Modifier.padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleMedium,
        )
    }
    // A channel can be in more than one part of the list.
    items(channels, key = { "$title ${it.id}" }) { channel ->
        ChannelRow(channel, { openChannel(channel) }) {
            if (channel.id in nest) {
                FilledTonalButton({ nest.change(channel, false) }) { Text("Added") }
            } else {
                Button({ nest.change(channel, true) }) { Text("Add") }
            }
        }
    }
}

@Composable
private fun Note(text: String, isError: Boolean = false) = Text(
    text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    color = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    },
)
