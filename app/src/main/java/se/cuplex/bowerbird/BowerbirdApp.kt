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
import se.cuplex.bowerbird.account.RumbleSync
import se.cuplex.bowerbird.account.SyncWorker
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.download.Downloads
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.player.PlayerController
import se.cuplex.bowerbird.player.PlayerOwner
import se.cuplex.bowerbird.player.WatchListener
import se.cuplex.bowerbird.rumble.RumbleAccount
import se.cuplex.bowerbird.rumble.RumbleSource
import se.cuplex.bowerbird.sharing.ErrorReport
import se.cuplex.bowerbird.sharing.Updates
import se.cuplex.bowerbird.source.OpenedVideo
import se.cuplex.bowerbird.source.VideoSource
import se.cuplex.bowerbird.youtube.YouTubeSource

/** Creates and connects the parts of the app. */
@OptIn(UnstableApi::class)
class BowerbirdApp : Application(), PlayerOwner {
    /** Keeps running when a screen closes, so that nothing the user did gets lost. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val rumbleAccount by lazy { RumbleAccount(this) }
    private val rumbleSource by lazy { RumbleSource(this, rumbleAccount) }
    val sources: Map<String, VideoSource> by lazy {
        listOf(YouTubeSource(this), rumbleSource).associateBy { it.id }
    }
    val settings by lazy { Settings(this) }
    val library: Library by lazy { Library(this, sources, ::isOn) { account.lookUp(it) } }
    val account: AccountSync by lazy { AccountSync(this, library) }
    val rumble by lazy { RumbleSync(this, rumbleAccount, rumbleSource, library) }
    internal val updates by lazy { Updates(this) }
    val downloads by lazy { Downloads(this) }
    override val playerController by lazy {
        PlayerController(this, sources, WatchRecorder(), downloads::open) { onMobileData ->
            if (onMobileData) settings.mobileHeight.value else settings.wifiHeight.value
        }
    }

    override fun onCreate() {
        super.onCreate()
        // The page that shows an error runs apart from the rest, so that it always works.
        if (ErrorReport.isErrorProcess(this)) return
        ErrorReport.watch(this)
        scope.launch {
            library.prune()
            downloads.resume()
        }
        SyncWorker.schedule(this)
    }

    private fun isOn(sourceId: String) = sourceId != rumbleSource.id || settings.rumble.value

    /** The sources that the user wants to see. */
    fun shownSources(rumbleOn: Boolean): List<VideoSource> =
        sources.values.filter { rumbleOn || it.id != rumbleSource.id }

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
                    // A stream would be over by the time it is suggested.
                    opened.related
                        .filter { it.channelId !in subscribed && !it.isShort && !it.isLive }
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
