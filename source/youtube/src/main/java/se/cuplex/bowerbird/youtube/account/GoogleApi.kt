package se.cuplex.bowerbird.youtube.account

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonParserException
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import se.cuplex.bowerbird.youtube.io
import java.io.IOException
import java.util.concurrent.TimeUnit

/** An answer in which Google refused a request. [reason] is Google's own code for it. */
class GoogleApiException(val status: Int, val reason: String?, message: String) :
    IOException(message)

/**
 * Requests to Google on behalf of the signed-in user. This uses its own client, so nothing that
 * identifies the account ever reaches the anonymous requests that playback makes.
 */
internal class GoogleApi {
    val client: OkHttpClient = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()

    suspend fun get(url: HttpUrl, token: String): JsonObject =
        send(Request.Builder().url(url), token)

    suspend fun post(url: HttpUrl, body: String, token: String): JsonObject =
        send(Request.Builder().url(url).post(body.toRequestBody(JSON)), token)

    private suspend fun send(request: Request.Builder, token: String): JsonObject = io {
        client.newCall(request.header("Authorization", "Bearer $token").build()).execute()
            .use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) throw error(response.code, text)
                JsonParser.`object`().from(text.ifBlank { "{}" })
            }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun error(status: Int, body: String): GoogleApiException {
            val error = try {
                JsonParser.`object`().from(body).getObject("error")
            } catch (_: JsonParserException) {
                null
            }
            val reason = (error?.getArray("details").orEmpty() + error?.getArray("errors").orEmpty())
                .filterIsInstance<JsonObject>().firstNotNullOfOrNull { it.getString("reason") }
                ?: error?.getString("status")
            return GoogleApiException(
                status, reason, error?.getString("message") ?: "Google answered with error $status",
            )
        }
    }
}
