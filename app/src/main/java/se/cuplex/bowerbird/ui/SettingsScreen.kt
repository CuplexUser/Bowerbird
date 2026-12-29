package se.cuplex.bowerbird.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.Settings
import se.cuplex.bowerbird.Shade
import kotlin.math.roundToInt

@Composable
internal fun SettingsScreen(
    app: BowerbirdApp,
    padding: PaddingValues,
    onRumblePage: () -> Unit,
) = Column(
    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp).widthIn(max = 560.dp),
) {
    AccountSection(app, onRumblePage)
    LookSettings(app.settings)
    RecommendationSettings(app.settings)
    ChatSettings(app.settings)
    Heading("Video quality")
    Explanation(
        "The highest quality to load. Lower quality uses less data. A change applies from the " +
            "next video you open.",
    )
    QualityChoice("On Wi-Fi", app.settings.wifiHeight)
    QualityChoice("On mobile data", app.settings.mobileHeight)
    DownloadSettings(app)
    val floating by app.settings.floatingWindow.collectAsStateWithLifecycle()
    Heading("Leaving the app")
    Choice(
        "Show a small window",
        if (floating) {
            "The video goes on in a window over other apps"
        } else {
            "Only the sound goes on, which uses less data and battery"
        },
        floating, app.settings::setFloatingWindow,
    )
    BackupSection(app)
    AboutSection(app)
    Spacer(Modifier.height(32.dp))
}

@Composable
private fun DownloadSettings(app: BowerbirdApp) {
    val wifiOnly by app.settings.downloadOnWifiOnly.collectAsStateWithLifecycle()
    Heading("Downloads")
    QualityChoice("Highest quality", app.settings.downloadHeight)
    Choice(
        "Only on Wi-Fi",
        if (wifiOnly) {
            "Downloads wait until the phone is on Wi-Fi"
        } else {
            "Downloads also use mobile data"
        },
        wifiOnly,
    ) {
        app.settings.setDownloadOnWifiOnly(it)
        app.scope.launch { app.downloads.networkChoiceChanged() }
    }
}

@Composable
private fun LookSettings(settings: Settings) {
    val look by settings.look.collectAsStateWithLifecycle()
    Heading("Appearance")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Shade.entries.forEachIndexed { index, shade ->
            SegmentedButton(
                selected = shade == look.shade,
                onClick = { settings.setLook(look.copy(shade = shade)) },
                shape = SegmentedButtonDefaults.itemShape(index, Shade.entries.size),
                icon = {},
            ) {
                Text(
                    when (shade) {
                        Shade.AUTO -> "Auto"
                        Shade.LIGHT -> "Light"
                        Shade.DARK -> "Dark"
                    },
                )
            }
        }
    }
    Choice(
        "Darker", "Makes the dark theme nearly black, which also saves some battery", look.darker,
    ) { settings.setLook(look.copy(darker = it)) }
    if (hasWallpaperColors) {
        Choice(
            "Wallpaper colors", "Uses the colors of your phone's background", look.wallpaper,
        ) { settings.setLook(look.copy(wallpaper = it)) }
    }
}

@Composable
private fun RecommendationSettings(settings: Settings) {
    val feed by settings.feed.collectAsStateWithLifecycle()
    val saveHistory by settings.saveHistory.collectAsStateWithLifecycle()
    Heading("Recommendations")
    val tenths = (feed.discoveryShare * 10).roundToInt()
    Text(
        "New channels in For you", Modifier.padding(top = 16.dp),
        style = MaterialTheme.typography.titleMedium,
    )
    Explanation(
        if (tenths == 0) "Only your subscriptions" else "About $tenths of every 10 videos",
    )
    Slider(
        value = tenths.toFloat(),
        onValueChange = { settings.setFeed(feed.copy(discoveryShare = it.roundToInt() / 10.0)) },
        modifier = Modifier.semantics { contentDescription = "New channels in For you" },
        valueRange = 0f..5f, steps = 4,
    )
    Choice(
        "Hide Shorts", "In the feeds and in Subscriptions", feed.hideShorts,
    ) { settings.setFeed(feed.copy(hideShorts = it)) }
    Choice(
        "Save history",
        "When this is off, what you watch and search for isn't remembered and doesn't change " +
            "your feeds",
        saveHistory, settings::setSaveHistory,
    )
}

@Composable
private fun ChatSettings(settings: Settings) {
    val words by settings.hiddenChatWords.collectAsStateWithLifecycle()
    val people by settings.hiddenChatPeople.collectAsStateWithLifecycle()
    Heading("Live chat")
    OutlinedTextField(
        words, settings::setHiddenChatWords, Modifier.fillMaxWidth().padding(top = 12.dp),
        label = { Text("Hide messages with these words") },
        supportingText = { Text("Put a comma between them") },
    )
    if (people.isNotEmpty()) {
        Text(
            "Hidden people", Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        people.entries.sortedBy { it.value.lowercase() }.forEach { (id, name) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f))
                TextButton({ settings.setHiddenChatPeople(people - id) }) { Text("Show again") }
            }
        }
    }
}

@Composable
internal fun Choice(title: String, text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Explanation(text)
    }
    Switch(on, onCheckedChange = null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualityChoice(title: String, setting: Settings.Height) {
    val chosen by setting.flow.collectAsStateWithLifecycle()
    Text(
        title, Modifier.padding(top = 24.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Settings.HEIGHTS.forEachIndexed { index, height ->
            SegmentedButton(
                selected = height == chosen,
                onClick = { setting.value = height },
                shape = SegmentedButtonDefaults.itemShape(index, Settings.HEIGHTS.size),
                icon = {},
            ) { Text("${height}p") }
        }
    }
}
