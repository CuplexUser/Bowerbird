package se.cuplex.bowerbird.download

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExoPlayerAssetLoader
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Loads all of [media] and writes it to an MP4 [file]. Picture and sound are copied as they are, so
 * this is as fast as the network. It works with everything the player can play, which saves having
 * a second way to load each kind of stream.
 */
@OptIn(UnstableApi::class)
internal suspend fun writeVideo(
    context: Context,
    media: MediaSource,
    file: File,
    onProgress: suspend (percent: Int) -> Unit,
) = withContext(Dispatchers.Main) {
    val done = CompletableDeferred<Unit>()
    val transformer = Transformer.Builder(context)
        .setAssetLoaderFactory(
            ExoPlayerAssetLoader.Factory(
                context, DefaultDecoderFactory(context), Clock.DEFAULT, Always(media),
            ),
        )
        .setMuxerFactory(InAppMp4Muxer.Factory())
        // Waiting for the network is normal here. The sources know when to give up.
        .setMaxDelayBetweenMuxerSamplesMs(C.TIME_UNSET)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                done.complete(Unit)
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException,
            ) {
                done.completeExceptionally(exportException)
            }
        }).build()
    transformer.start(EditedMediaItem.Builder(media.mediaItem).build(), file.path)
    try {
        val holder = ProgressHolder()
        while (withTimeoutOrNull(500) { done.await() } == null) {
            if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                onProgress(holder.progress)
            }
        }
    } finally {
        if (!done.isCompleted) transformer.cancel()
    }
}

/** Gives out a source that exists already. */
@OptIn(UnstableApi::class)
private class Always(private val media: MediaSource) : MediaSource.Factory {
    override fun createMediaSource(mediaItem: MediaItem) = media

    override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
}
