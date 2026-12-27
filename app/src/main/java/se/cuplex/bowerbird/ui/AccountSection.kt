package se.cuplex.bowerbird.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.account.Permission

@Composable
internal fun AccountSection(app: BowerbirdApp, onRumblePage: () -> Unit) = Column {
    val account = app.account
    val state by account.state.collectAsStateWithLifecycle()
    // Survives when Android closes the app behind Google's screen.
    var asking by rememberSaveable { mutableStateOf<Permission?>(null) }
    val consent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { answer ->
        asking?.let { app.scope.launch { account.continueWith(it, answer.data) } }
        asking = null
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch { account.importFile(uri) }
    }
    val context = LocalContext.current
    val openPage = { page: Uri ->
        // This extra makes the browser show the page on top of the app instead of as a new tab.
        val session = Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) }
        context.startActivity(Intent(Intent.ACTION_VIEW, page).putExtras(session))
    }
    fun start(permission: Permission) {
        app.scope.launch {
            account.start(permission, openPage)?.let {
                asking = permission
                consent.launch(IntentSenderRequest.Builder(it.intentSender).build())
            }
        }
    }

    Heading("YouTube account")
    if (state.connected) {
        Explanation(
            "Connected${state.channelName?.let { " to the channel $it" }.orEmpty()}. Your subscriptions and likes are copied here once a day" +
                state.syncedAt?.let { ", last ${formatAge(it)}." }.orEmpty().ifEmpty { "." } +
                " Bowerbird only changes something at YouTube when you write in a live chat." +
                "\n\nWrong channel? " +
                if (account.canChooseChannel) {
                    "Disconnect, then connect again to choose another one."
                } else {
                    "Import a file from Google Takeout below instead."
                },
        )
    } else {
        Explanation(
            "Connect to bring in your subscriptions and likes. Videos are still played without " +
                "your account, so YouTube doesn't add them to your history.",
        )
    }
    Problem(state.syncProblem)
    Buttons {
        if (state.connected) {
            FilledTonalButton({ start(Permission.YOUTUBE) }, enabled = !state.syncing) {
                Text("Sync now")
            }
            TextButton({ app.scope.launch { account.disconnect() } }, enabled = !state.syncing) {
                Text("Disconnect")
            }
        } else {
            Button({ start(Permission.YOUTUBE) }, enabled = !state.syncing) {
                Text("Connect YouTube")
            }
        }
    }
    Progress(state.syncing)

    RumbleAccountSection(app, onRumblePage)

    Heading("Import from a file")
    Explanation(
        "Adds subscriptions from Google Takeout, NewPipe and PipePipe. From Takeout, it also " +
            "adds what you watched in the last 30 days, if you choose JSON as the format.",
    )
    state.fileResult?.let { Text(it, Modifier.padding(top = 12.dp)) }
    Buttons {
        FilledTonalButton({ files.launch(arrayOf("*/*")) }, enabled = !state.readingFile) {
            Text("Choose file")
        }
    }
    Progress(state.readingFile)
}

@Composable
private fun RumbleAccountSection(app: BowerbirdApp, onSignIn: () -> Unit) = Column {
    val on by app.settings.rumble.collectAsStateWithLifecycle()
    val state by app.rumble.state.collectAsStateWithLifecycle()
    Heading("Rumble")
    Choice("Show Rumble", "In the feeds, Live and Search", on, app.settings::setRumble)
    if (!on) return@Column
    Explanation(
        if (state.signedIn) {
            "Signed in. The ${state.followed} channels you follow are copied here once a day" +
                state.syncedAt?.let { ", last ${formatAge(it)}." }.orEmpty().ifEmpty { "." } +
                " Bowerbird only changes something at Rumble when you write in a live chat."
        } else {
            "Sign in to bring in the channels you follow and to write in live chats. You do that " +
                "on Rumble's own page, so Bowerbird never sees your password."
        },
    )
    Problem(state.problem)
    Buttons {
        if (state.signedIn) {
            FilledTonalButton(
                { app.scope.launch { app.rumble.sync() } }, enabled = !state.syncing,
            ) { Text("Sync now") }
            TextButton(
                { app.scope.launch { app.rumble.signOut() } }, enabled = !state.syncing,
            ) { Text("Sign out") }
        } else {
            Button(onSignIn, enabled = !state.syncing) { Text("Sign in to Rumble") }
        }
    }
    Progress(state.syncing)
}

@Composable
internal fun Heading(text: String) = Text(
    text, Modifier.padding(top = 32.dp), style = MaterialTheme.typography.titleLarge,
)

@Composable
internal fun Explanation(text: String) = Text(
    text, Modifier.padding(top = 4.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun Problem(text: String?) {
    if (text != null) {
        Text(
            text, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
internal fun Buttons(content: @Composable () -> Unit) = FlowRow(
    Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
) { content() }

@Composable
internal fun Progress(visible: Boolean) {
    if (visible) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
}
