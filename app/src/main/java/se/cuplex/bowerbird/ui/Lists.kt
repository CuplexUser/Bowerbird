package se.cuplex.bowerbird.ui

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.rumble.RumbleCheckException
import se.cuplex.bowerbird.source.Paged
import se.cuplex.bowerbird.source.SearchResult
import se.cuplex.bowerbird.source.Upcoming
import se.cuplex.bowerbird.source.VideoSource

@Composable
internal fun Loading(modifier: Modifier = Modifier) =
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }

/** Asks for more when the user gets close to the end. */
@Composable
internal fun LoadMore(grid: LazyGridState, load: () -> Unit) = LaunchedEffect(grid) {
    snapshotFlow {
        val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        val total = grid.layoutInfo.totalItemsCount
        if (total > 0 && last >= total - 6) total else 0
    }.collect { if (it > 0) load() }
}

internal fun LazyGridScope.loadingMore(loading: Boolean) {
    if (!loading) return
    item(span = { GridItemSpan(maxLineSpan) }) {
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

internal fun errorText(error: Exception): String = when (error) {
    is java.net.UnknownHostException, is java.net.ConnectException ->
        "There is no internet connection."
    is java.net.SocketTimeoutException -> "The site took too long to answer."
    else -> error.message?.takeIf(String::isNotBlank) ?: "The site sent an unexpected answer."
}

internal data class ChannelState(
    val channel: Channel? = null,
    val videos: List<Video> = emptyList(),
    val upcoming: List<Upcoming> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

internal class ChannelViewModel(
    private val id: String,
    private val source: VideoSource,
    private val library: Library,
    /** Whether to remember that the page was opened. */
    private val remember: () -> Boolean,
) : ViewModel() {
    private val _state = MutableStateFlow(ChannelState())
    val state = _state.asStateFlow()
    private var next: (suspend () -> Paged<Video>)? = null
    private var job: Job? = null

    init {
        load()
    }

    fun load() = run {
        val page = source.channel(id)
        _state.update { it.copy(channel = page.channel) }
        library.channelOpened(page.channel, remember())
        add(page.uploads)
        viewModelScope.launch { loadUpcoming() }
    }

    private suspend fun loadUpcoming() {
        val planned = try {
            source.upcoming(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Bowerbird", "no upcoming streams for $id", e)
            return // The page is complete enough without.
        }
        _state.update { it.copy(upcoming = planned) }
    }

    fun loadMore() {
        val more = next ?: return
        run { add(more()) }
    }

    private suspend fun add(page: Paged<Video>) {
        next = page.more
        library.saveVideos(page.items)
        _state.update { it.copy(videos = (it.videos + page.items).distinctBy(Video::id)) }
    }

    private fun run(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                next = null
                _state.update { it.copy(error = errorText(e)) }
            }
            _state.update { it.copy(loading = false) }
        }
    }
}

internal class HistoryViewModel(private val library: Library) : ViewModel() {
    /** Watched videos, most recent first, each once. */
    val videos = library.history.map { events ->
        events.filter { it.reaction == Reaction.NONE }.map { it.video }.distinctBy { it.id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun remove(video: Video) {
        viewModelScope.launch { library.removeFromHistory(video.id) }
    }

    fun clear() {
        viewModelScope.launch { library.clearHistory() }
    }
}

internal data class SearchState(
    val query: String = "",
    val suggestions: List<String> = emptyList(),
    /** Null until something was searched for. */
    val results: List<SearchResult>? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** Whether the user can solve the error on the site's own page. */
    val needsCheck: Boolean = false,
)

internal class SearchViewModel(
    first: VideoSource,
    private val library: Library,
) : ViewModel() {
    private val _source = MutableStateFlow(first)

    /** The site that is searched. */
    val source = _source.asStateFlow()
    private val _state = MutableStateFlow(SearchState())
    val state = _state.asStateFlow()
    private var next: (suspend () -> Paged<SearchResult>)? = null
    private var searchJob: Job? = null
    private var suggestJob: Job? = null

    fun type(text: String) {
        _state.update { it.copy(query = text) }
        suggestJob?.cancel()
        suggestJob = viewModelScope.launch {
            kotlinx.coroutines.delay(250)
            val found = try {
                if (text.isBlank()) emptyList() else source.value.suggestions(text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList() // Suggestions are a convenience, so searching still works.
            }
            _state.update { it.copy(suggestions = found) }
        }
    }

    fun search(text: String) {
        if (text.isBlank()) return
        suggestJob?.cancel()
        searchJob?.cancel()
        next = null
        _state.value = SearchState(query = text, results = emptyList())
        val site = source.value
        load { site.search(text) }
    }

    fun choose(source: VideoSource) {
        if (source.id == _source.value.id) return
        _source.value = source
        val hadResults = _state.value.results != null
        _state.update { it.copy(suggestions = emptyList()) }
        if (hadResults) search(_state.value.query)
    }

    fun loadMore() {
        val more = next ?: return
        if (searchJob?.isActive != true) load(more)
    }

    private fun load(block: suspend () -> Paged<SearchResult>) {
        searchJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, needsCheck = false) }
            try {
                val page = block()
                next = page.more
                library.saveVideos(
                    page.items.filterIsInstance<SearchResult.OfVideo>().map { it.video },
                )
                _state.update {
                    it.copy(results = (it.results.orEmpty() + page.items).distinctBy(::keyOf))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                next = null
                _state.update {
                    it.copy(error = errorText(e), needsCheck = e is RumbleCheckException)
                }
            }
            _state.update { it.copy(loading = false) }
        }
    }
}

internal fun keyOf(result: SearchResult): String = when (result) {
    is SearchResult.OfChannel -> result.channel.id
    is SearchResult.OfVideo -> result.video.id
}
