package se.cuplex.bowerbird.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.BowerbirdApp

/**
 * Rumble's own website, for signing in or for passing its check for robots. The password goes
 * straight to Rumble, and the app only uses the sign-in that this leaves in the web view.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun RumblePage(
    app: BowerbirdApp,
    signIn: Boolean,
    padding: PaddingValues,
    onDone: () -> Unit,
) = Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
    var loading by remember { mutableStateOf(true) }
    var address by remember { mutableStateOf("rumble.com") }
    var view by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    val done by rememberUpdatedState(onDone)
    BackHandler(canGoBack) { view?.goBack() }
    Text(
        address, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), maxLines = 1,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    AndroidView(
        { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    private var askedToSignIn = false

                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean {
                        val host = request.url.host.orEmpty()
                        if (host == "rumble.com" || host.endsWith(".rumble.com")) return false
                        // Anything else belongs in the user's own browser.
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                        } catch (_: ActivityNotFoundException) {
                            // There is no browser, so there is nothing to open.
                        }
                        return true
                    }

                    override fun doUpdateVisitedHistory(
                        view: WebView,
                        url: String,
                        isReload: Boolean,
                    ) {
                        address = url.removePrefix("https://").substringBefore('?')
                        canGoBack = view.canGoBack()
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        loading = false
                        val host = Uri.parse(url).host
                        if (host == "auth.rumble.com") askedToSignIn = true
                        // After signing in, Rumble goes back to its main site.
                        if (signIn && askedToSignIn && host == "rumble.com") done()
                    }
                }
                loadUrl(if (signIn) "https://rumble.com/login.php" else "https://rumble.com/")
                view = this
            }
        },
        Modifier.fillMaxSize(),
        onRelease = WebView::destroy,
    )
    DisposableEffect(Unit) {
        onDispose { app.scope.launch { app.rumble.returned() } }
    }
}
