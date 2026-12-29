package se.cuplex.bowerbird.sharing

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import se.cuplex.bowerbird.BowerbirdApp
import java.io.IOException
import java.time.Instant

/**
 * Saves the Nest, subscriptions, playlists, history and settings to a file that the user keeps, and
 * brings them back. [BackupFormat] says what the file looks like.
 * Sign-ins are left out, because anyone with the file could use them.
 */
internal class BackupFile(private val app: BowerbirdApp) {
    /** Returns what to tell the user. */
    suspend fun save(file: Uri): String = attempt("The backup could not be saved.") {
        val content = JSONObject().put("app", APP)
            .put("createdAt", Instant.now().toString())
            .put("settings", app.settings.toJson()).put("library", app.library.backup())
        withContext(Dispatchers.IO) {
            val output = app.contentResolver.openOutputStream(file, "wt")
                ?: throw IOException("No such file")
            output.use { BackupFormat.write(content.toString(), it) }
        }
        "The backup is saved."
    }

    suspend fun restore(file: Uri): String = attempt("This file is not a Bowerbird backup.") {
        val content = withContext(Dispatchers.IO) {
            val input = app.contentResolver.openInputStream(file)
                ?: throw IOException("No such file")
            JSONObject(input.use(BackupFormat::read))
        }
        if (content.getString("app") != APP) throw JSONException("Made by another app")
        app.library.restore(content.getJSONObject("library"))
        app.settings.restore(content.getJSONObject("settings"))
        "The backup is restored."
    }

    private suspend fun attempt(failure: String, block: suspend () -> String): String = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: BackupException) {
        e.message!!
    } catch (e: Exception) {
        Log.w("BowerbirdBackup", "Failed", e)
        failure
    }

    private companion object {
        const val APP = "bowerbird"
    }
}
