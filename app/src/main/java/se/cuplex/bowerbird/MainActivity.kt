package se.cuplex.bowerbird

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import se.cuplex.bowerbird.youtube.YouTubeClient

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val playback get() = (application as BowerbirdApp).playback

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { SpikeScreen(playback) }
            }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        playback.setVideoEnabled(true)
    }

    override fun onStop() {
        playback.setVideoEnabled(false)
        super.onStop()
    }

    /** Lets adb drive the tests: `am start -n … --es url … --es client SABR`. */
    private fun handle(intent: Intent) {
        if (intent.hasExtra("client")) {
            playback.player.volume = if (intent.getBooleanExtra("mute", false)) 0f else 1f
        }
        val url = intent.getStringExtra("url")
        when (val client = intent.getStringExtra("client")) {
            null -> Unit
            "RUMBLE" -> playback.playRumble(url)
            else -> playback.playYouTube(url ?: return, YouTubeClient.valueOf(client))
        }
        val seek = intent.getIntExtra("seek", -1)
        if (seek >= 0) playback.player.seekTo(seek * 1000L)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SpikeScreen(playback: PlaybackController) {
    val status by playback.status.collectAsStateWithLifecycle()
    val chat by playback.chat.collectAsStateWithLifecycle()
    var url by remember { mutableStateOf("https://www.youtube.com/watch?v=aqz-KE-bpKQ") }
    var showRumble by remember { mutableStateOf(false) }

    Column(Modifier.safeDrawingPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AndroidView(
            factory = { PlayerView(it).apply { player = playback.player } },
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        Column(Modifier.padding(horizontal = 12.dp)) {
            Text(status, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YouTubeClient.entries.forEach { client ->
                    Button({ playback.playYouTube(url, client) }) { Text(client.name) }
                }
                Button({ playback.playRumble(url.takeIf { "rumble" in it }) }) { Text("Rumble") }
                Button({ showRumble = !showRumble }) { Text("Rumble page") }
            }
        }
        if (showRumble) {
            AndroidView(factory = { playback.rumbleWeb.view }, modifier = Modifier.fillMaxSize())
        } else {
            LazyColumn(Modifier.padding(horizontal = 12.dp), reverseLayout = false) {
                items(chat.asReversed()) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
