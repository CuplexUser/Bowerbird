package se.cuplex.bowerbird.ui

import android.content.ClipData
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.BuildConfig
import se.cuplex.bowerbird.sharing.BackupFile
import se.cuplex.bowerbird.sharing.BackupFormat
import se.cuplex.bowerbird.sharing.ErrorReport
import java.time.LocalDate

@Composable
internal fun BackupSection(app: BowerbirdApp) = Column {
    val backup = remember { BackupFile(app) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var restoring by remember { mutableStateOf<Uri?>(null) }
    fun run(block: suspend () -> String) {
        busy = true
        result = null
        app.scope.launch {
            result = block()
            busy = false
        }
    }
    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { if (it != null) run { backup.save(it) } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        restoring = it
    }

    Heading("Backup")
    Explanation(
        "A file with your Nest, subscriptions, playlists, watch history and settings, for " +
            "moving to another phone. Sign-ins and downloads are not in it.",
    )
    result?.let { Text(it, Modifier.padding(top = 12.dp)) }
    Buttons {
        FilledTonalButton(
            { save.launch("backup-${LocalDate.now()}.${BackupFormat.EXTENSION}") }, enabled = !busy,
        ) { Text("Save backup") }
        TextButton({ open.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Restore") }
    }
    Progress(busy)
    restoring?.let { file ->
        AlertDialog(
            { restoring = null },
            confirmButton = {
                TextButton({
                    restoring = null
                    run { backup.restore(file) }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton({ restoring = null }) { Text("Cancel") } },
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "It replaces the Nest, subscriptions, playlists, watch history and " +
                        "settings that are in the app now.",
                )
            },
        )
    }
}

@Composable
internal fun AboutSection(app: BowerbirdApp) = Column {
    val state by app.updates.state.collectAsStateWithLifecycle()
    val automatic by app.settings.lookForUpdates.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    var copied by remember { mutableStateOf(false) }

    Heading("About")
    Explanation("Bowerbird ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    val release = state.available
    if (release != null) {
        Text("Version ${release.versionName} is available.", Modifier.padding(top = 12.dp))
        if (release.notes.isNotEmpty()) Explanation(release.notes)
    }
    state.message?.let { Text(it, Modifier.padding(top = 12.dp)) }
    state.progress?.let { progress ->
        LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(top = 12.dp))
    }
    Buttons {
        if (release != null) {
            Button(
                { app.scope.launch { app.updates.download()?.let(context::startActivity) } },
                enabled = state.progress == null,
            ) { Text("Update") }
        } else {
            FilledTonalButton(
                { app.scope.launch { app.updates.check() } }, enabled = !state.checking,
            ) { Text("Check for updates") }
        }
        TextButton({
            app.scope.launch {
                val report = withContext(Dispatchers.IO) { ErrorReport.create(null) }
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Bowerbird report", report)))
                copied = true
            }
        }) { Text(if (copied) "Copied" else "Copy problem report") }
    }
    Choice(
        "Look for updates every day", "Asks Bowerbird's website for the newest version number",
        automatic, app.settings::setLookForUpdates,
    )
}
