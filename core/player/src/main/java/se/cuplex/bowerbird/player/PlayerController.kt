package se.cuplex.bowerbird.player

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.sourceOf
import se.cuplex.bowerbird.source.OpenedVideo
import se.cuplex.bowerbird.source.VideoSource
import java.io.Closeable

data class NowPlaying(
    val video: Video,
    /** Null until the video has loaded. */
    val opened: OpenedVideo? = null,
    val error: String? = null,
)

/** Videos that play one after another, and which one it is now. */
data class Queue(val name: String, val videos: List<Video>, val index: Int) {
    val next: Video? get() = videos.getOrNull(index + 1)
    val previous: Video? get() = videos.getOrNull(index - 1)
}

/** Hears what is being watched, to keep the history. Called on the main thread. */
interface WatchListener {
    suspend fun resumePosition(video: Video): Long?
    fun onOpened(opened: OpenedVideo)
    fun onProgress(video: Video, watchedSeconds: Long, positionMs: Long, durationMs: Long?)
}

private class Found(val opened: OpenedVideo, val isFile: Boolean)

/** The next video in a queue, which is opened while the one before it still plays. */
private class Ahead(val videoId: String, val maxHeight: Int) {
    private val since = SystemClock.elapsedRealtime()
    lateinit var opening: Deferred<Found?>
    var found: Found? = null

    /** The addresses in an opened video don't work forever. */
    val isFresh get() = SystemClock.elapsedRealtime() - since < 5 * 60_000L

    fun discard() {
        opening.cancel()
        (found?.opened?.media as? Closeable)?.close()
    }
}

/** The app's single player. It lives as long as the process, so screens can come and go. */
@UnstableApi
class PlayerController(
    private val context: Context,
    private val sources: Map<String, VideoSource>,
    private val listener: WatchListener,
    /** The video from a file on the phone, or null when it has to be streamed. */
    private val openSaved: suspend (Video) -> OpenedVideo?,
    /** The largest picture height to load, given whether the phone is on mobile data. */
    private val maxHeight: (onMobileData: Boolean) -> Int,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<NowPlaying?>(null)
    val state: StateFlow<NowPlaying?> = _state.asStateFlow()
    private val _queue = MutableStateFlow<Queue?>(null)
    val queue: StateFlow<Queue?> = _queue.asStateFlow()
    private var failedInARow = 0

    /** Where to go when a video in the queue can't be played: 1 for on, -1 for back. */
    private var direction = 1
    private val awake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Bowerbird:next").apply { setReferenceCounted(false) }

    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    private val _quality = MutableStateFlow<Int?>(null)

    /** The picture size chosen for this video and the rest of its queue. Null for the settings. */
    val quality: StateFlow<Int?> = _quality.asStateFlow()

    private var visible = false
    private var height = Int.MAX_VALUE
    private var hiding: Job? = null
    private var controller: ListenableFuture<MediaController>? = null
    private var loading: Job? = null
    private var ahead: Ahead? = null
    private var attempt = 0
    private var refreshed = false
    private var isFile = false

    /** Set when the file on the phone turned out to be unusable. */
    private var skipFile = false
    private var watchedMsAtLoad = 0L
    private var watchedMs = 0L

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .build()

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = recover(error)

            override fun onIsPlayingChanged(isPlaying: Boolean) = report()

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    report()
                    skip(1)
                }
            }
        })
        scope.launch {
            var ticks = 0
            while (true) {
                delay(TICK_MS)
                if (!player.isPlaying) continue
                watchedMs += TICK_MS
                if (++ticks % 10 == 0) report()
                openAhead()
            }
        }
    }

    fun play(video: Video) {
        _queue.value = null
        start(video)
    }

    /** Plays [videos] from the one at [index] to the end. */
    fun playAll(name: String, videos: List<Video>, index: Int) {
        _queue.value = Queue(name, videos, index)
        direction = 1
        failedInARow = 0
        start(videos[index])
    }

    /** Goes to another video in the queue. Returns false if there is none. */
    fun skip(step: Int): Boolean {
        val queue = _queue.value ?: return false
        val video = queue.videos.getOrNull(queue.index + step) ?: return false
        // With the screen off, the phone may fall asleep before the next video has loaded.
        awake.acquire(LOADING_MS)
        direction = step
        _queue.value = queue.copy(index = queue.index + step)
        change(video, keepSession = true)
        return true
    }

    private fun start(video: Video) {
        val current = _state.value
        if (current?.video?.id == video.id && current.error == null) {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
            return
        }
        _quality.value = null
        change(video, keepSession = false)
    }

    private fun change(video: Video, keepSession: Boolean) {
        report()
        watchedMs = 0
        attempt = 0
        refreshed = false
        skipFile = false
        load(video, startMs = null, keepSession)
    }

    fun retry() {
        val video = _state.value?.video ?: return
        attempt = 0
        refreshed = false
        load(video, player.currentPosition.takeIf { it > 0 })
    }

    /** Stops playback and closes the player. */
    fun close() {
        report()
        loading?.cancel()
        ahead?.discard()
        ahead = null
        _queue.value = null
        _quality.value = null
        _state.value = null
        player.stop()
        player.clearMediaItems()
        controller?.let(MediaController::releaseFuture)
        controller = null
    }

    /** Whether anything of the app that shows the picture is on the screen. */
    fun setVisible(visible: Boolean) {
        this.visible = visible
        choosePicture()
    }

    /** Leaves the picture out, also while the app is open. */
    fun setListening(on: Boolean) {
        _listening.value = on
        choosePicture()
    }

    /** Goes on at the same place with another picture size. */
    fun setQuality(quality: Int) {
        val current = _state.value ?: return
        val opened = current.opened ?: return
        _quality.value = quality
        if (opened.media is HlsMediaSource) {
            height = quality
            choosePicture()
        } else {
            load(
                current.video, player.currentPosition, keepSession = true,
                play = player.playWhenReady,
            )
        }
    }

    /** Without anyone watching, the picture isn't loaded or decoded, which saves data and battery. */
    private fun choosePicture() {
        hiding?.cancel()
        val wanted = visible && !_listening.value
        // These streams can have the sound inside the picture's files, so the smallest has to do.
        // Only what is chosen while the picture is still on counts, so that goes first.
        val inOneFile = _state.value?.opened?.media is HlsMediaSource
        if (wanted || !inOneFile) {
            setPicture(on = wanted, height)
        } else {
            setPicture(on = true, 1)
            hiding = scope.launch {
                // In the middle of loading, a change would make it start over.
                do delay(SWITCH_MS) while (player.playbackState != Player.STATE_READY)
                setPicture(on = false, 1)
            }
        }
    }

    /** When everything is larger than [maxHeight], the player takes the smallest. */
    private fun setPicture(on: Boolean, maxHeight: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, maxHeight)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build()
    }

    /**
     * With [keepSession], the old video stays until the new one is there. Without any video, the
     * notification would go away, and Android doesn't let it come back from the background.
     */
    private fun load(
        video: Video,
        startMs: Long?,
        keepSession: Boolean = false,
        play: Boolean = true,
    ) {
        loading?.cancel()
        if (keepSession) {
            player.pause()
        } else {
            player.stop()
            player.clearMediaItems()
        }
        _state.value = NowPlaying(video)
        watchedMsAtLoad = watchedMs
        val source = sources.getValue(sourceOf(video.id))
        val maxHeight = wantedHeight()
        height = maxHeight
        var early = takeAhead(video, maxHeight).takeIf { startMs == null }
        loading = scope.launch {
            var failure: Exception? = null
            isFile = false
            while (true) {
                val found = try {
                    val ready = early?.opening?.await()
                    early = null
                    ready ?: find(video, attempt, maxHeight, !skipFile)
                } catch (e: CancellationException) {
                    early?.discard()
                    throw e
                } catch (e: Exception) {
                    // Interrupted for another video, whose attempts are being counted now.
                    ensureActive()
                    Log.w(TAG, "attempt $attempt failed for ${video.id}", e)
                    failure = e
                    attempt++
                    continue
                }
                if (found == null) {
                    fail(failure)
                    // One video that is gone shouldn't end the music, but without a network or
                    // when a site refuses everything, going on would only lose the place.
                    if (isOnline() && ++failedInARow <= 2) skip(direction)
                    return@launch
                }
                val opened = found.opened
                isFile = found.isFile
                val start = startMs ?: listener.resumePosition(video)
                Log.i(TAG, "playing ${video.id} with ${opened.streamLabel} from ${start ?: 0} ms")
                _state.value = NowPlaying(opened.video, opened)
                // Live streams bring all sizes in one, so the player has to know the limit too.
                choosePicture()
                if (startMs == null) listener.onOpened(opened)
                if (opened.video.isLive || start == null) {
                    player.setMediaSource(opened.media)
                } else {
                    player.setMediaSource(opened.media, start)
                }
                player.prepare()
                player.playWhenReady = play
                failedInARow = 0
                connectService()
                if (isFile && isOnline()) addRelated(source, opened)
                return@launch
            }
        }
    }

    private suspend fun find(video: Video, attempt: Int, maxHeight: Int, useFile: Boolean): Found? {
        if (useFile) openSaved(video)?.let { return Found(it, isFile = true) }
        return sources.getValue(sourceOf(video.id)).open(video.id, attempt, maxHeight)
            ?.let { Found(it, isFile = false) }
    }

    /**
     * Opens the next video in the queue shortly before its turn. That can take ten seconds, which
     * would otherwise be a silence between the two.
     */
    private fun openAhead() {
        val next = _queue.value?.next ?: return
        val duration = player.duration
        if (duration == C.TIME_UNSET || player.isCurrentMediaItemLive) return
        if (duration - player.currentPosition > AHEAD_MS) return
        val maxHeight = wantedHeight()
        ahead?.let {
            if (it.videoId == next.id && it.maxHeight == maxHeight && it.isFresh) return
            it.discard()
        }
        val new = Ahead(next.id, maxHeight)
        ahead = new
        new.opening = scope.async {
            try {
                find(next, attempt = 0, maxHeight, useFile = true).also { new.found = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "could not open ${next.id} ahead", e)
                null // It gets all its attempts when it is its turn.
            }
        }
    }

    /** Whatever was opened ahead is either for [video] or no longer of use. */
    private fun takeAhead(video: Video, maxHeight: Int): Ahead? {
        val taken = ahead ?: return null
        ahead = null
        if (taken.videoId == video.id && taken.maxHeight == maxHeight && taken.isFresh) return taken
        taken.discard()
        return null
    }

    private fun wantedHeight() = _quality.value ?: maxHeight(isOnMobileData())

    /** A file doesn't know what goes with it, so that comes later. */
    private suspend fun addRelated(source: VideoSource, opened: OpenedVideo) {
        val related = try {
            source.related(opened.video.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return // The video plays without.
        }
        _state.update { if (it?.opened === opened) it.copy(opened = opened.with(related)) else it }
    }

    private fun isOnline() =
        context.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    private fun isOnMobileData(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        // With a VPN, this includes the network that the VPN runs on.
        return manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
    }

    /** Streams can expire or be refused halfway, so continue with the next playback method. */
    private fun recover(error: PlaybackException) {
        Log.w(TAG, "player error ${error.errorCodeName}", error)
        val current = _state.value ?: return
        if (isFile) {
            skipFile = true
            load(current.video, player.currentPosition)
        } else if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition()
            player.prepare()
        } else if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) {
            fail(error)
        } else {
            val refused = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
            if (watchedMs - watchedMsAtLoad > WORKED_FOR_MS) {
                // A method that worked for a while is worth another try.
                attempt = 0
                refreshed = false
            } else if (refused && !refreshed) {
                // YouTube now and then refuses addresses it just gave out. New ones mostly work.
                refreshed = true
            } else {
                attempt++
                refreshed = false
            }
            load(current.video, player.currentPosition)
        }
    }

    private fun fail(cause: Exception?) {
        val message = cause?.message?.takeIf(String::isNotBlank)
            ?: "The video could not be played."
        _state.update { it?.copy(error = message) }
    }

    private fun report() {
        val video = _state.value?.takeIf { it.opened != null }?.video ?: return
        if (watchedMs == 0L) return
        val finished = player.playbackState == Player.STATE_ENDED
        val duration = player.duration.takeIf { it != C.TIME_UNSET && !video.isLive }
        listener.onProgress(
            video, watchedMs / 1000,
            if (finished && duration != null) duration else player.currentPosition, duration,
        )
    }

    /** Connecting a controller starts the service, which shows the media notification. */
    private fun connectService() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        controller = MediaController.Builder(context, token).buildAsync()
    }

    private companion object {
        const val TAG = "BowerbirdPlayer"
        const val LOADING_MS = 60_000L
        const val TICK_MS = 1_000L
        const val AHEAD_MS = 60_000L
        const val SWITCH_MS = 1_500L
        const val WORKED_FOR_MS = 30_000L
    }
}
