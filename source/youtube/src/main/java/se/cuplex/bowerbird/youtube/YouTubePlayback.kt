package se.cuplex.bowerbird.youtube

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.YoutubeApiDecoder
import org.schabi.newpipe.extractor.services.youtube.sabr.YoutubeSabrInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.source.OpenedVideo
import se.cuplex.bowerbird.source.qualityOf
import se.cuplex.bowerbird.youtube.playback.LocalDomPoTokenProvider
import se.cuplex.bowerbird.youtube.playback.SabrDashMediaSource
import se.cuplex.bowerbird.youtube.playback.SabrSessionHelper
import se.cuplex.bowerbird.youtube.playback.WebViewJavaScriptDecoder

/** Which YouTube player API client supplies the streams, in the order they are tried. */
internal enum class YouTubeClient(val extractorName: String) {
    SABR("mweb"),
    DIRECT("visionos");

    companion object {
        /**
         * Files start with the other one. With SABR, the server decides when to send more, which
         * suits a player but takes several times as long for a whole video.
         */
        fun order(forFile: Boolean) = if (forFile) entries.reversed() else entries
    }
}

/** Loads a video and turns its streams into a Media3 source. Blocks. */
@UnstableApi
internal class YouTubePlayback(context: Context, private val catalog: YouTubeCatalog) {
    private val appContext = context.applicationContext

    init {
        YoutubeApiDecoder.setLocalDecoder(WebViewJavaScriptDecoder(appContext))
        LocalDomPoTokenProvider.initialize(appContext)
        NewPipe.setYoutubePoTokenResolver(LocalDomPoTokenProvider::getPlayerPoToken)
    }

    /** Synchronized because the extractor keeps the chosen client in a global variable. */
    @Synchronized
    fun open(
        videoId: String,
        client: YouTubeClient,
        maxHeight: Int,
        forFile: Boolean,
    ): OpenedVideo {
        NewPipe.setYoutubePlayerClient(client.extractorName)
        val info = StreamInfo.getInfo(
            ServiceList.YouTube, "${YouTubeCatalog.BASE}/watch?v=$videoId",
        )
        val channelId = "yt:" + info.uploaderUrl.substringAfterLast('/')
        val channel = Channel(
            channelId, info.uploaderName, info.uploaderAvatarUrl.orNull(),
            info.uploaderSubscriberCount.takeIf { it >= 0 },
        )
        val video = Video(
            id = "yt:$videoId",
            channelId = channelId,
            channelName = info.uploaderName,
            title = info.name,
            publishedAt = info.uploadDate?.offsetDateTime()?.toInstant(),
            durationSeconds = info.duration.takeIf { it > 0 },
            tags = info.tags.orEmpty(),
            category = info.category.orNull(),
            viewCount = info.viewCount.takeIf { it >= 0 },
            isLive = info.streamType == StreamType.LIVE_STREAM,
            thumbnailUrl = YouTubeCatalog.thumbnail(videoId),
        )
        val (media, label) = media(info, video, maxHeight, forFile)
        return OpenedVideo(
            video, channel, info.description?.content.orEmpty(),
            info.relatedItems.orEmpty().mapNotNull { catalog.video(it) }, media, label,
            info.likeCount.takeIf { it >= 0 },
            qualities = if (media is HlsMediaSource) {
                emptyList()
            } else {
                info.videoOnlyStreams.filter { it.height > 0 }.map { it.lines }.distinct()
                    .sortedDescending()
            },
        )
    }

    private fun media(
        info: StreamInfo,
        video: Video,
        maxHeight: Int,
        forFile: Boolean,
    ): Pair<MediaSource, String> {
        val item = MediaItem.Builder().setMediaId(video.id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(video.title).setArtist(video.channelName)
                .setArtworkUri(android.net.Uri.parse(video.thumbnailUrl)).build(),
        )
        if (video.isLive && !info.hlsUrl.isNullOrEmpty()) {
            return HlsMediaSource.Factory(DefaultHttpDataSource.Factory())
                .createMediaSource(item.setUri(info.hlsUrl).build()) to "HLS"
        }
        val best = info.videoOnlyStreams.filter { it.height > 0 && it.lines <= maxHeight }
            .suitable(forFile) { it.codec.orEmpty().startsWith("avc1") }
            .maxWithOrNull(compareBy({ it.height }, { it.fps }, { it.bitrate }))
        if (best != null && best.deliveryMethod == DeliveryMethod.SABR) {
            val sabr = best.deliveryMethodInfo as YoutubeSabrInfo
            val spec = SabrSessionHelper.createSourceSpec(info.id, best.itag, sabr, forFile)
            return SabrDashMediaSource(
                appContext, item.setUri("sabr://${info.id}").build(), spec, 0,
            ) to "SABR ${best.lines}p"
        }
        val audio = info.audioStreams.suitable(forFile) { it.codec.orEmpty().startsWith("mp4a") }
            .maxWithOrNull(
                // Translated tracks have the same bitrate. The last one evens out the volume.
                compareBy({ it.isOriginal }, { !it.isDrc }, { it.averageBitrate }),
            )
        if (best != null && audio != null) {
            return MergingMediaSource(
                progressive(best, item.setUri(best.content).build()),
                progressive(audio, MediaItem.fromUri(audio.content)),
            ) to "Direct ${best.lines}p"
        }
        val muxed = info.videoStreams.maxByOrNull { it.height }
            ?: error("YouTube returned no playable streams")
        return progressive(muxed, item.setUri(muxed.content).build()) to "Direct ${muxed.height}p"
    }

    private val VideoStream.lines: Int get() = qualityOf(width, height)

    /** Most videos have only one language, and then the track has no name. */
    private val AudioStream.isOriginal: Boolean
        get() = audioTrackName?.contains("original", ignoreCase = true) ?: true

    /** The streams that belong in a file, or all of them if there are none. */
    private fun <T> List<T>.suitable(forFile: Boolean, fits: (T) -> Boolean): List<T> =
        if (forFile) filter(fits).ifEmpty { this } else this

    private fun progressive(stream: Stream, item: MediaItem): MediaSource {
        // Stream URLs only work with the headers of the client that requested them.
        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.requestHeaders.orEmpty())
        val length = Regex("[?&]clen=(\\d+)").find(stream.content)?.groupValues?.get(1)?.toLong()
        val factory = if (length == null) {
            http
        } else {
            DataSource.Factory { RangedDataSource(http.createDataSource(), length) }
        }
        return ProgressiveMediaSource.Factory(factory).createMediaSource(item)
    }
}
