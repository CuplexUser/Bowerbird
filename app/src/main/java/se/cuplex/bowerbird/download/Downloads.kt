package se.cuplex.bowerbird.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.transformer.ExportException
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.data.DownloadState
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.sourceOf
import se.cuplex.bowerbird.source.OpenedVideo
import se.cuplex.bowerbird.ui.errorText
import java.io.File
import java.io.IOException

/** The video that is being downloaded now, and how far it is. */
data class DownloadProgress(val videoId: String, val percent: Int)

/** Saves videos on the phone, one after another, and opens them again without a network. */
@OptIn(UnstableApi::class)
class Downloads(private val app: BowerbirdApp) {
    private val folder = File(app.filesDir, "videos")
    private val network = app.getSystemService(ConnectivityManager::class.java)
    private val _progress = MutableStateFlow<DownloadProgress?>(null)
    val progress: StateFlow<DownloadProgress?> = _progress.asStateFlow()

    /** Whether downloads wait because the phone is not on Wi-Fi. */
    val isWaitingForWifi: Boolean
        get() = app.settings.downloadOnWifiOnly.value && network.isActiveNetworkMetered

    /** Also starts one again that failed. */
    fun add(video: Video) {
        app.scope.launch {
            app.library.addDownload(video)
            enqueue(ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
    }

    /** Deletes a download, or stops it if it isn't finished. */
    fun remove(videoId: String) {
        app.scope.launch {
            app.library.removeDownload(videoId)
            withContext(Dispatchers.IO) {
                file(videoId).delete()
                pictureFile(videoId).delete()
            }
        }
    }

    /** Goes on with what was left when the app stopped. */
    suspend fun resume() {
        if (app.library.nextDownload() != null) enqueue(ExistingWorkPolicy.KEEP)
    }

    /** Lets what is waiting follow a change of the settings. What is running goes on. */
    suspend fun networkChoiceChanged() {
        if (progress.value == null && app.library.nextDownload() != null) {
            enqueue(ExistingWorkPolicy.REPLACE)
        }
    }

    private fun enqueue(policy: ExistingWorkPolicy) {
        val type = if (app.settings.downloadOnWifiOnly.value) {
            NetworkType.UNMETERED
        } else {
            NetworkType.CONNECTED
        }
        val work = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(type).build()).build()
        WorkManager.getInstance(app).enqueueUniqueWork("downloads", policy, work)
    }

    /** Where the picture of a downloaded video is. */
    fun picture(video: Video): String? =
        pictureFile(video.id).takeIf { it.exists() }?.let { Uri.fromFile(it).toString() }
            ?: video.thumbnailUrl

    /** The video from its file, or null when it isn't on the phone. */
    suspend fun open(video: Video): OpenedVideo? {
        val saved = app.library.download(video.id)?.takeIf { it.state == DownloadState.DONE }
            ?: return null
        val file = file(video.id)
        if (!withContext(Dispatchers.IO) { file.exists() }) return null
        val item = MediaItem.Builder().setMediaId(video.id).setUri(Uri.fromFile(file))
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(saved.video.title)
                    .setArtist(saved.video.channelName)
                    .setArtworkUri(picture(saved.video)?.let(Uri::parse)).build(),
            ).build()
        val channel = app.library.channel(saved.video.channelId)
            ?: Channel(saved.video.channelId, saved.video.channelName)
        return OpenedVideo(
            saved.video, channel, saved.description, emptyList(),
            ProgressiveMediaSource.Factory(DefaultDataSource.Factory(app)).createMediaSource(item),
            "File",
        )
    }

    /** Copies the file to a place the user chose. Returns what to tell the user. */
    suspend fun export(video: Video, target: Uri): String = try {
        withContext(Dispatchers.IO) {
            val output = app.contentResolver.openOutputStream(target, "wt")
                ?: throw IOException("No such file")
            output.use { to -> file(video.id).inputStream().use { it.copyTo(to) } }
        }
        "The copy is saved"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "copying ${video.id} failed", e)
        "The copy could not be saved"
    }

    /** Removes what an interrupted download left behind. */
    internal suspend fun clean() = withContext(Dispatchers.IO) {
        folder.mkdirs()
        folder.listFiles().orEmpty().filter { it.name.endsWith(PART) }.forEach { it.delete() }
    }

    /**
     * Downloads one video, unless the user removes it in the meantime. Returns false when the
     * network is gone, so that it is worth trying again later.
     */
    internal suspend fun save(video: Video, onProgress: suspend (Int) -> Unit): Boolean {
        val part = File(folder, fileName(video.id) + PART)
        _progress.value = DownloadProgress(video.id, 0)
        try {
            return coroutineScope {
                val saving = async {
                    load(video, part) {
                        if (_progress.value?.percent != it) {
                            _progress.value = DownloadProgress(video.id, it)
                            onProgress(it)
                        }
                    }
                }
                val watching = launch {
                    app.library.isDownload(video.id).first { !it }
                    saving.cancel()
                }
                try {
                    saving.await()
                } catch (_: CancellationException) {
                    // Either all of this was stopped, or only this video isn't wanted any more.
                    currentCoroutineContext().ensureActive()
                    true
                } finally {
                    watching.cancel()
                }
            }
        } finally {
            _progress.value = null
            part.delete()
        }
    }

    private suspend fun load(video: Video, part: File, onProgress: suspend (Int) -> Unit): Boolean {
        val source = app.sources.getValue(sourceOf(video.id))
        var failure: Exception? = null
        var attempt = 0
        while (true) {
            try {
                val opened = source.open(
                    video.id, attempt, app.settings.downloadHeight.value, forFile = true,
                ) ?: break
                if (opened.video.isLive) {
                    failure = IOException("Live streams can't be downloaded.")
                    break
                }
                Log.i(TAG, "downloading ${video.id} with ${opened.streamLabel}")
                writeVideo(app, opened.media, part, onProgress)
                savePicture(opened.video)
                val file = file(video.id)
                if (!part.renameTo(file)) throw IOException("The file could not be saved.")
                if (!app.library.finishDownload(opened.video, file.length(), opened.description)) {
                    file.delete()
                    pictureFile(video.id).delete()
                }
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "attempt $attempt failed for ${video.id}", e)
                if (network.activeNetwork == null) return false
                failure = e
                attempt++
            }
        }
        app.library.failDownload(
            video.id,
            when {
                folder.usableSpace < LITTLE_SPACE -> "There is too little space on the phone."
                // The exporter only says at which step it failed. The reason is inside.
                failure is ExportException -> errorText(failure.cause as? Exception ?: failure)
                failure != null -> errorText(failure)
                else -> "The site has nothing that can be downloaded."
            },
        )
        return true
    }

    /** The cache of the pictures can lose any of them, and then there is none without a network. */
    private suspend fun savePicture(video: Video) {
        val request = ImageRequest.Builder(app).data(video.thumbnailUrl ?: return).build()
        val key = (app.imageLoader.execute(request) as? SuccessResult)?.diskCacheKey ?: return
        withContext(Dispatchers.IO) {
            app.imageLoader.diskCache?.openSnapshot(key)?.use {
                it.data.toFile().copyTo(pictureFile(video.id), overwrite = true)
            }
        }
    }

    private fun file(videoId: String) = File(folder, fileName(videoId))

    private fun pictureFile(videoId: String) = File(folder, fileName(videoId) + ".picture")

    private fun fileName(videoId: String) = videoId.replace(Regex("[^A-Za-z0-9_-]"), ".") + ".mp4"

    private companion object {
        const val TAG = "BowerbirdDownloads"
        const val PART = ".part"
        const val LITTLE_SPACE = 100L * 1024 * 1024
    }
}

/** A name for a file that every system accepts. */
internal fun exportName(title: String): String =
    title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ")
        .trim(' ', '.').take(100).trim().ifEmpty { "Video" } + ".mp4"
