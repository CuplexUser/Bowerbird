package se.cuplex.bowerbird.sharing

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.cuplex.bowerbird.MainActivity
import se.cuplex.bowerbird.ui.BowerbirdTheme

/** Explains that the app stopped, with a report to copy. Runs in a process of its own. */
class ErrorActivity : ComponentActivity() {
    private var error: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        error = savedInstanceState?.getString(ERROR) ?: ErrorReport.take(this)
        setContent { BowerbirdTheme { Surface(Modifier.fillMaxSize()) { Report() } } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(ERROR, error)
    }

    @Composable
    private fun Report() = Column(Modifier.safeDrawingPadding().padding(20.dp)) {
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()
        var copied by remember { mutableStateOf(false) }
        val report by produceState("") {
            value = withContext(Dispatchers.IO) { ErrorReport.create(error) }
        }
        Text("Bowerbird stopped", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Something went wrong. Your subscriptions and history are still there. If this " +
                "keeps happening, copy the report below and send it to whoever gave you the " +
                "app. It can contain names of videos you opened.",
            Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge,
        )
        Row(
            Modifier.padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button({
                startActivity(
                    Intent(this@ErrorActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                finish()
            }) { Text("Open Bowerbird") }
            FilledTonalButton({
                scope.launch {
                    clipboard.setClipEntry(
                        ClipEntry(ClipData.newPlainText("Bowerbird report", report)),
                    )
                    copied = true
                }
            }) { Text(if (copied) "Copied" else "Copy report") }
        }
        SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
            Text(
                report,
                Modifier.verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()),
                fontFamily = FontFamily.Monospace, softWrap = false,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    private companion object {
        const val ERROR = "error"
    }
}
