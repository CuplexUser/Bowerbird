package se.cuplex.bowerbird.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.Accent
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.ChannelSize
import se.cuplex.bowerbird.LargeVideos
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.Settings
import se.cuplex.bowerbird.Shade
import se.cuplex.bowerbird.Tab

internal enum class SettingsPage(
    val title: String,
    /** What is on the page, in the words that someone would look for. */
    val contents: String,
    @DrawableRes val icon: Int,
) {
    ACCOUNTS("Accounts", "YouTube, Rumble, import from NewPipe", R.drawable.ic_person),
    FEEDS("Feeds and history", "New channels, Shorts, watch history", R.drawable.ic_subscriptions),
    APPEARANCE("Appearance", "Theme, color, size of lists, tabs", R.drawable.ic_palette),
    PLAYER("Player", "Quality, brightness, leaving the app", R.drawable.ic_play),
    DOWNLOADS("Downloads", "Quality, only on Wi-Fi", R.drawable.ic_download),
    CHAT("Live chat", "Hidden words and people", R.drawable.ic_chat),
    BACKUP("Backup", "Save and restore your data", R.drawable.ic_save),
    ABOUT("About", "Version, updates, problem report", R.drawable.ic_info),
}

/** Pages that go together are in one block. */
private val BLOCKS = listOf(
    listOf(SettingsPage.ACCOUNTS, SettingsPage.FEEDS, SettingsPage.APPEARANCE),
    listOf(SettingsPage.PLAYER, SettingsPage.DOWNLOADS, SettingsPage.CHAT),
    listOf(SettingsPage.BACKUP, SettingsPage.ABOUT),
)

@Composable
internal fun SettingsScreen(
    app: BowerbirdApp,
    padding: PaddingValues,
    onOpen: (SettingsPage) -> Unit,
) = Column(
    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 560.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    val updates by app.updates.state.collectAsStateWithLifecycle()
    BLOCKS.forEach { pages ->
        Column(
            Modifier.clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
        ) {
            pages.forEach { page ->
                val release = updates.available.takeIf { page == SettingsPage.ABOUT }
                PageRow(
                    page, release?.let { "Version ${it.versionName} is available" },
                ) { onOpen(page) }
            }
        }
    }
}

@Composable
private fun PageRow(page: SettingsPage, news: String?, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen)
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(page.icon), null, tint = MaterialTheme.colorScheme.primary)
    Column(Modifier.padding(start = 16.dp)) {
        Text(page.title, style = MaterialTheme.typography.titleMedium)
        Text(
            news ?: page.contents, style = MaterialTheme.typography.bodyMedium,
            color = if (news != null) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
internal fun SettingsPageScreen(
    page: SettingsPage,
    app: BowerbirdApp,
    padding: PaddingValues,
    onRumblePage: () -> Unit,
) = Column(
    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp).widthIn(max = 560.dp),
) {
    when (page) {
        SettingsPage.ACCOUNTS -> AccountSection(app, onRumblePage)
        SettingsPage.FEEDS -> FeedSettings(app.settings)
        SettingsPage.APPEARANCE -> {
            LookSettings(app.settings)
            TabSettings(app.settings)
        }
        SettingsPage.PLAYER -> PlayerSettings(app.settings)
        SettingsPage.DOWNLOADS -> DownloadSettings(app)
        SettingsPage.CHAT -> ChatSettings(app.settings)
        SettingsPage.BACKUP -> BackupSection(app)
        SettingsPage.ABOUT -> AboutSection(app)
    }
    Spacer(Modifier.height(32.dp))
}

@Composable
private fun PlayerSettings(settings: Settings) {
    Heading("Video quality")
    Explanation(
        "The highest quality to load. Lower quality uses less data. A change applies from the " +
            "next video you open.",
    )
    QualityChoice("On Wi-Fi", settings.wifiHeight)
    QualityChoice("On mobile data", settings.mobileHeight)
    val slides by settings.slideForBrightness.collectAsStateWithLifecycle()
    Heading("Fullscreen")
    Choice(
        "Slide for brightness",
        "Hold a finger on the left side of the video until the phone buzzes, then slide up or down",
        slides, settings::setSlideForBrightness,
    )
    val floating by settings.floatingWindow.collectAsStateWithLifecycle()
    Heading("Leaving the app")
    Choice(
        "Show a small window",
        if (floating) {
            "The video goes on in a window over other apps"
        } else {
            "Only the sound goes on, which uses less data and battery"
        },
        floating, settings::setFloatingWindow,
    )
}

@Composable
private fun DownloadSettings(app: BowerbirdApp) {
    val wifiOnly by app.settings.downloadOnWifiOnly.collectAsStateWithLifecycle()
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
    Heading("Theme")
    Segments(
        Shade.entries, look.shade, Modifier.padding(top = 16.dp),
        {
            when (it) {
                Shade.AUTO -> "Auto"
                Shade.LIGHT -> "Light"
                Shade.DARK -> "Dark"
            }
        },
    ) { settings.setLook(look.copy(shade = it)) }
    Choice(
        "Darker", "Makes the dark theme nearly black, which also saves some battery", look.darker,
    ) { settings.setLook(look.copy(darker = it)) }
    if (hasWallpaperColors) {
        Choice(
            "Wallpaper colors", "Uses the colors of your phone's background", look.wallpaper,
        ) { settings.setLook(look.copy(wallpaper = it)) }
    }
    Subheading("Color")
    Row(Modifier.selectableGroup()) {
        Accent.entries.forEach { accent ->
            ColorButton(
                accent.sample(look), accent.name.lowercase().replaceFirstChar(Char::uppercase),
                chosen = accent == look.accent && !(look.wallpaper && hasWallpaperColors),
            ) { settings.setLook(look.copy(accent = accent, wallpaper = false)) }
        }
    }
    Heading("Lists")
    Subheading("Large videos")
    Segments(
        LargeVideos.entries, look.largeVideos, Modifier,
        {
            when (it) {
                LargeVideos.NOWHERE -> "Nowhere"
                LargeVideos.HOME -> "On Home"
                LargeVideos.EVERYWHERE -> "Everywhere"
            }
        },
    ) { settings.setLook(look.copy(largeVideos = it)) }
    Explanation(
        when (look.largeVideos) {
            LargeVideos.NOWHERE -> "Every list is compact, which shows the most videos at once"
            LargeVideos.HOME -> "Subscriptions, channels and search are compact"
            LargeVideos.EVERYWHERE -> "Only your history, downloads and playlists are compact"
        },
    )
    Subheading("Channels in the Nest")
    Segments(
        ChannelSize.entries, look.channelSize, Modifier,
        {
            when (it) {
                ChannelSize.SMALL -> "Small"
                ChannelSize.MEDIUM -> "Medium"
                ChannelSize.LARGE -> "Large"
            }
        },
    ) { settings.setLook(look.copy(channelSize = it)) }
    Explanation("Also on the page with all your subscriptions")
}

@Composable
private fun ColorButton(color: Color, name: String, chosen: Boolean, onChoose: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape)
        .selectable(chosen, role = Role.RadioButton, onClick = onChoose)
        .semantics { contentDescription = name },
    contentAlignment = Alignment.Center,
) {
    if (chosen) Box(Modifier.size(44.dp).border(2.dp, color, CircleShape))
    Box(Modifier.size(32.dp).background(color, CircleShape))
}

@Composable
private fun TabSettings(settings: Settings) {
    val tabs by settings.tabs.collectAsStateWithLifecycle()
    Heading("Tabs")
    Subheading("Open the app on")
    Chips {
        Tab.entries.filter { it.canStart }.forEach { tab ->
            FilterChip(
                tab == tabs.start, { settings.setTabs(tabs.startingOn(tab)) }, { Text(tab.title) },
            )
        }
    }
    Subheading("Show")
    Chips {
        Tab.entries.forEach { tab ->
            val isShown = tab in tabs.shown
            FilterChip(
                isShown, { settings.setTabs(tabs.showing(tab, !isShown)) }, { Text(tab.title) },
                enabled = tab != tabs.start,
            )
        }
    }
    Explanation("The tab that the app opens on is always there")
}

@Composable
private fun FeedSettings(settings: Settings) {
    val feed by settings.feed.collectAsStateWithLifecycle()
    val saveHistory by settings.saveHistory.collectAsStateWithLifecycle()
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
    Heading("History")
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

/** Chips have room around them already, so that they are easy to hit. */
@Composable
private fun Chips(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Subheading(text: String) = Text(
    text, Modifier.padding(top = 24.dp, bottom = 8.dp),
    style = MaterialTheme.typography.titleMedium,
)

/** One choice out of a few, next to each other. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Segments(
    options: List<T>,
    chosen: T,
    modifier: Modifier,
    label: (T) -> String,
    onChoose: (T) -> Unit,
) = SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
    options.forEachIndexed { index, option ->
        SegmentedButton(
            selected = option == chosen,
            onClick = { onChoose(option) },
            shape = SegmentedButtonDefaults.itemShape(index, options.size),
            icon = {},
        ) { Text(label(option), maxLines = 1) }
    }
}

@Composable
private fun QualityChoice(title: String, setting: Settings.Height) {
    val chosen by setting.flow.collectAsStateWithLifecycle()
    Subheading(title)
    Segments(Settings.HEIGHTS, chosen, Modifier, { "${it}p" }) { setting.value = it }
}
