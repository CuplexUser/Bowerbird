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
 * A real browser page on rumble.com. Some Rumble endpoints only answer browsers, so those requests
 * run inside this page. If Rumble shows a check, [view] can be displayed for the user to pass it.
 */
@SuppressLint("SetJavaScriptEnabled")
class RumbleWebSession(context: Context) {
    val view = WebView(context)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Answer>>()
    private var pageReady = CompletableDeferred<Unit>()
    private var nextId = 0

    class Answer(val status: Int, val body: String)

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
                    ?.complete(Answer(json.getInt("status"), json.getString("body")))
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                pageReady.complete(Unit)
            }
        }
        view.loadUrl("https://rumble.com/")
    }

    /** Fetches a rumble.com path from inside the page. */
    suspend fun fetch(path: String): Answer = withContext(Dispatchers.Main) {
        withTimeout(TIMEOUT_MS) {
            pageReady.await()
            val id = (nextId++).toString()
            val answer = CompletableDeferred<Answer>()
            pending[id] = answer
            view.evaluateJavascript(
                "fetch(${JSONObject.quote(path)}).then(r => r.text().then(b => " +
                    "bowerbird.postMessage(JSON.stringify({id:'$id',status:r.status,body:b}))))" +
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

    private companion object {
        const val TIMEOUT_MS = 45_000L
    }
}
