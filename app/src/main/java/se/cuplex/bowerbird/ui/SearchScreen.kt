package se.cuplex.bowerbird.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.cuplex.bowerbird.LargeVideos
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.source.SearchResult
import se.cuplex.bowerbird.source.VideoSource

@Composable
internal fun SearchField(
    text: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onClear: () -> Unit = {},
    onSearch: () -> Unit,
) {
    TextField(
        text, onChange,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).then(modifier),
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
        trailingIcon = {
            if (text.isNotEmpty()) {
                IconButton({
                    onChange("")
                    onClear()
                }) { Icon(painterResource(R.drawable.ic_close), "Clear") }
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions { onSearch() },
    )
}

@Composable
internal fun SearchScreen(
    model: SearchViewModel,
    sources: List<VideoSource>,
    onCheck: () -> Unit,
    subscribed: Set<String>,
    onSubscribed: (Channel, Boolean) -> Unit,
    nest: NestActions,
    history: SearchHistory,
    actions: VideoActions,
    padding: PaddingValues,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val searches by remember(history) { history.searches }.collectAsStateWithLifecycle(emptyList())
    val source by model.source.collectAsStateWithLifecycle()
    // The chosen site can be turned off in the settings.
    LaunchedEffect(sources) {
        if (sources.none { it.id == source.id }) model.choose(sources.first())
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    var typing by rememberSaveable { mutableStateOf(false) }
    val submit = { text: String ->
        keyboard?.hide()
        focus.clearFocus()
        history.add(text)
        model.search(text)
    }
    LaunchedEffect(Unit) { if (state.results == null) field.requestFocus() }

    // Takes the focus when a sheet closes, or the field would get it and open the keyboard.
    Column(Modifier.fillMaxSize().padding(padding).focusTarget()) {
        SearchField(
            state.query, model::type, "Search ${source.name}",
            Modifier.focusRequester(field).onFocusChanged { typing = it.isFocused },
            onClear = field::requestFocus,
        ) { submit(state.query) }
        if (sources.size > 1) {
            SourceChips(sources, source.id, all = null) { id ->
                sources.find { it.id == id }?.let(model::choose)
            }
        }
        val results = state.results
        val recent = searches.matching(state.query)
        val choosing = typing && (recent.isNotEmpty() || state.suggestions.isNotEmpty())
        // Goes back to the results that are still there below.
        BackHandler(choosing && results != null) { focus.clearFocus() }
        when {
            choosing -> SearchList(
                recent, state.suggestions, isComplete = state.query.isBlank(), history, submit,
            )
            results == null -> Unit
            results.isEmpty() && state.needsCheck -> Message(
                "Rumble wants to check something",
                "It asks whether you're a robot before it answers. Open its page, do what it " +
                    "asks, then come back and search again.",
                action = "Open Rumble", onAction = onCheck,
            )
            results.isEmpty() && state.error != null -> Message(
                "The search failed", state.error!!,
                action = "Try again", onAction = { submit(state.query) },
            )
            results.isEmpty() && state.loading -> Loading()
            results.isEmpty() -> Message("No results", "Try other words or check the spelling.")
            else -> {
                val grid = rememberLazyGridState()
                val large = LocalLook.current.largeVideos == LargeVideos.EVERYWHERE
                LoadMore(grid, model::loadMore)
                LazyVerticalGrid(
                    videoColumns(large), Modifier.fillMaxSize(), grid,
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(results, key = ::keyOf) { result ->
                        when (result) {
                            is SearchResult.OfVideo -> VideoItem(
                                result.video, large,
                                onClick = { actions.play(result.video) },
                                onMenu = { actions.menu(MenuTarget(result.video)) },
                                progress = actions.progress(result.video),
                            )
                            is SearchResult.OfChannel -> ChannelRow(
                                result.channel, { actions.openChannel(result.channel) },
                            ) {
                                NestButton(result.channel, nest)
                                SubscribeButton(result.channel.id in subscribed) {
                                    onSubscribed(result.channel, it)
                                }
                            }
                        }
                    }
                    loadingMore(state.loading)
                }
            }
        }
    }
}
