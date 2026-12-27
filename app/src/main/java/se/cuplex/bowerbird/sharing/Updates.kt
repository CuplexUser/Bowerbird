package se.cuplex.bowerbird.sharing

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import se.cuplex.bowerbird.BuildConfig
import se.cuplex.bowerbird.ui.errorText
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

/** A version that can be downloaded. */
internal class Release(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val sha256: String,
    val notes: String,
) {
    companion object {
        fun read(json: JSONObject) = Release(
            json.getInt("versionCode"), json.getString("versionName"), json.getString("url"),
            json.getString("sha256").lowercase(), json.optString("notes"),
        ).also {
            // The file has to come from the same place as the announcement.
            if (!it.url.startsWith("${Updates.SITE}/")) throw IOException("Unexpected download address")
        }
    }
}

internal data class UpdateState(
    val checking: Boolean = false,
    /** From 0 to 1 while downloading. */
    val progress: Float? = null,
    /** Null when there is nothing newer, as far as is known. */
    val available: Release? = null,
    /** The outcome of the last thing the user asked for. */
    val message: String? = null,
)

/** Looks for new versions on Bowerbird's website, and installs them if they are genuine. */
internal class Updates(private val context: Context) {
    private val client = OkHttpClient()
    private val stored = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(UpdateState())
    val state = _state.asStateFlow()

    /** Once a day is enough. Test builds have another signature, so they can't be updated. */
    suspend fun checkIfDue() {
        val last = Instant.ofEpochMilli(stored.getLong(CHECKED_AT, 0))
        val isDue = last < Instant.now().minus(Duration.ofDays(1))
        if (!BuildConfig.DEBUG && isDue) check(silent = true)
    }

    suspend fun check(silent: Boolean = false) {
        if (_state.value.checking || _state.value.progress != null) return
        _state.update { it.copy(checking = true, message = null) }
        val message = try {
            val release = runInterruptible(Dispatchers.IO) {
                client.newCall(Request.Builder().url("$SITE/release.json").build()).execute().use {
                    if (!it.isSuccessful) {
                        throw IOException("The website answered with error ${it.code}.")
                    }
                    Release.read(JSONObject(it.body.string()))
                }
            }
            stored.edit().putLong(CHECKED_AT, Instant.now().toEpochMilli()).apply()
            val isNew = release.versionCode > BuildConfig.VERSION_CODE
            _state.update { it.copy(available = release.takeIf { isNew }) }
            if (isNew) null else "You have the newest version."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Check failed", e)
            "The update check failed. ${errorText(e)}"
        } finally {
            _state.update { it.copy(checking = false) }
        }
        if (!silent) _state.update { it.copy(message = message) }
    }

    /** Downloads the new version and checks it. Returns Android's install screen. */
    suspend fun download(): Intent? {
        val release = _state.value.available ?: return null
        if (_state.value.progress != null) return null
        _state.update { it.copy(progress = 0f, message = null) }
        val file = File(File(context.cacheDir, "updates").apply { mkdirs() }, "bowerbird.apk")
        return try {
            withContext(Dispatchers.IO) {
                val hash = fetch(release.url, file)
                if (hash != release.sha256) throw IOException("The download is damaged.")
                verify(file, release)
            }
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(
                    FileProvider.getUriForFile(context, "${context.packageName}.files", file),
                    "application/vnd.android.package-archive",
                )
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Update refused", e)
            file.delete()
            _state.update { it.copy(message = "The update was not installed. ${errorText(e)}") }
            null
        } finally {
            _state.update { it.copy(progress = null) }
        }
    }

    /** Returns the SHA-256 of what was downloaded. */
    private suspend fun fetch(url: String, file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        // People need a password on the website. The app has its own key instead.
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer ${BuildConfig.UPDATE_KEY}").build()
        client.newCall(request).execute().use { response ->
            if (response.code == 401) {
                throw IOException("Download the new version from Bowerbird's website instead.")
            }
            if (!response.isSuccessful) {
                throw IOException("The website answered with error ${response.code}.")
            }
            val total = response.body.contentLength()
            var done = 0L
            file.outputStream().use { output ->
                val input = response.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    done += count
                    if (total > 0) _state.update { it.copy(progress = done.toFloat() / total) }
                }
            }
        }
        digest.digest().hex()
    }

    /**
     * Only accepts a newer Bowerbird that was signed with the same key as this one. Whoever takes
     * over the website still can't make such a file.
     */
    private fun verify(file: File, release: Release) {
        val manager = context.packageManager
        val new = manager.getPackageArchiveInfo(file.path, SIGNATURES)
            ?: throw IOException("The download is not an app.")
        if (new.packageName != context.packageName) {
            throw IOException("The download is another app.")
        }
        val signers = signers(new)
        if (signers.isEmpty() ||
            signers != signers(manager.getPackageInfo(context.packageName, SIGNATURES))
        ) {
            throw IOException("The download is not signed by the maker of this app.")
        }
        @Suppress("DEPRECATION")
        if (new.versionCode != release.versionCode || new.versionCode <= BuildConfig.VERSION_CODE) {
            throw IOException("The download is not a newer version.")
        }
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners ?: info.signatures
        } else {
            info.signatures
        }
        return signatures.orEmpty()
            .map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    companion object {
        const val SITE = "https://bowerbird-teal.vercel.app"
        private const val TAG = "BowerbirdUpdates"
        private const val CHECKED_AT = "checkedAt"

        /** Some Android versions only read the signature of a file when asked the old way too. */
        @Suppress("DEPRECATION")
        private val SIGNATURES = PackageManager.GET_SIGNATURES or
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0
    }
}
