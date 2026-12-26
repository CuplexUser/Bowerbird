package se.cuplex.bowerbird.youtube.account

import com.grack.nanojson.JsonWriter
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import se.cuplex.bowerbird.youtube.io
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

sealed interface ExportState {
    data object Preparing : ExportState
    data object Failed : ExportState
    /** The addresses work for a few hours and need no sign-in, so they must stay private. */
    class Ready(val urls: List<String>) : ExportState
}

/**
 * Gets the user's YouTube activity through Google's Data Portability API. The YouTube API itself
 * doesn't show anyone's watch history. Google prepares a file, which can take minutes or days.
 */
class HistoryExport {
    private val api = GoogleApi()

    /** Returns the ID to ask for the state with. */
    suspend fun start(token: String, since: Instant): String {
        val body = JsonWriter.string().`object`()
            .array("resources").value("myactivity.youtube").end()
            .value("startTime", since.truncatedTo(ChronoUnit.SECONDS).toString())
            .end().done()
        val url = "$API/portabilityArchive:initiate".toHttpUrl()
        return checkNotNull(api.post(url, body, token).getString("archiveJobId")) {
            "Google did not start the export"
        }
    }

    suspend fun state(token: String, jobId: String): ExportState {
        val url = "$API/archiveJobs/$jobId/portabilityArchiveState".toHttpUrl()
        val answer = api.get(url, token)
        return when (answer.getString("state")) {
            "COMPLETE" ->
                ExportState.Ready(answer.getArray("urls").orEmpty().filterIsInstance<String>())
            "FAILED", "CANCELLED" -> ExportState.Failed
            else -> ExportState.Preparing
        }
    }

    suspend fun download(url: String, target: File) = io {
        api.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw GoogleApi.error(response.code, "")
            target.outputStream().use { response.body.byteStream().copyTo(it) }
        }
    }

    /** Ends the current permission. Google only allows another export after this. */
    suspend fun reset(token: String) {
        api.post("$API/authorization:reset".toHttpUrl(), "{}", token)
    }

    private companion object {
        const val API = "https://dataportability.googleapis.com/v1"
    }
}
