package se.cuplex.bowerbird.youtube

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.downloader.StreamingResponse
import org.schabi.newpipe.extractor.exceptions.AntiBotException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.Localization
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The extractor's HTTP layer. It keeps no cookies, so every request is anonymous. */
object HttpDownloader : Downloader() {
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private const val CHALLENGE_HEADER = "X-Bowerbird-Challenge"

    /**
     * YouTube redirects busy addresses to google.com/sorry. Following that chain only makes the
     * rate limit worse, so it is reported as a rate limit right away.
     */
    private val botCheckInterceptor = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val target = response.header("Location")?.let { response.request.url.resolve(it) }
        if (target == null || !target.host.endsWith("google.com") ||
            !target.encodedPath.startsWith("/sorry")
        ) {
            return@Interceptor response
        }
        response.close()
        okhttp3.Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(429).message("YouTube bot check").header(CHALLENGE_HEADER, target.toString())
            .body(ByteArray(0).toResponseBody()).build()
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .addNetworkInterceptor(botCheckInterceptor)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun execute(request: Request): Response {
        val response = clientFor(request).newCall(request.toOkHttp()).execute()
        return response.toExtractorResponse(request.url())
    }

    override fun executeAsync(request: Request, callback: AsyncCallback?): CancellableCall {
        val call = clientFor(request).newCall(request.toOkHttp())
        val cancellable = CancellableCall(call)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cancellable.setFinished()
                callback?.onError(e)
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                try {
                    val converted = response.toExtractorResponse(request.url())
                    callback?.onSuccess(converted)
                } catch (e: Exception) {
                    callback?.onError(e)
                } finally {
                    cancellable.setFinished()
                }
            }
        })
        return cancellable
    }

    override fun getStreaming(
        url: String,
        headers: Map<String, List<String>>?,
        localization: Localization?,
    ): StreamingResponse = stream(
        Request.newBuilder().get(url).headers(headers).localization(localization).build(), client,
    )

    override fun getStreaming(
        url: String,
        headers: Map<String, List<String>>?,
        localization: Localization?,
        timeoutMs: Long,
    ): StreamingResponse {
        val limit = timeoutMs.coerceAtLeast(1)
        return stream(
            Request.newBuilder().get(url).headers(headers).localization(localization).build(),
            client.newBuilder().callTimeout(limit, TimeUnit.MILLISECONDS).build(),
        )
    }

    /** SABR responses can be tens of megabytes, so they must not be read into one array. */
    override fun postStreaming(
        url: String,
        headers: Map<String, List<String>>?,
        dataToSend: ByteArray?,
        localization: Localization?,
    ): StreamingResponse = stream(
        Request.newBuilder().post(url, dataToSend).headers(headers).localization(localization)
            .build(),
        client,
    )

    private fun stream(request: Request, client: OkHttpClient): StreamingResponse {
        val response = client.newCall(request.toOkHttp()).execute()
        response.throwIfBlocked(request.url())
        return StreamingResponse(
            response.code, response.headers.toMultimap(), response.body.byteStream(),
        )
    }

    private fun clientFor(request: Request): OkHttpClient =
        if (request.followRedirects()) {
            client
        } else {
            client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        }

    private fun Request.toOkHttp(): okhttp3.Request {
        val body = dataToSend()?.toRequestBody()
            ?: if (httpMethod() == "POST") ByteArray(0).toRequestBody() else null
        val builder = okhttp3.Request.Builder().url(url()).method(httpMethod(), body)
            .header("User-Agent", USER_AGENT)
        headers().forEach { (name, values) ->
            if (name.equals("Cookie", ignoreCase = true)) {
                builder.header(name, values.joinToString("; "))
            } else {
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
        }
        return builder.build()
    }

    private fun okhttp3.Response.toExtractorResponse(url: String): Response {
        throwIfBlocked(url)
        return use {
            val bytes = it.body.bytes()
            Response(
                it.code, it.message, it.headers.toMultimap(), bytes.toString(Charsets.UTF_8),
                bytes, it.request.url.toString(),
            )
        }
    }

    private fun okhttp3.Response.throwIfBlocked(url: String) {
        val challenge = header(CHALLENGE_HEADER)
        if (challenge == null && code != 429) return
        close()
        throw if (challenge != null) {
            ReCaptchaException(-1, "Bot check requested", url, challenge)
        } else {
            AntiBotException(-1, "Rate limited (HTTP 429)", url, null)
        }
    }
}
