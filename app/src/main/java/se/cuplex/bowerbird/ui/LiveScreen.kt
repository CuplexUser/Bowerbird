package se.cuplex.bowerbird.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.LargeVideos
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.source.Paged
import se.cuplex.bowerbird.source.VideoSource
import java.time.Duration
import java.time.Instant

internal data class LiveState(
    /** Popular streams by source ID. */
    val popular: Map<String, List<Video>> = emptyMap(),
    val loading: Boolean = false,
    /** What went wrong, by the name of the site. */
    val errors: Map<String, String> = emptyMap(),
)

internal class LiveViewModel(private val library: Library) : ViewModel() {
    private val _state = MutableStateFlow(LiveState())
    val state = _state.asStateFlow()
    private val next = HashMap<String, suspend () -> Paged<Video>>()
    private var job: Job? = null
    private var loadedAt: Instant? = null
    private var loadedSources = emptyList<String>()

    /** Loads the lists when they are missing or old. Streams come and go quickly. */
    fun open(sources: List<VideoSource>) {
        val fresh = loadedAt?.let { it > Instant.now().minus(Duration.ofMinutes(3)) } == true
        if (!fresh || sources.map { it.id } != loadedSources) refresh(sources)
    }

    fun refresh(sources: List<VideoSource>) {
        job?.cancel()
        loadedAt = Instant.now()
        loadedSources = sources.map { it.id }
        next.clear()
        _state.update { old ->
            old.copy(popular = old.popular.filterKeys { it in loadedSources }, errors = emptyMap())
        }
        load {
            // Whether a subscribed channel is live is looked up together with its new videos.
            launch { library.refreshSubscriptions(Duration.ofMinutes(5)) }
            sources.map { source ->
                async { load(source, append = false) { source.liveNow() } }
            }.awaitAll()
        }
    }

    fun loadMore(sources: List<VideoSource>) {
        if (job?.isActive == true || next.isEmpty()) return
        load {
            sources.mapNotNull { source ->
                val more = next.remove(source.id) ?: return@mapNotNull null
                async { load(source, append = true, more) }
            }.awaitAll()
        }
    }

    private fun load(block: suspend CoroutineScope.() -> Unit) {
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            coroutineScope(block)
            _state.update { it.copy(loading = false) }
        }
    }

    private suspend fun load(
        source: VideoSource,
        append: Boolean,
        page: suspend () -> Paged<Video>,
    ) = try {
        val streams = page()
        streams.more?.let { next[source.id] = it } ?: next.remove(source.id)
        library.saveVideos(streams.items)
        _state.update { state ->
            val before = if (append) state.popular[source.id].orEmpty() else emptyList()
            state.copy(
                popular = state.popular +
                    (source.id to (before + streams.items).distinctBy(Video::id)),
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _state.update { it.copy(errors = it.errors + (source.name to errorText(e))) }
    }
}

/** Takes turns between the lists, so that no site is far down. */
internal fun <T> alternate(lists: List<List<T>>): List<T> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { index ->
        lists.mapNotNull { it.getOrNull(index) }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveScreen(
    model: LiveViewModel,
    library: Library,
    sources: List<VideoSource>,
    actions: VideoActions,
    padding: PaddingValues,
    /** False while the user swipes to or from it. */
    isOpen: Boolean,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val subscribed by remember { library.liveSubscriptions() }
        .collectAsStateWithLifecycle(emptyList())
    val blocked by remember { library.blocked }.collectAsStateWithLifecycle(emptySet())
    var onlyFrom by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(sources, isOpen) { if (isOpen) model.open(sources) }
    val chosen = onlyFrom.takeIf { id -> sources.any { it.id == id } }
    val mine = subscribed.filter { video ->
        chosen == null || video.id.startsWith("$chosen:")
    }
    val popular = remember(state.popular, chosen, blocked, mine) {
        val shown = mine.map { it.id }.toSet()
        alternate(state.popular.filterKeys { chosen == null || it == chosen }.values.toList())
            .filter { it.id !in shown && it.channelId !in blocked }
    }
    val grid = rememberLazyGridState()
    val large = LocalLook.current.largeVideos != LargeVideos.NOWHERE
    LoadMore(grid) { model.loadMore(sources) }
    PullToRefreshBox(
        state.loading && popular.isEmpty(), { model.refresh(sources) },
        Modifier.fillMaxSize().padding(padding),
    ) {
        if (popular.isEmpty() && mine.isEmpty() && !state.loading && isOpen) {
            Message(
                "No live streams",
                state.errors.values.firstOrNull() ?: "Pull down to look again.",
                action = "Try again", onAction = { model.refresh(sources) },
            )
            return@PullToRefreshBox
        }
        LazyVerticalGrid(
            videoColumns(large), Modifier.fillMaxSize(), grid,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (sources.size > 1) {
                wide("sites") { SourceChips(sources, chosen, "All") { onlyFrom = it } }
            }
            state.errors.forEach { (site, problem) ->
                wide("error $site") {
                    Text(
                        "$site could not be loaded. $problem",
                        Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (mine.isNotEmpty()) {
                wide("mine") { SectionTitle("From your channels") }
                streams(mine, large, actions)
            }
            if (popular.isNotEmpty()) {
                wide("popular") { SectionTitle("Popular right now") }
                streams(popular, large, actions)
            }
            loadingMore(state.loading && popular.isNotEmpty())
        }
    }
}

private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) =
    item(key, span = { GridItemSpan(maxLineSpan) }) { content() }

private fun LazyGridScope.streams(videos: List<Video>, large: Boolean, actions: VideoActions) =
    items(videos, key = { it.id }) { video ->
        VideoItem(
            video, large, onClick = { actions.play(video) },
            onMenu = { actions.menu(MenuTarget(video)) },
        )
    }

@Composable
internal fun SectionTitle(text: String) = Text(
    text, Modifier.padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 12.dp),
    style = MaterialTheme.typography.titleLarge,
)

/** Lets the user choose a site. [all] is the label for every site together, if that is possible. */
@Composable
internal fun SourceChips(
    sources: List<VideoSource>,
    chosen: String?,
    all: String?,
    onChoose: (String?) -> Unit,
) = Row(
    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (all != null) FilterChip(chosen == null, { onChoose(null) }, { Text(all) })
    sources.forEach { source ->
        FilterChip(chosen == source.id, { onChoose(source.id) }, { Text(source.name) })
    }
}
