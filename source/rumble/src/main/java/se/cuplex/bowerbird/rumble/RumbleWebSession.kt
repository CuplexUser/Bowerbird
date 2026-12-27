package se.cuplex.bowerbird.rumble

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * A real browser page on rumble.com. Some of Rumble's pages only answer browsers, so those
 * requests run inside this one.
 */
@SuppressLint("SetJavaScriptEnabled")
class RumbleWebSession(context: Context) {
    private val view = WebView(context)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Answer>>()
    private var pageReady = CompletableDeferred<Unit>()
    private var nextId = 0

    /**
     * [url] is where the request ended up after redirects. The [status] is 0 if there was no
     * answer, or if it was a redirect that wasn't followed.
     */
    class Answer(
        val status: Int,
        val body: String,
        val url: String,
        val isRedirect: Boolean = false,
    )

    init {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            "The installed WebView is too old for Rumble"
        }
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        // Only rumble.com itself can reach this object, not frames from other sites.
        WebViewCompat.addWebMessageListener(
            view, "bowerbird", setOf("https://rumble.com"),
        ) { _, message, _, isMainFrame, _ ->
            val data = message.data
            if (isMainFrame && data != null) {
                val json = JSONObject(data)
                pending.remove(json.getString("id"))
                    ?.complete(
                        Answer(
                            json.getInt("status"), json.getString("body"), json.optString("url"),
                            json.optString("type") == "opaqueredirect",
                        ),
                    )
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                pageReady.complete(Unit)
            }
        }
        // A small page, because only its address matters.
        view.loadUrl("https://rumble.com/browse/live")
    }

    /** Fetches a rumble.com path from inside the page. */
    suspend fun fetch(path: String, follow: Boolean = true): Answer = withContext(Dispatchers.Main) {
        withTimeout(TIMEOUT_MS) {
            pageReady.await()
            val redirect = if (follow) "follow" else "manual"
            val id = (nextId++).toString()
            val answer = CompletableDeferred<Answer>()
            pending[id] = answer
            view.evaluateJavascript(
                "fetch(${JSONObject.quote(path)},{redirect:'$redirect'}).then(r => r.text().then(b => " +
                    "bowerbird.postMessage(" +
                    "JSON.stringify({id:'$id',status:r.status,body:b,url:r.url,type:r.type}))))" +
                    ".catch(e => bowerbird.postMessage(" +
                    "JSON.stringify({id:'$id',status:0,body:String(e)})));",
                null,
            )
            try {
                answer.await()
            } finally {
                pending.remove(id)
            }
        }
    }

    fun close() {
        pending.values.forEach { it.cancel() }
        view.destroy()
    }

    private companion object {
        const val TIMEOUT_MS = 45_000L
    }
}
