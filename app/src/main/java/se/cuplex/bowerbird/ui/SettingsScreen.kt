package se.cuplex.bowerbird.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.BuildConfig
import se.cuplex.bowerbird.Settings

@Composable
internal fun SettingsScreen(app: BowerbirdApp, padding: PaddingValues) = Column(
    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp).widthIn(max = 560.dp),
) {
    AccountSection(app)
    Heading("Video quality")
    Explanation(
        "The highest quality to load. Lower quality uses less data. A change applies from the " +
            "next video you open.",
    )
    QualityChoice("On Wi-Fi", app.settings.wifiHeight)
    QualityChoice("On mobile data", app.settings.mobileHeight)
    Text(
        "Bowerbird ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        Modifier.padding(vertical = 32.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
