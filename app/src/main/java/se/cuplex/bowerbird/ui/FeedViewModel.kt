package se.cuplex.bowerbird.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.recommend.Recommendation
import se.cuplex.bowerbird.recommend.Recommender
import java.time.Duration
import java.time.Instant

internal enum class FeedKind { FOR_YOU, NEW_TO_YOU }

internal data class FeedState(
    val items: List<Recommendation>? = null,
    val refreshing: Boolean = false,
    val hasSubscriptions: Boolean = true,
    /** Channels whose new videos could not be fetched. */
    val failedChannels: Int = 0,
)

internal class FeedViewModel(
    private val library: Library,
    private val kind: FeedKind,
) : ViewModel() {
    private val _state = MutableStateFlow(FeedState())
    val state = _state.asStateFlow()

    private val recommender = Recommender()
    private val reported = HashSet<String>()
    private var job: Job? = null
    private var subscriptionCount: Int? = null

    init {
        load(maxAge = Duration.ofMinutes(30))
    }

    fun refresh() = load(maxAge = Duration.ofMinutes(5))

    private fun load(maxAge: Duration) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            // On a cold start, show what is stored while the network is busy.
            if (_state.value.items == null) rank().takeIf { it.isNotEmpty() }?.let(::show)
            val failed = library.refreshSubscriptions(maxAge)
            val items = rank()
            show(items)
            _state.update { it.copy(refreshing = false, failedChannels = failed.size) }
        }
    }

    /** Reloads when the user subscribes to something, even while a load is running. */
    fun subscriptionsChanged(count: Int) {
        val previous = subscriptionCount
        subscriptionCount = count
        _state.update { it.copy(hasSubscriptions = count > 0) }
        if (previous != null && count > previous) {
            val running = job
            viewModelScope.launch {
                running?.join()
                refresh()
            }
        }
    }

    private fun show(items: List<Recommendation>) {
        reported.clear()
        _state.update { it.copy(items = items) }
    }

    private suspend fun rank(): List<Recommendation> = withContext(Dispatchers.Default) {
        val candidates = library.candidates()
        val user = library.userState()
        when (kind) {
            FeedKind.FOR_YOU -> recommender.forYou(candidates, user, Instant.now(), 60)
            FeedKind.NEW_TO_YOU -> recommender.newToYou(candidates, user, Instant.now(), 40)
        }
    }

    /** Called when videos have been on screen for a moment. */
    fun seen(videoIds: List<String>) {
        val fresh = videoIds.filter(reported::add).toSet()
        val videos = _state.value.items.orEmpty().map { it.video }.filter { it.id in fresh }
        if (videos.isNotEmpty()) viewModelScope.launch { library.addImpressions(videos) }
    }

    fun react(video: Video, reaction: Reaction) {
        viewModelScope.launch { library.react(video, reaction) }
        remove { if (reaction == Reaction.LESS_FROM_CHANNEL) it.channelId == video.channelId else it.id == video.id }
    }

    fun remove(matches: (Video) -> Boolean) = _state.update { state ->
        state.copy(items = state.items?.filterNot { matches(it.video) })
    }
}
