package se.cuplex.bowerbird.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.provider.CalendarContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab as MaterialTab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.Tab
import se.cuplex.bowerbird.data.SearchKind
import se.cuplex.bowerbird.download.exportName
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.sourceOf
import se.cuplex.bowerbird.source.Upcoming
import se.cuplex.bowerbird.source.VideoSource
import java.time.Duration

/** What the user swipes between on the Home tab. */
private enum class HomePage(val title: String) {
    FOR_YOU("For you"), NEW_TO_YOU("New to you"), LIVE("Live"),
}

private const val HISTORY = "history"
private const val SETTINGS = "settings"

/** Followed by the name of a [SettingsPage]. */
private const val SETTINGS_PAGE = "settings:"
private val ACCOUNTS = SETTINGS_PAGE + SettingsPage.ACCOUNTS.name
private const val CHANNELS = "channels"
private const val NEST_ADD = "nest add"
private const val DOWNLOADS = "downloads"

/** Followed by the number of the playlist, and its name on the next line. */
private const val PLAYLIST = "playlist:"
private const val RUMBLE_SIGN_IN = "rumble sign-in"
private const val RUMBLE_CHECK = "rumble check"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BowerbirdScreen(
    app: BowerbirdApp,
    playerExpanded: Boolean,
    onPlayerExpanded: (Boolean) -> Unit,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    onHideBars: (Boolean) -> Unit,
    inPictureInPicture: Boolean,
) {
    val library = app.library
    val controller = app.playerController
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val saved = rememberSaveableStateHolder()

    val tabs by app.settings.tabs.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(tabs.start) }
    LaunchedEffect(tabs) { if (tab !in tabs.shown) tab = tabs.start }
    val home = rememberPagerState { HomePage.entries.size }
    // Pages opened on top of the tabs: one of the names above, or a channel ID and name.
    var pages by rememberSaveable { mutableStateOf(listOf<String>()) }
    var menu by remember { mutableStateOf<MenuTarget?>(null) }
    var saving by remember { mutableStateOf<Video?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val channelSearches = remember { SearchHistory(app, SearchKind.CHANNELS) }
    val videoSearches = remember { SearchHistory(app, SearchKind.VIDEOS) }

    val rumbleOn by app.settings.rumble.collectAsStateWithLifecycle()
    val now by controller.state.collectAsStateWithLifecycle()
    val subscriptions by library.subscriptions.collectAsStateWithLifecycle(null)
    val positions by library.positions.collectAsStateWithLifecycle(emptyMap())
    val downloads by library.downloads.collectAsStateWithLifecycle(null)
    val likes by remember {
        library.history.map { events ->
            events.filter { it.reaction == Reaction.LIKED }.map { it.video.id }.toSet()
        }
    }.collectAsStateWithLifecycle(emptySet())
    val nestChannels by remember(rumbleOn) { library.nest() }.collectAsStateWithLifecycle(null)
    val subscribedIds = remember(subscriptions) {
        subscriptions.orEmpty().map { it.id }.toSet()
    }

    val forYou = viewModel(key = "forYou") { FeedViewModel(library, FeedKind.FOR_YOU, app.settings) }
    val newToYou = viewModel(key = "newToYou") {
        FeedViewModel(library, FeedKind.NEW_TO_YOU, app.settings)
    }
    val search = viewModel { SearchViewModel(app.sources.values.first(), library) }
    val history = viewModel { HistoryViewModel(library) }
    val live = viewModel { LiveViewModel(library) }
    val chat = viewModel { ChatViewModel() }
    val comments = viewModel { CommentsViewModel() }
    val account by app.account.state.collectAsStateWithLifecycle()
    val rumble by app.rumble.state.collectAsStateWithLifecycle()
    val sources = remember(rumbleOn) { app.shownSources(rumbleOn) }
    LaunchedEffect(Unit) {
        if (app.settings.lookForUpdates.value) app.updates.checkIfDue()
        val release = app.updates.state.value.available ?: return@LaunchedEffect
        val answer = snackbar.showSnackbar("Bowerbird ${release.versionName} is available", "View")
        if (answer == SnackbarResult.ActionPerformed) {
            pages = pages + (SETTINGS_PAGE + SettingsPage.ABOUT.name)
        }
    }
    LaunchedEffect(subscriptions?.size) {
        subscriptions?.let {
            forYou.subscriptionsChanged(it.size)
            newToYou.subscriptionsChanged(it.size)
        }
    }

    val setSubscribed = { channel: Channel, on: Boolean ->
        app.scope.launch { library.setSubscribed(channel, on) }
        Unit
    }
    val openChannel = { channel: Channel ->
        pages = pages + "${channel.id}\n${channel.name}"
        onPlayerExpanded(false)
    }
    val share = { video: Video ->
        val url = app.sources.getValue(sourceOf(video.id)).webUrl(video.id)
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, url),
                null,
            ),
        )
    }
    /** Replaces a message that is still there, because the latest is about what was just done. */
    val tell = { text: String ->
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
        Unit
    }
    val remind = { upcoming: Upcoming ->
        val video = upcoming.video
        val start = upcoming.startsAt.toEpochMilli()
        val event = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, "${video.channelName}: ${video.title}")
            .putExtra(
                CalendarContract.Events.DESCRIPTION,
                app.sources.getValue(sourceOf(video.id)).webUrl(video.id),
            )
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 60 * 60 * 1000)
        try {
            context.startActivity(event)
        } catch (_: ActivityNotFoundException) {
            tell("There is no calendar app on this phone")
        }
    }
    val changeNest = { channel: Channel, on: Boolean ->
        val before = nestChannels.orEmpty().map { it.id }
        app.scope.launch { library.setInNest(channel, on) }
        if (on) {
            tell("${channel.name} is in your Nest")
        } else {
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val answer = snackbar.showSnackbar(
                    "${channel.name} is no longer in your Nest", "Undo",
                    duration = SnackbarDuration.Short,
                )
                if (answer == SnackbarResult.ActionPerformed) {
                    library.setInNest(channel, true)
                    library.orderNest(before)
                }
            }
            Unit
        }
    }
    val nest = NestActions(
        remember(nestChannels) { nestChannels.orEmpty().map { it.id }.toSet() }, changeNest,
    )
    var exporting by remember { mutableStateOf<Video?>(null) }
    val chooseFile = rememberLauncherForActivityResult(CreateDocument("video/mp4")) { target ->
        val video = exporting
        if (target != null && video != null) {
            tell("Saving a copy")
            app.scope.launch { tell(app.downloads.export(video, target)) }
        }
        exporting = null
    }
    val downloadActions = DownloadActions(
        all = remember(downloads) { downloads.orEmpty().associateBy { it.video.id } },
        progress = app.downloads.progress,
        start = { video ->
            app.downloads.add(video)
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val answer = snackbar.showSnackbar(
                    if (app.downloads.isWaitingForWifi) {
                        "The download starts when you're on Wi-Fi"
                    } else {
                        "Downloading"
                    },
                    "View", duration = SnackbarDuration.Short,
                )
                if (answer == SnackbarResult.ActionPerformed) {
                    if (pages.lastOrNull() != DOWNLOADS) pages = pages + DOWNLOADS
                    onPlayerExpanded(false)
                }
            }
        },
        remove = { app.downloads.remove(it.id) },
        export = {
            exporting = it
            chooseFile.launch(exportName(it.title))
        },
    )
    val actions = VideoActions(
        play = {
            controller.play(it)
            onPlayerExpanded(true)
        },
        playAll = { name, videos, index ->
            controller.playAll(name, videos, index)
            onPlayerExpanded(true)
        },
        menu = { menu = it },
        openChannel = openChannel,
        progress = { video ->
            val duration = video.durationSeconds
            positions[video.id]?.let { if (duration == null) null else it / 1000f / duration }
        },
    )
    val menuActions = MenuActions(
        openChannel = { openChannel(Channel(it.channelId, it.channelName)) },
        save = { saving = it },
        share = share,
        react = { video, reaction ->
            forYou.react(video, reaction)
            newToYou.remove {
                it.id == video.id ||
                    reaction == Reaction.LESS_FROM_CHANNEL && it.channelId == video.channelId
            }
            scope.launch {
                snackbar.showSnackbar(
                    if (reaction == Reaction.NOT_INTERESTED) {
                        "You'll see less like this"
                    } else {
                        "${video.channelName} is hidden for 30 days"
                    },
                )
            }
        },
        block = { video ->
            val channel = Channel(video.channelId, video.channelName)
            val subscribed = video.channelId in subscribedIds
            app.scope.launch { library.setBlocked(channel, true) }
            listOf(forYou, newToYou).forEach { feed ->
                feed.remove { it.channelId == video.channelId }
            }
            scope.launch {
                val answer = snackbar.showSnackbar("${video.channelName} is blocked", "Undo")
                if (answer == SnackbarResult.ActionPerformed) {
                    library.setBlocked(channel, false)
                    if (subscribed) library.setSubscribed(channel, true)
                }
            }
        },
        downloads = downloadActions,
        nest = nest,
    )

    val onFirstPage = tab == tabs.start && (tab != Tab.HOME || home.currentPage == 0)
    BackHandler(pages.isNotEmpty() || !onFirstPage) {
        when {
            pages.isNotEmpty() -> pages = pages.dropLast(1)
            tab != tabs.start -> tab = tabs.start
            else -> scope.launch { home.animateScrollToPage(0) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            val select = { chosen: Tab ->
                if (chosen == Tab.HOME && tab == Tab.HOME && pages.isEmpty()) {
                    scope.launch { home.animateScrollToPage(0) }
                }
                pages = emptyList()
                tab = chosen
            }
            Row {
                if (wide) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        tabs.shown.forEach {
                            NavigationRailItem(
                                it == tab, { select(it) },
                                { Icon(painterResource(it.icon), null) },
                                label = { Text(it.title) },
                            )
                        }
                    }
                }
                Scaffold(
                    topBar = {
                        val page = pages.lastOrNull()
                        if (page != null || tab != Tab.SEARCH) {
                            PageBar(
                                title = when (page) {
                                    null -> tab.title
                                    HISTORY -> "History"
                                    SETTINGS -> "Settings"
                                    CHANNELS -> "Channels"
                                    NEST_ADD -> "Add to Nest"
                                    DOWNLOADS -> "Downloads"
                                    RUMBLE_SIGN_IN, RUMBLE_CHECK -> "Rumble"
                                    else -> settingsPage(page)?.title ?: page.substringAfter('\n')
                                },
                                onBack = if (page != null) ({ pages = pages.dropLast(1) }) else null,
                                home = home.takeIf { page == null && tab == Tab.HOME },
                                onSettings = { pages = pages + SETTINGS }.takeIf { page == null },
                                onClearHistory = history::clear.takeIf { page == HISTORY },
                            )
                        }
                    },
                    bottomBar = {
                        Column {
                            now?.takeIf { !playerExpanded }?.let {
                                MiniPlayer(
                                    controller, it, { onPlayerExpanded(true) },
                                    if (wide) Modifier.navigationBarsPadding() else Modifier,
                                )
                            }
                            if (!wide) {
                                NavigationBar {
                                    tabs.shown.forEach {
                                        NavigationBarItem(
                                            it == tab, { select(it) },
                                            { Icon(painterResource(it.icon), null) },
                                            // Five labels need all the room there is.
                                            label = {
                                                Text(
                                                    it.title, maxLines = 1, softWrap = false,
                                                    overflow = TextOverflow.Visible,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    letterSpacing = 0.sp,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    },
                    snackbarHost = { if (!playerExpanded || now == null) SnackbarHost(snackbar) },
                ) { padding ->
                    val page = pages.lastOrNull()
                    saved.SaveableStateProvider(page ?: tab.name) {
                        when {
                            page == HISTORY -> HistoryScreen(history, actions, padding)
                            page == SETTINGS -> SettingsScreen(app, padding) {
                                pages = pages + (SETTINGS_PAGE + it.name)
                            }
                            page != null && settingsPage(page) != null -> SettingsPageScreen(
                                settingsPage(page)!!, app, padding,
                                onRumblePage = { pages = pages + RUMBLE_SIGN_IN },
                            )
                            page == CHANNELS -> {
                                val channels by remember { library.subscriptionDetails() }
                                    .collectAsStateWithLifecycle(null)
                                val order by app.settings.channelOrder.collectAsStateWithLifecycle()
                                ChannelsScreen(
                                    channels, sources, order, app.settings::setChannelOrder,
                                    openChannel, channelSearches, padding,
                                )
                            }
                            page == NEST_ADD -> NestAddScreen(
                                viewModel { ChannelSearchViewModel() }, library, sources,
                                // The buttons already show what happened.
                                NestActions(nest.ids) { channel, on ->
                                    app.scope.launch { library.setInNest(channel, on) }
                                },
                                openChannel, padding,
                            )
                            page == DOWNLOADS -> DownloadsScreen(
                                downloads, app.downloads.progress, app.downloads.isWaitingForWifi,
                                app.downloads::picture, actions, padding,
                            )
                            page != null && page.startsWith(PLAYLIST) -> {
                                val id = page.substringBefore('\n').removePrefix(PLAYLIST)
                                PlaylistScreen(
                                    id.toLong(), page.substringAfter('\n'), app, actions,
                                    onRenamed = {
                                        pages = pages.dropLast(1) + "$PLAYLIST$id\n$it"
                                    },
                                    onDeleted = { pages = pages.dropLast(1) }, padding,
                                )
                            }
                            page == RUMBLE_SIGN_IN || page == RUMBLE_CHECK -> RumblePage(
                                app, signIn = page == RUMBLE_SIGN_IN, padding,
                                onDone = { pages = pages - page },
                            )
                            page != null -> {
                                val id = page.substringBefore('\n')
                                ChannelScreen(
                                    viewModel(key = id) {
                                        ChannelViewModel(
                                            id, app.sources.getValue(sourceOf(id)), library,
                                            app.settings.saveHistory::value,
                                        )
                                    },
                                    id in subscribedIds, setSubscribed, nest, actions, remind, padding,
                                )
                            }
                            tab == Tab.NEST -> NestScreen(
                                nestChannels, openChannel,
                                onAdd = { pages = pages + NEST_ADD },
                                onRemove = { changeNest(it, false) },
                                onOrder = { ids -> app.scope.launch { library.orderNest(ids) } },
                                padding,
                            )
                            tab == Tab.LIBRARY -> {
                                val watched by history.videos.collectAsStateWithLifecycle()
                                LibraryScreen(
                                    app, { pages = pages + "$PLAYLIST${it.id}\n${it.name}" },
                                    watched, onHistory = { pages = pages + HISTORY },
                                    downloads, onDownloads = { pages = pages + DOWNLOADS },
                                    onConnect = { pages = pages + ACCOUNTS }, padding,
                                )
                            }
                            else -> TabContent(
                                tab, home, forYou, newToYou, live, search, app,
                                onShowChannels = { pages = pages + CHANNELS },
                                subscribedIds, setSubscribed, nest, actions, padding, refreshing,
                                onRefresh = {
                                    scope.launch {
                                        refreshing = true
                                        library.refreshSubscriptions(Duration.ofMinutes(1))
                                        refreshing = false
                                    }
                                },
                                onFindChannels = { tab = Tab.SEARCH },
                                onConnect = { pages = pages + ACCOUNTS }, sources,
                                onCheck = { pages = pages + RUMBLE_CHECK }, videoSearches,
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            playerExpanded && now != null,
            enter = slideInVertically { it }, exit = slideOutVertically { it },
        ) {
            val current = now ?: return@AnimatedVisibility
            val isRumble = sourceOf(current.video.id) == "rb"
            val configuration = LocalConfiguration.current
            // A phone on its side has no room for anything but the video.
            val sideways = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                configuration.smallestScreenWidthDp < 600
            val playing by rememberIsPlaying(controller)
            val listening by controller.listening.collectAsStateWithLifecycle()
            KeepScreenOn(playing && !listening)
            val fillsScreen by app.settings.fillsScreen.collectAsStateWithLifecycle()
            val slidesForBrightness by app.settings.slideForBrightness.collectAsStateWithLifecycle()
            val hasUsedBrightness by app.settings.hasUsedBrightness.collectAsStateWithLifecycle()
            val videoOnly = fullscreen || sideways || inPictureInPicture
            BackHandler { if (videoOnly) onFullscreen(false) else onPlayerExpanded(false) }
            DisposableEffect(videoOnly) {
                onHideBars(videoOnly)
                onDispose { onHideBars(false) }
            }
            PlayerScreen(
                controller, current, app.sources.getValue(sourceOf(current.video.id)),
                subscribed = current.video.channelId in subscribedIds,
                liked = current.video.id in likes,
                videoOnly = videoOnly,
                showControls = !inPictureInPicture,
                player = PlayerActions(
                    collapse = { onPlayerExpanded(false) },
                    setFullscreen = onFullscreen,
                    fillsScreen = fillsScreen,
                    setFillsScreen = app.settings::setFillsScreen,
                    slidesForBrightness = slidesForBrightness,
                    hasUsedBrightness = hasUsedBrightness,
                    onBrightnessUsed = app.settings::setBrightnessUsed,
                    setSubscribed = setSubscribed,
                    setLiked = { video, on ->
                        app.scope.launch { library.setLiked(video, on) }
                    },
                    save = { saving = it },
                    share = share,
                    downloads = downloadActions,
                    nest = nest,
                ),
                videos = actions,
                comments = comments,
                chat = PlayerChat(
                    chat, app.settings,
                    ChatWriter(
                        isReady = if (isRumble) rumble.signedIn else account.connected,
                        siteName = if (isRumble) "Rumble" else "YouTube",
                        connect = {
                            pages = pages + ACCOUNTS
                            onPlayerExpanded(false)
                        },
                        send = if (isRumble) app.rumble::sendChat else app.account::sendChat,
                    ),
                ),
            )
        }
        // The player covers the usual place for messages.
        if (playerExpanded && now != null) {
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
    menu?.let { VideoMenu(it, menuActions) { menu = null } }
    saving?.let { SaveSheet(it, app, tell) { saving = null } }
}

private fun settingsPage(page: String): SettingsPage? =
    SettingsPage.entries.find { page == SETTINGS_PAGE + it.name }

@Composable
private fun TabContent(
    tab: Tab,
    home: PagerState,
    forYou: FeedViewModel,
    newToYou: FeedViewModel,
    live: LiveViewModel,
    search: SearchViewModel,
    app: BowerbirdApp,
    onShowChannels: () -> Unit,
    subscribedIds: Set<String>,
    setSubscribed: (Channel, Boolean) -> Unit,
    nest: NestActions,
    actions: VideoActions,
    padding: PaddingValues,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onFindChannels: () -> Unit,
    onConnect: () -> Unit,
    sources: List<VideoSource>,
    onCheck: () -> Unit,
    searches: SearchHistory,
) = when (tab) {
    Tab.HOME -> HorizontalPager(home, Modifier.fillMaxSize()) { index ->
        val isOpen = home.settledPage == index
        when (HomePage.entries[index]) {
            HomePage.FOR_YOU -> FeedScreen(
                forYou, FeedKind.FOR_YOU, actions, padding, onFindChannels, onConnect, isOpen,
            )
            HomePage.NEW_TO_YOU -> FeedScreen(
                newToYou, FeedKind.NEW_TO_YOU, actions, padding, onFindChannels, onConnect, isOpen,
            )
            HomePage.LIVE -> LiveScreen(live, app.library, sources, actions, padding, isOpen)
        }
    }
    Tab.SUBSCRIPTIONS -> {
        val videos by remember { app.library.subscriptionVideos() }
            .collectAsStateWithLifecycle(null)
        val channels by remember(sources) { app.library.subscriptionDetails() }
            .collectAsStateWithLifecycle(null)
        val order by app.settings.channelOrder.collectAsStateWithLifecycle()
        val settings by app.settings.feed.collectAsStateWithLifecycle()
        val shown = remember(videos, settings.hideShorts) {
            videos?.filterNot { settings.hideShorts && it.isShort }
        }
        SubscriptionsScreen(
            channels, order, onShowChannels, shown, refreshing, onRefresh, actions, padding, onFindChannels,
            onConnect,
        )
    }
    Tab.SEARCH -> SearchScreen(
        search, sources, onCheck, subscribedIds, setSubscribed, nest, searches, actions, padding,
    )
    Tab.NEST, Tab.LIBRARY -> Unit // These need more of the app, so they are shown above.
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTabs(home: PagerState) {
    val scope = rememberCoroutineScope()
    PrimaryScrollableTabRow(
        home.targetPage, containerColor = Color.Transparent, edgePadding = 0.dp, divider = {},
    ) {
        HomePage.entries.forEach { page ->
            MaterialTab(
                home.targetPage == page.ordinal,
                { scope.launch { home.animateScrollToPage(page.ordinal) } },
                text = {
                    Text(
                        page.title, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, softWrap = false,
                    )
                },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageBar(
    title: String,
    onBack: (() -> Unit)?,
    /** Shows the pages of Home in place of the title. */
    home: PagerState?,
    onSettings: (() -> Unit)?,
    onClearHistory: (() -> Unit)?,
) {
    var confirming by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            if (home != null) {
                HomeTabs(home)
            } else {
                Text(
                    title, style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "Back") }
            }
        },
        actions = {
            if (onSettings != null) {
                IconButton(onSettings) { Icon(painterResource(R.drawable.ic_settings), "Settings") }
            }
            if (onClearHistory != null) {
                IconButton({ confirming = true }) {
                    Icon(painterResource(R.drawable.ic_delete), "Clear history")
                }
            }
        },
    )
    if (confirming && onClearHistory != null) {
        AlertDialog(
            { confirming = false },
            confirmButton = {
                TextButton({
                    confirming = false
                    onClearHistory()
                }) { Text("Clear history") }
            },
            dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } },
            title = { Text("Clear history?") },
            text = {
                Text(
                    "Your watched videos, likes and hidden topics are deleted, and the " +
                        "feeds start learning from scratch. Subscriptions stay.",
                )
            },
        )
    }
}
