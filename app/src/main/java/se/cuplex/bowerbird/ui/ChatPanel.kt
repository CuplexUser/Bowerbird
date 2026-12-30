package se.cuplex.bowerbird.ui

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.Settings
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.ChatMessage
import se.cuplex.bowerbird.model.ChatRole

/** How the user can write in the chat of a site. */
internal class ChatWriter(
    /** False when the user has to connect an account first. */
    val isReady: Boolean,
    val siteName: String,
    val connect: () -> Unit,
    /** Returns what went wrong, or null when the message was sent. */
    val send: suspend (videoId: String, text: String) -> String?,
)

/** The messages of the current chat. They stay when the panel is closed for a moment. */
internal class ChatViewModel : ViewModel() {
    val messages = mutableStateListOf<ChatMessage>()
    var status by mutableStateOf<String?>(null)
        private set
    private val ids = HashSet<String>()
    private var chat: String? = null

    suspend fun follow(chatKey: String, events: Flow<ChatEvent>, isReplay: Boolean) {
        if (chat != chatKey) clear()
        chat = chatKey
        status = if (messages.isEmpty()) "Connecting to the chat" else null
        try {
            events.collect {
                add(it)
                status = if (messages.isEmpty()) "No messages yet" else null
            }
            status = when {
                messages.isEmpty() -> "There is no chat here"
                isReplay -> null
                else -> "The chat has ended"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "The chat could not be loaded. ${errorText(e)}"
        }
    }

    private fun add(event: ChatEvent) {
        when (event) {
            is ChatEvent.Added -> if (ids.add(event.message.id)) messages += event.message
            is ChatEvent.Removed -> messages.removeAll { it.id == event.messageId }
            is ChatEvent.AuthorRemoved -> messages.removeAll { it.authorId == event.authorId }
            ChatEvent.Restarted -> clear()
        }
        if (messages.size > 600) messages.removeRange(0, 100)
    }

    private fun clear() {
        messages.clear()
        ids.clear()
    }
}

/** Splits what the user typed into the words to look for. */
internal fun hiddenWords(text: String): List<String> =
    text.split(',', '\n').map { it.trim().lowercase() }.filter(String::isNotEmpty)

internal fun ChatMessage.isHidden(words: List<String>, people: Set<String>): Boolean =
    authorId.isNotEmpty() && authorId in people ||
        words.isNotEmpty() && text.lowercase().let { said -> words.any { it in said } }

@Composable
internal fun ChatPanel(
    model: ChatViewModel,
    videoId: String,
    events: () -> Flow<ChatEvent>,
    settings: Settings,
    /** Null where nobody can write, as in recordings. */
    writer: ChatWriter?,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentEvents by rememberUpdatedState(events)
    LaunchedEffect(videoId, writer == null) {
        // There is no need to read along while nobody is looking.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.follow("$videoId ${writer == null}", currentEvents(), isReplay = writer == null)
        }
    }
    val words by settings.hiddenChatWords.collectAsStateWithLifecycle()
    val people by settings.hiddenChatPeople.collectAsStateWithLifecycle()
    val shown by remember {
        derivedStateOf {
            val hidden = hiddenWords(words)
            model.messages.filterNot { it.isHidden(hidden, people.keys) }.asReversed()
        }
    }
    var chosen by remember { mutableStateOf<ChatMessage?>(null) }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Messages(shown, model.status, Modifier.weight(1f)) { chosen = it }
        if (writer != null) ChatInput(writer, videoId) { shown.map { it.author } }
    }
    chosen?.let { message ->
        MessageMenu(
            message, onDismiss = { chosen = null },
            onHideAuthor = {
                settings.setHiddenChatPeople(people + (message.authorId to message.author))
            },
        )
    }
}

@Composable
private fun Messages(
    messages: List<ChatMessage>,
    status: String?,
    modifier: Modifier,
    onMessage: (ChatMessage) -> Unit,
) = Box(modifier.fillMaxWidth()) {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    // Reading older messages holds the list still until the user goes back to the newest.
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(list.isScrollInProgress) {
        if (!list.isScrollInProgress) {
            following = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 40
        }
    }
    LaunchedEffect(messages.firstOrNull()?.id, status) {
        if (following && !list.isScrollInProgress) list.scrollToItem(0)
    }
    LazyColumn(Modifier.fillMaxSize(), list, reverseLayout = true) {
        if (status != null) {
            item(key = "status") {
                Text(
                    status, Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(messages, key = { it.id }) { ChatLine(it) { onMessage(it) } }
    }
    if (!following && messages.isNotEmpty()) {
        FilledTonalButton(
            {
                following = true
                scope.launch { list.scrollToItem(0) }
            },
            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
        ) {
            Icon(painterResource(R.drawable.ic_down), null, Modifier.size(18.dp))
            Text("Newest messages", Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun ChatLine(message: ChatMessage, onClick: () -> Unit) {
    val paid = message.paidAmount
    val colors = MaterialTheme.colorScheme
    val nameColor = when (message.role) {
        ChatRole.OWNER, ChatRole.MODERATOR -> colors.tertiary
        ChatRole.MEMBER -> colors.secondary
        ChatRole.VIEWER -> colors.primary
    }
    val pictures = message.parts.mapNotNull { it.imageUrl }.distinct()
    val content = remember(pictures) {
        pictures.associateWith { url ->
            InlineTextContent(Placeholder(1.6.em, 1.6.em, PlaceholderVerticalAlign.TextCenter)) {
                AsyncImage(url, it, Modifier.fillMaxSize())
            }
        }
    }
    val base = Modifier.fillMaxWidth().clickable(onClickLabel = "Options", onClick = onClick)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(nameColor, fontWeight = FontWeight.Medium)) {
                append(message.author)
                if (message.role == ChatRole.OWNER) append(" (host)")
                if (message.role == ChatRole.MODERATOR) append(" (moderator)")
            }
            if (paid != null) append(" $paid")
            append("  ")
            message.parts.forEach { part ->
                if (part.imageUrl == null) {
                    append(part.text)
                } else {
                    appendInlineContent(part.imageUrl!!, part.text.ifEmpty { "picture" })
                }
            }
        },
        if (paid == null) {
            base.padding(horizontal = 16.dp, vertical = 4.dp)
        } else {
            base.padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
                .background(colors.tertiaryContainer).padding(12.dp)
        },
        style = MaterialTheme.typography.bodyMedium,
        inlineContent = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageMenu(message: ChatMessage, onDismiss: () -> Unit, onHideAuthor: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                "${message.author}: ${message.text}",
                Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), maxLines = 4,
            )
            MenuItem(R.drawable.ic_copy, "Copy message") {
                scope.launch {
                    clipboard.setClipEntry(
                        ClipEntry(ClipData.newPlainText("Chat message", message.text)),
                    )
                    onDismiss()
                }
            }
            if (message.authorId.isNotEmpty()) {
                MenuItem(R.drawable.ic_block, "Hide messages from ${message.author}") {
                    onHideAuthor()
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun ChatInput(
    writer: ChatWriter,
    videoId: String,
    /** Who wrote something, the latest first. */
    authors: () -> List<String>,
) {
    if (!writer.isReady) {
        TextButton(writer.connect, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text("Connect ${writer.siteName} to write in the chat")
        }
        return
    }
    val scope = rememberCoroutineScope()
    var text by rememberSaveable(videoId, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    val mention = text.mention()
    // New messages don't change the names, so they stay in place for the finger.
    val names = remember(mention) { mention?.let { matchingNames(it, authors()) }.orEmpty() }
    var note by remember(videoId) { mutableStateOf<String?>(null) }
    var sending by remember(videoId) { mutableStateOf(false) }
    val send = send@{
        val message = text.text.trim()
        if (message.isEmpty() || sending) return@send
        sending = true
        note = null
        scope.launch {
            val problem = writer.send(videoId, message)
            sending = false
            note = problem ?: "Sent. It shows up here in a few seconds."
            if (problem == null) text = TextFieldValue()
        }
    }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        note?.let {
            Text(
                it, Modifier.padding(start = 16.dp, bottom = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (names.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                names.forEach { name ->
                    SuggestionChip(
                        {
                            val new = text.withMention(name)
                            if (new.text.length <= MAX_MESSAGE) text = new
                        },
                        { Text("@$name") },
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                text,
                {
                    text = it.copy(it.text.take(MAX_MESSAGE))
                    note = null
                },
                Modifier.weight(1f), placeholder = { Text("Write in the chat") },
                maxLines = 3, shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(
                    KeyboardCapitalization.Sentences, imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions { send() },
            )
            Box(Modifier.size(48.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                if (sending) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                } else {
                    IconButton({ send() }, enabled = text.text.isNotBlank()) {
                        Icon(painterResource(R.drawable.ic_send), "Send")
                    }
                }
            }
        }
    }
}

/** The most that YouTube and Rumble accept. */
private const val MAX_MESSAGE = 200
