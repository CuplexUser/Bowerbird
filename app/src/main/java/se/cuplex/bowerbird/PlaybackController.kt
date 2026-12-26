package se.cuplex.bowerbird

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.cuplex.bowerbird.rumble.Rumble
import se.cuplex.bowerbird.rumble.RumbleWebSession
import se.cuplex.bowerbird.youtube.YouTubeChat
import se.cuplex.bowerbird.youtube.YouTubeClient
import se.cuplex.bowerbird.youtube.YouTubePlayback

/** Milestone 0 test driver: resolves, plays and logs. Replaced by :core:player in milestone 1. */
@OptIn(UnstableApi::class)
class PlaybackController(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val youtube by lazy { YouTubePlayback(context) }
    val rumbleWeb by lazy { RumbleWebSession(context) }
    private val rumble by lazy { Rumble(context) { rumbleWeb } }
    private var controller: MediaController? = null
    private var chatJob: Job? = null

    val status = MutableStateFlow("Idle")
    val chat = MutableStateFlow<List<String>>(emptyList())

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                report("PLAYER ERROR ${error.errorCodeName}: ${error.cause ?: error.message}")
                Log.e(TAG, "player error", error)
            }

            override fun onPlaybackStateChanged(state: Int) {
                Log.i(TAG, "state=$state positionMs=${player.currentPosition}")
            }
        })
        scope.launch {
            while (true) {
                delay(10_000)
                if (player.mediaItemCount > 0) {
                    Log.i(
                        TAG,
                        "tick playing=${player.isPlaying} state=${player.playbackState} " +
                            "posS=${player.currentPosition / 1000} " +
                            "bufS=${player.totalBufferedDuration / 1000} " +
                            "video=${player.videoFormat?.height} audio=${player.audioFormat?.bitrate}",
                    )
                }
            }
        }
    }

    fun setVideoEnabled(enabled: Boolean) {
        Log.i(TAG, "videoEnabled=$enabled")
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled).build()
    }

    fun playYouTube(url: String, client: YouTubeClient) = run("YouTube $client") {
        val started = System.currentTimeMillis()
        val stream = withContext(Dispatchers.IO) { youtube.resolve(url, client) }
        report("${stream.description} | ${stream.title} | ${System.currentTimeMillis() - started} ms")
        start { player.setMediaSource(stream.source) }
        if (stream.isLive) {
            val id = Regex("(?:v=|live/|youtu\\.be/)([\\w-]{11})").find(url)!!.groupValues[1]
            collectChat("youtube") { sink ->
                YouTubeChat().messages(id).collect { sink("${it.author}: ${it.text}") }
            }
        }
    }

    fun playRumble(url: String?) = run("Rumble") {
        val video = rumble.resolve(url ?: rumble.firstLiveUrl())
        report("Rumble live=${video.isLive} via ${video.route} | ${video.title}")
        val http = DefaultHttpDataSource.Factory()
        val item = MediaItem.fromUri(video.streamUrl)
        start {
            player.setMediaSource(
                if (".m3u8" in video.streamUrl) {
                    HlsMediaSource.Factory(http).createMediaSource(item)
                } else {
                    DefaultMediaSourceFactory(http).createMediaSource(item)
                },
            )
        }
        collectChat("rumble") { sink ->
            rumble.chat(video.chatId).collect { sink("${it.author}: ${it.text}") }
        }
    }

    private fun start(setSource: () -> Unit) {
        setSource()
        player.prepare()
        player.play()
        if (controller == null) {
            // Connecting a controller starts the service, which owns the foreground notification.
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val future = MediaController.Builder(context, token).buildAsync()
            future.addListener({ controller = future.get() }, context.mainExecutor)
        }
    }

    private fun collectChat(name: String, block: suspend ((String) -> Unit) -> Unit) {
        chat.value = emptyList()
        chatJob = scope.launch {
            var count = 0
            try {
                block { line ->
                    count++
                    if (count <= 3 || count % 50 == 0) Log.i(TAG, "chat[$name] #$count received")
                    chat.value = (chat.value + line).takeLast(100)
                }
                Log.i(TAG, "chat[$name] ended after $count")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "chat[$name] failed after $count", e)
            }
        }
    }

    private fun run(name: String, block: suspend () -> Unit) {
        chatJob?.cancel()
        report("$name: resolving")
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                report("$name FAILED: $e")
                Log.e(TAG, "$name failed", e)
            }
        }
    }

    private fun report(message: String) {
        Log.i(TAG, message)
        status.value = message
    }

    private companion object {
        const val TAG = "BowerbirdSpike"
    }
}
