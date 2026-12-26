package se.cuplex.bowerbird.youtube

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.YoutubeApiDecoder
import org.schabi.newpipe.extractor.services.youtube.sabr.YoutubeSabrInfo
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import se.cuplex.bowerbird.youtube.playback.LocalDomPoTokenProvider
import se.cuplex.bowerbird.youtube.playback.SabrDashMediaSource
import se.cuplex.bowerbird.youtube.playback.SabrSessionHelper
import se.cuplex.bowerbird.youtube.playback.WebViewJavaScriptDecoder

/** Which YouTube player API client supplies the streams. */
enum class YouTubeClient(internal val extractorName: String) {
    SABR("mweb"),
    VISION_OS("visionos"),
    TV("tv_samsung"),
}

class ResolvedStream(
    val source: MediaSource,
    val title: String,
    val isLive: Boolean,
    val description: String,
)

/** Turns YouTube URLs into Media3 sources. All calls block and need a background thread. */
@UnstableApi
class YouTubePlayback(context: Context) {
    private val appContext = context.applicationContext

    init {
        NewPipe.init(HttpDownloader)
        YoutubeApiDecoder.setLocalDecoder(WebViewJavaScriptDecoder(appContext))
        LocalDomPoTokenProvider.initialize(appContext)
        NewPipe.setYoutubePoTokenResolver(LocalDomPoTokenProvider::getPlayerPoToken)
    }

    @Synchronized
    fun resolve(url: String, client: YouTubeClient, maxHeight: Int = 1080): ResolvedStream {
        NewPipe.setYoutubePlayerClient(client.extractorName)
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        val item = MediaItem.Builder().setMediaId(url).setMediaMetadata(
            MediaMetadata.Builder().setTitle(info.name).setArtist(info.uploaderName).build(),
        )
        if (info.streamType == StreamType.LIVE_STREAM && !info.hlsUrl.isNullOrEmpty()) {
            val source = HlsMediaSource.Factory(DefaultHttpDataSource.Factory())
                .createMediaSource(item.setUri(info.hlsUrl).build())
            return ResolvedStream(source, info.name, true, "HLS live")
        }

        val videos = info.videoOnlyStreams.filter { it.height in 1..maxHeight }
        val best = videos.maxWithOrNull(compareBy({ it.height }, { it.fps }, { it.bitrate }))
        if (best != null && best.deliveryMethod == DeliveryMethod.SABR) {
            val sabr = best.deliveryMethodInfo as YoutubeSabrInfo
            val spec = SabrSessionHelper.createSourceSpec(info.id, best.itag, sabr)
            val source = SabrDashMediaSource(
                appContext, item.setUri("sabr://${info.id}").build(), spec, 0,
            )
            return ResolvedStream(source, info.name, false, "SABR ${best.height}p ${best.codec}")
        }

        val audio = info.audioStreams.maxByOrNull { it.averageBitrate }
        if (best != null && audio != null) {
            Log.i(TAG, "tail probe=${tailStatus(audio)}")
            val source = MergingMediaSource(
                progressive(best, item.setUri(best.content).build()),
                progressive(audio, MediaItem.fromUri(audio.content)),
            )
            return ResolvedStream(source, info.name, false, "Direct ${best.height}p ${best.codec}")
        }
        val muxed = info.videoStreams.maxByOrNull { it.height }
            ?: error("YouTube returned no playable streams")
        return ResolvedStream(
            progressive(muxed, item.setUri(muxed.content).build()),
            info.name, false, "Muxed ${muxed.height}p",
        )
    }

    /** Stream URLs are tied to the client that requested them, including its headers. */
    private fun progressive(stream: Stream, item: MediaItem): MediaSource =
        ProgressiveMediaSource.Factory(
            DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(stream.requestHeaders.orEmpty()),
        ).createMediaSource(item)

    /**
     * YouTube can serve the first minute of a URL and then answer 403. Reading a few bytes near
     * the end tells whether the URL can be trusted for the whole video.
     */
    private fun tailStatus(stream: Stream): String {
        val length = Regex("[?&]clen=(\\d+)").find(stream.content)?.groupValues?.get(1)
            ?.toLongOrNull() ?: return "unknown length"
        val request = okhttp3.Request.Builder().url(stream.content)
        stream.requestHeaders.orEmpty().forEach { (name, value) -> request.header(name, value) }
        request.header("Range", "bytes=${(length - 200).coerceAtLeast(0)}-${length - 1}")
        return HttpDownloader.client.newCall(request.build()).execute().use { "HTTP ${it.code}" }
    }

    private companion object {
        const val TAG = "YouTubePlayback"
    }
}
