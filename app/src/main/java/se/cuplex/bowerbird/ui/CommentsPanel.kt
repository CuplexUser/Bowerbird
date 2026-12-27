package se.cuplex.bowerbird.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.source.Comment
import se.cuplex.bowerbird.source.Paged
import se.cuplex.bowerbird.source.VideoSource

/** A list of comments that grows page by page. */
internal class CommentList(
    private val scope: CoroutineScope,
    first: suspend () -> Paged<Comment>?,
) {
    val items = mutableStateListOf<Comment>()
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** True when nobody can comment on this video. */
    var isOff by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(true)
        private set
    private var next: (suspend () -> Paged<Comment>?)? = first

    fun loadMore() {
        if (loading || next == null) return
        loading = true
        error = null
        scope.launch {
            try {
                // Now and then a page is empty although there are more.
                for (attempt in 1..3) {
                    val page = next?.invoke()
                    isOff = page == null
                    next = page?.more
                    hasMore = next != null
                    val known = items.mapTo(HashSet()) { it.id }
                    val new = page?.items.orEmpty().filter { known.add(it.id) }
                    items += new
                    if (new.isNotEmpty() || !hasMore) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = errorText(e)
            } finally {
                loading = false
            }
        }
    }
}

/** The comments of one video, and the replies that the user opened. */
internal class Comments(private val scope: CoroutineScope, source: VideoSource, val videoId: String) {
    val list = CommentList(scope) { source.comments(videoId) }

    /** By the ID of the comment they answer. */
    val replies = mutableStateMapOf<String, CommentList>()

    fun openReplies(comment: Comment) {
        val load = comment.replies ?: return
        replies[comment.id] = CommentList(scope, load).also { it.loadMore() }
    }
}

/** Keeps the comments while the user looks at another tab. */
internal class CommentsViewModel : ViewModel() {
    private var current: Comments? = null

    fun of(source: VideoSource, videoId: String): Comments =
        current?.takeIf { it.videoId == videoId }
            ?: Comments(viewModelScope, source, videoId).also { current = it }
}

@Composable
internal fun CommentsPanel(
    model: CommentsViewModel,
    source: VideoSource,
    videoId: String,
    /** The channel of the video, to recognize its own comments. */
    channelId: String,
    openChannel: (Channel) -> Unit,
    seekTo: (seconds: Long) -> Unit,
) {
    val comments = remember(videoId) { model.of(source, videoId) }
    val list = comments.list
    val scroll = rememberLazyListState()
    LaunchedEffect(comments) {
        snapshotFlow {
            val last = scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= scroll.layoutInfo.totalItemsCount - 6 && list.error == null && !list.loading &&
                list.hasMore
        }.collect { if (it) list.loadMore() }
    }
    val context = LocalContext.current
    val currentSeek by rememberUpdatedState(seekTo)
    val openLink = remember(videoId, context) {
        { url: String ->
            val seconds = TIME.find(url)?.groupValues?.get(1)?.toLongOrNull()
            if (seconds != null && source.videoIdFrom(url) == videoId) {
                currentSeek(seconds)
            } else {
                open(context, url)
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().navigationBarsPadding(), scroll,
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        if (list.isOff || list.items.isEmpty() && !list.hasMore) {
            item {
                Text(
                    if (list.isOff) "Comments are turned off." else "There are no comments yet.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        list.items.forEach { comment ->
            val replies = comments.replies[comment.id]
            item(comment.id) {
                CommentRow(comment, channelId, isReply = false, openChannel, openLink) {
                    if (comment.replies != null) {
                        SmallButton(
                            when {
                                replies != null -> "Hide replies"
                                comment.replyCount == 1 -> "1 reply"
                                comment.replyCount > 1 -> "${comment.replyCount} replies"
                                else -> "Replies"
                            },
                        ) {
                            if (replies == null) {
                                comments.openReplies(comment)
                            } else {
                                comments.replies.remove(comment.id)
                            }
                        }
                    }
                }
            }
            if (replies != null) {
                items(replies.items, key = { "${comment.id} ${it.id}" }) {
                    CommentRow(it, channelId, isReply = true, openChannel, openLink)
                }
                footer(replies, "${comment.id} end", showMore = true)
            }
        }
        // The list holds on to what is at its top, which must not be the first spinner.
        footer(list, if (list.items.isEmpty()) "start" else "end", showMore = false)
    }
}

/** What stands below a list: that it is loading, what went wrong, or a way to get more. */
private fun LazyListScope.footer(list: CommentList, key: String, showMore: Boolean) {
    val error = list.error
    if (!list.loading && error == null && !(showMore && list.hasMore)) return
    item(key) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                list.loading -> CircularProgressIndicator(Modifier.size(32.dp))
                error != null -> {
                    Text("The comments could not be loaded. $error")
                    TextButton(list::loadMore) { Text("Try again") }
                }
                else -> TextButton(list::loadMore) { Text("More replies") }
            }
        }
    }
}

@Composable
private fun CommentRow(
    comment: Comment,
    channelId: String,
    isReply: Boolean,
    openChannel: (Channel) -> Unit,
    openLink: (String) -> Unit,
    below: @Composable () -> Unit = {},
) = Row(
    Modifier.fillMaxWidth().padding(start = if (isReply) 64.dp else 16.dp, end = 16.dp)
        .padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    Box(
        Modifier.clip(CircleShape).clickable(onClickLabel = "Open channel") {
            openChannel(comment.author)
        },
    ) {
        Avatar(comment.author, Modifier.size(if (isReply) 28.dp else 36.dp))
    }
    Column(Modifier.weight(1f)) {
        if (comment.isPinned) Text("Pinned", style = small, color = quiet)
        val isCreator = comment.author.id == channelId
        Text(
            listOfNotNull(
                comment.author.name.ifEmpty { "Someone" } + if (isCreator) " (creator)" else "",
                comment.publishedAt?.let { formatAge(it) },
            ).joinToString(", "),
            style = small,
            color = if (isCreator) MaterialTheme.colorScheme.primary else quiet,
        )
        CommentText(comment, openLink)
        val facts = listOfNotNull(
            comment.likeCount?.takeIf { it > 0 }?.let(::formatLikes),
            "liked by the creator".takeIf { comment.isLikedByCreator },
        ).joinToString(", ").replaceFirstChar(Char::uppercase)
        if (facts.isNotEmpty()) {
            Row(
                Modifier.padding(top = 4.dp), Arrangement.spacedBy(6.dp),
                Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_like), null, Modifier.size(14.dp), quiet)
                Text(facts, style = small, color = quiet)
            }
        }
        below()
    }
}

@Composable
private fun CommentText(comment: Comment, openLink: (String) -> Unit) {
    val linkColor = MaterialTheme.colorScheme.primary
    val text = remember(comment.id, linkColor) {
        AnnotatedString.fromHtml(comment.html, TextLinkStyles(SpanStyle(linkColor))) { link ->
            (link as? LinkAnnotation.Url)?.let { openLink(it.url) }
        }
    }
    var expanded by rememberSaveable(comment.id) { mutableStateOf(false) }
    var isCut by remember(comment.id) { mutableStateOf(false) }
    Text(
        text, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium,
        maxLines = if (expanded) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) isCut = it.hasVisualOverflow },
    )
    if (isCut) {
        SmallButton(if (expanded) "Show less" else "Show more") { expanded = !expanded }
    }
}

/** In line with the text above it. */
@Composable
private fun SmallButton(text: String, onClick: () -> Unit) = Text(
    text,
    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 12.dp),
    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
)

private fun open(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // Without a browser there is nowhere to go.
    }
}

/** A moment in the video, as in &t=83 or &t=83s. */
private val TIME = Regex("[?&]t=(\\d+)")
