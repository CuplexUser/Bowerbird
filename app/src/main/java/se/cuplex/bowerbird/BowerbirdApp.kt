package se.cuplex.bowerbird

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.account.AccountSync
import se.cuplex.bowerbird.account.SyncWorker
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.player.PlayerController
import se.cuplex.bowerbird.player.PlayerOwner
import se.cuplex.bowerbird.player.WatchListener
import se.cuplex.bowerbird.source.OpenedVideo
import se.cuplex.bowerbird.source.VideoSource
import se.cuplex.bowerbird.youtube.YouTubeSource

/** Creates and connects the parts of the app. */
@OptIn(UnstableApi::class)
class BowerbirdApp : Application(), PlayerOwner {
    /** Keeps running when a screen closes, so that nothing the user did gets lost. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val sources: Map<String, VideoSource> by lazy {
        listOf(YouTubeSource(this)).associateBy { it.id }
    }
    val settings by lazy { Settings(this) }
    val library: Library by lazy { Library(this, sources) { account.lookUp(it) } }
    val account: AccountSync by lazy { AccountSync(this, library) }
    override val playerController by lazy {
        PlayerController(this, sources, WatchRecorder()) { onMobileData ->
            if (onMobileData) settings.mobileHeight.value else settings.wifiHeight.value
        }
    }

    override fun onCreate() {
        super.onCreate()
        scope.launch { library.prune() }
        SyncWorker.schedule(this)
    }

    fun videoIdFrom(text: String): String? = sources.values.firstNotNullOfOrNull { source ->
        source.videoIdFrom(text)
    }

    private inner class WatchRecorder : WatchListener {
        private var eventId: Long? = null
        private var starting: Job? = null
        private var saving = true

        override suspend fun resumePosition(video: Video): Long? = library.position(video.id)

        override fun onOpened(opened: OpenedVideo) {
            eventId = null
            saving = settings.saveHistory.value
            if (!saving) return
            starting = scope.launch {
                eventId = library.startWatching(opened.video)
                // A single video can't take over the suggestions.
                val subscribed = library.subscriptions.first().map { it.id }.toSet()
                library.saveDiscoveries(
                    opened.related.filter { it.channelId !in subscribed && !it.isShort }
                        .take(12).map { it.copy(foundThrough = opened.video.title) },
                )
            }
        }

        override fun onProgress(
            video: Video,
            watchedSeconds: Long,
            positionMs: Long,
            durationMs: Long?,
        ) {
            if (!saving) return
            val started = starting
            scope.launch {
                started?.join()
                if (started === starting) eventId?.let { library.setWatched(it, watchedSeconds) }
                if (durationMs != null) {
                    val nearEnd = positionMs > durationMs * 0.95 ||
                        durationMs - positionMs < 15_000
                    library.savePosition(
                        video.id, positionMs.takeUnless { nearEnd || positionMs < 5_000 },
                    )
                }
            }
        }
    }
}
