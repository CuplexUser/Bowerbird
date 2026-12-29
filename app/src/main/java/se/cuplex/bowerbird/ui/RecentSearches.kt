package se.cuplex.bowerbird.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.data.SearchKind

/** What was searched for before, separately for each [kind]. */
internal class SearchHistory(private val app: BowerbirdApp, private val kind: SearchKind) {
    val searches = app.library.searches(kind)

    /** Does nothing while the history is paused. */
    fun add(text: String) {
        val words = text.trim()
        if (words.isEmpty() || !app.settings.saveHistory.value) return
        app.scope.launch { app.library.addSearch(kind, words) }
    }

    fun remove(text: String) {
        app.scope.launch { app.library.removeSearch(kind, text) }
    }

    fun clear() {
        app.scope.launch { app.library.clearSearches(kind) }
    }
}

/** Earlier searches that go with what is typed, or all of them before anything is. */
internal fun List<String>.matching(query: String): List<String> {
    val words = query.trim()
    return if (words.isEmpty()) this else filter { it.contains(words, ignoreCase = true) }.take(3)
}

/** Earlier searches, each of which can be removed, followed by the site's suggestions. */
@Composable
internal fun SearchList(
    recent: List<String>,
    suggestions: List<String>,
    /** Whether [recent] is all there is, so that it can be cleared from here. */
    isComplete: Boolean,
    history: SearchHistory,
    onChoose: (String) -> Unit,
) = LazyColumn(Modifier.fillMaxSize()) {
    if (isComplete && recent.isNotEmpty()) {
        item(key = "title") {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Recent searches", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(history::clear) { Text("Clear all") }
            }
        }
    }
    items(recent, key = { "recent $it" }) { text ->
        SearchItem(R.drawable.ic_history, text, Modifier.animateItem(), { onChoose(text) }) {
            IconButton({ history.remove(text) }) {
                Icon(painterResource(R.drawable.ic_close), "Remove $text")
            }
        }
    }
    items(suggestions.filterNot { text -> recent.any { it.equals(text, ignoreCase = true) } }) {
        SearchItem(R.drawable.ic_search, it, Modifier, { onChoose(it) })
    }
}

@Composable
private fun SearchItem(
    icon: Int,
    text: String,
    modifier: Modifier,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) = ListItem(
    { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    modifier.clickable(onClick = onClick),
    leadingContent = { Icon(painterResource(icon), null) },
    trailingContent = trailing,
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
)
