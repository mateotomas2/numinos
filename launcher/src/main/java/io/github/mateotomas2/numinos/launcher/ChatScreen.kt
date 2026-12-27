package io.github.mateotomas2.numinos.launcher

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState

@Composable
fun ChatScreen(chat: ChatViewModel, onBack: () -> Unit, onOpenPage: (Uri) -> Unit) {
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            TopBar(chat, onBack, onPrivacy = { sheet = "privacy" })
            if (!chat.isConnected) {
                Connect(chat, onOpenPage)
            } else {
                Conversation(chat, Modifier.weight(1f))
                Composer(chat, onChooseModel = { sheet = "model" })
            }
        }
    }
    when (sheet) {
        "model" -> ModelSheet(chat, onClose = { sheet = null })
        "privacy" -> PrivacySheet(chat, onClose = { sheet = null })
    }
}

@Composable
private fun TopBar(chat: ChatViewModel, onBack: () -> Unit, onPrivacy: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
        Text(stringResource(R.string.chat), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
        if (!chat.isConnected) return@Row
        Box {
            IconButton({ isOpen = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more_options)) }
            DropdownMenu(isOpen, { isOpen = false }) {
                @Composable
                fun Option(name: Int, action: () -> Unit) =
                    DropdownMenuItem({ Text(stringResource(name), style = MaterialTheme.typography.bodyLarge) }, { isOpen = false; action() })
                Option(R.string.new_chat, chat::newChat)
                Option(R.string.privacy, onPrivacy)
                Option(R.string.disconnect, chat::disconnect)
                if (chat.cost > 0) {
                    Text(
                        stringResource(R.string.chat_cost, chat.cost),
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun Connect(chat: ChatViewModel, onOpenPage: (Uri) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(stringResource(R.string.organize_about), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        Button({ onOpenPage(chat.startSignIn()) }) { Text(stringResource(R.string.connect), style = MaterialTheme.typography.titleMedium) }
        if (chat.isWaitingForCode) {
            Text(stringResource(R.string.paste_code), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp))
            Button({ chat.useCode(code) }, enabled = code.isNotBlank() && !chat.isWorking) {
                Text(stringResource(if (chat.isWorking) R.string.connecting else R.string.use_code), style = MaterialTheme.typography.titleMedium)
            }
        }
        chat.error?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

@Composable
private fun Conversation(chat: ChatViewModel, modifier: Modifier) {
    val items by remember { derivedStateOf { chatItems(chat.messages, chat.partial, chat.isWorking) } }
    if (items.isEmpty() && chat.error == null) return Welcome(chat, modifier)
    val list = rememberLazyListState()
    // Upside down, so the newest text stays in view while it grows, unless you scroll up to read.
    LaunchedEffect(chat.messages.count { it.text("role") == "user" }) { list.scrollToItem(0) }
    LazyColumn(
        modifier.fillMaxWidth(),
        list,
        PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Top),
    ) {
        chat.error?.let { item("error") { Failed(it, chat::retry) } }
        items(items.size, key = { items.lastIndex - it }) { Item(items[items.lastIndex - it], chat) }
    }
}

@Composable
private fun Welcome(chat: ChatViewModel, modifier: Modifier) = Column(
    modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
    Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    Text(stringResource(R.string.chat_welcome), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.headlineSmall)
    for (suggestion in stringArrayResource(R.array.chat_suggestions)) {
        Surface({ chat.send(suggestion) }, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer) {
            Text(suggestion, Modifier.padding(horizontal = 20.dp, vertical = 14.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Item(item: ChatItem, chat: ChatViewModel) = when (item) {
    is ChatItem.Mine -> Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
        Surface(Modifier.widthIn(max = 300.dp), RoundedCornerShape(22.dp), MaterialTheme.colorScheme.surfaceContainer) {
            SelectionContainer { Text(item.text, Modifier.padding(horizontal = 18.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyLarge) }
        }
    }
    is ChatItem.Reply -> Column {
        SelectionContainer {
            val body = MaterialTheme.typography.bodyLarge
            Markdown(
                rememberMarkdownState(item.markdown, retainState = true), // Otherwise it blinks each time more text arrives.
                typography = markdownTypography(
                    h1 = MaterialTheme.typography.titleLarge, h2 = MaterialTheme.typography.titleLarge,
                    h3 = MaterialTheme.typography.titleMedium, text = body, paragraph = body, ordered = body, bullet = body, list = body,
                ),
            )
        }
        if (item.wasStopped) Quiet(stringResource(R.string.stopped), Modifier.padding(top = 6.dp))
    }
    is ChatItem.Thinking -> Expandable(
        title = when {
            item.isRunning -> stringResource(R.string.thinking)
            item.seconds > 0 -> stringResource(R.string.thought_for, item.seconds)
            else -> stringResource(R.string.thought)
        },
        details = listOf(item.text).filter { it.isNotEmpty() },
        isRunning = item.isRunning,
    )
    is ChatItem.Step -> Expandable(
        title = item.title ?: stringResource(
            when (item.tool) {
                "set_categories" -> R.string.tool_set_running
                "rename_category" -> R.string.tool_rename_running
                "clear_categories" -> R.string.tool_clear_running
                else -> R.string.tool_other_running
            },
        ),
        details = item.lines,
        isRunning = item.title == null,
        icon = if (item.failed) R.drawable.ic_failed else R.drawable.ic_check,
    )
    is ChatItem.Changed -> Row(verticalAlignment = Alignment.CenterVertically) {
        Quiet(pluralStringResource(R.plurals.changed, item.count, item.count))
        when {
            item.wasUndone -> Quiet(" · " + stringResource(R.string.undone))
            item.isLast && chat.canUndo && !chat.isWorking ->
                TextButton(chat::undo) { Text(stringResource(R.string.undo), style = MaterialTheme.typography.bodyMedium) }
        }
    }
    ChatItem.Waiting -> Expandable(stringResource(R.string.working), emptyList(), isRunning = true)
}

/** One line about something the model did. Tap it to see the details. */
@Composable
private fun Expandable(title: String, details: List<String>, isRunning: Boolean, icon: Int? = null) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (isOpen) 90f else 0f)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = details.isNotEmpty()) { isOpen = !isOpen }.heightIn(min = 40.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            if (isRunning) {
                CircularProgressIndicator(Modifier.size(16.dp), quiet, strokeWidth = 1.5.dp)
            } else if (icon != null) {
                Icon(painterResource(icon), null, Modifier.size(18.dp), quiet)
            }
            Quiet(title, if (isRunning) Modifier.weight(1f, fill = false).breathing() else Modifier.weight(1f, fill = false))
            if (details.isNotEmpty()) Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp).rotate(turn), quiet)
        }
        AnimatedVisibility(isOpen) {
            Row(Modifier.padding(top = 4.dp).height(IntrinsicSize.Min)) {
                Spacer(Modifier.padding(start = 8.dp, end = 16.dp).width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { details.forEach { Quiet(it) } }
                }
            }
        }
    }
}

@Composable
private fun Modifier.breathing(): Modifier {
    val strength by rememberInfiniteTransition().animateFloat(1f, 0.45f, infiniteRepeatable(tween(900), RepeatMode.Reverse))
    return alpha(strength)
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Failed(reason: String, onRetry: () -> Unit) = Column {
    Text(reason, style = MaterialTheme.typography.bodyLarge)
    TextButton(onRetry, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.retry), style = MaterialTheme.typography.bodyLarge) }
}

@Composable
private fun Composer(chat: ChatViewModel, onChooseModel: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(12.dp), RoundedCornerShape(28.dp), colors.surfaceContainer) {
        Column(Modifier.padding(8.dp)) {
            BasicTextField(
                text,
                { text = it },
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                maxLines = 6,
                cursorBrush = SolidColor(colors.onSurface),
                decorationBox = { field ->
                    if (text.isEmpty()) Text(stringResource(R.string.message_hint), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    field()
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(end = 12.dp)) {
                    Surface(onChooseModel, shape = CircleShape, color = colors.background) {
                        Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Text(
                                chat.model.shortName, Modifier.weight(1f, fill = false),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                            )
                            chat.currentEffort?.takeIf { chat.model.efforts.isNotEmpty() }?.let { Quiet(effortName(it)) }
                        }
                    }
                }
                val canSend = chat.isWorking || text.isNotBlank()
                Surface(
                    onClick = { if (chat.isWorking) chat.stop() else { chat.send(text); text = "" } },
                    enabled = canSend, shape = CircleShape, color = if (canSend) colors.primary else colors.background,
                ) {
                    Icon(
                        painterResource(if (chat.isWorking) R.drawable.ic_stop else R.drawable.ic_send),
                        stringResource(if (chat.isWorking) R.string.stop else R.string.send),
                        Modifier.padding(10.dp),
                        if (canSend) colors.onPrimary else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
