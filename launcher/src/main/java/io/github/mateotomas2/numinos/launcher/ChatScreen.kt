package io.github.mateotomas2.numinos.launcher

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@Composable
fun ChatScreen(chat: ChatViewModel, onOpenPage: (Uri) -> Unit, onShowActions: (App) -> Unit, onAllow: (Access) -> Unit) {
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    fun close() = scope.launch { drawer.close() }

    // Also while you drag it in, not only once it is open.
    LaunchedEffect(drawer.targetValue) {
        if (drawer.targetValue == DrawerValue.Open) {
            keyboard?.hide()
            chat.refreshChats()
        }
    }
    LaunchedEffect(Unit) { chat.refreshChats() }
    ModalNavigationDrawer(
        drawerContent = { ChatList(chat, onClose = ::close) },
        drawerState = drawer,
        gesturesEnabled = chat.isConnected,
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                TopBar(chat, onChats = { scope.launch { drawer.open() } }, onSheet = { sheet = it })
                if (!chat.isConnected) {
                    Connect(chat, onOpenPage)
                } else {
                    Conversation(chat, onShowActions, onAllow, Modifier.weight(1f))
                    Composer(chat, onChooseModel = { sheet = "model" })
                }
            }
        }
    }
    BackHandler(drawer.isOpen) { close() }
    when (sheet) {
        "model" -> ModelSheet(chat, onClose = { sheet = null })
        "privacy" -> PrivacySheet(chat, onClose = { sheet = null })
        "spent" -> SpentSheet(chat, onOpenPage, onClose = { sheet = null })
    }
}

@Composable
private fun ChatList(chat: ChatViewModel, onClose: () -> Unit) = ModalDrawerSheet(
    drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp), drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer,
) {
    var asked by remember { mutableStateOf<ChatStore.Summary?>(null) }
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun Entry(title: String, note: String?, isOpen: Boolean, onHold: (() -> Unit)?, isNew: Boolean = false, onClick: () -> Unit) = Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(20.dp))
            .background(if (isOpen) MaterialTheme.colorScheme.card else Color.Transparent)
            .combinedClickable(onLongClick = onHold, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        val weight = if (isNew) FontWeight.SemiBold else null
        Text(title, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (note != null) Quiet(note)
    }

    Text(stringResource(R.string.chats), Modifier.padding(horizontal = 28.dp, vertical = 20.dp), style = MaterialTheme.typography.titleLarge)
    Entry("+  " + stringResource(R.string.new_chat), null, isOpen = false, onHold = null) { chat.newChat(); onClose() }
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        items(chat.chats, key = { it.id }) { saved ->
            val date = DateUtils.getRelativeTimeSpanString(saved.changedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            val isNew = saved.id in chat.unseen
            val note = when {
                chat.isAsking(saved.id) -> stringResource(R.string.asking)
                chat.isWorking(saved.id) -> stringResource(R.string.answering)
                isNew -> stringResource(R.string.new_answer)
                else -> date
            }
            Entry(saved.title, note, saved.id == chat.chatId, onHold = { asked = saved }, isNew) { chat.open(saved.id); onClose() }
        }
    }
    asked?.let { saved ->
        Question(
            stringResource(R.string.delete_chat), saved.title, stringResource(R.string.delete),
            onYes = { chat.delete(saved.id) }, onClose = { asked = null },
        )
    }
}

@Composable
private fun TopBar(chat: ChatViewModel, onChats: () -> Unit, onSheet: (String) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (chat.isConnected) IconButton(onChats) {
            BadgedBox({ if ((chat.unseen - chat.chatId).isNotEmpty()) Badge(containerColor = MaterialTheme.colorScheme.primary) }) {
                Icon(painterResource(R.drawable.ic_menu), stringResource(R.string.chats))
            }
        }
        Text(stringResource(R.string.chat), Modifier.weight(1f).padding(start = if (chat.isConnected) 8.dp else 16.dp), style = MaterialTheme.typography.titleLarge)
        if (!chat.isConnected) return@Row
        Surface({ onSheet("spent") }, shape = CircleShape, color = MaterialTheme.colorScheme.card) {
            Text(
                dollars(spentIn(chat.messages).dollars), Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
        }
        IconButton(chat::newChat, enabled = chat.messages.isNotEmpty()) { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.new_chat)) }
        IconButton({ isOpen = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more_options)) }
    }
    if (isOpen) {
        MenuSheet(R.string.more_options, onClose = { isOpen = false }) { leave ->
            Choice(stringResource(R.string.privacy)) { leave { onSheet("privacy") } }
            Choice(stringResource(R.string.disconnect)) { leave(chat::disconnect) }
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
        MainButton(stringResource(R.string.connect)) { onOpenPage(chat.startSignIn()) }
        if (chat.isWaitingForCode) {
            Text(stringResource(R.string.paste_code), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            Field(code, { code = it }, MaterialTheme.colorScheme.surfaceContainer)
            MainButton(stringResource(if (chat.isWorking) R.string.connecting else R.string.use_code), enabled = code.isNotBlank() && !chat.isWorking) { chat.useCode(code) }
        }
        chat.error?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

@Composable
private fun Conversation(chat: ChatViewModel, onShowActions: (App) -> Unit, onAllow: (Access) -> Unit, modifier: Modifier) {
    val items by remember { derivedStateOf { chatItems(chat.messages, chat.partial, chat.making, chat.isWorking, chat.asking) } }
    if (items.isEmpty() && chat.error == null) return Welcome(chat, modifier)
    val list = key(chat.chatId) { rememberLazyListState() }
    // Upside down, so the newest text stays in view while it grows, unless you scroll up to read.
    LaunchedEffect(chat.messages.count { it.text("role") == "user" }) { list.scrollToItem(0) }
    // Otherwise it stays with the item it had at the bottom, and the new ones are left below.
    val count = items.size
    SideEffect { if (count > 0 && Snapshot.withoutReadObservation { !list.canScrollBackward }) list.requestScrollToItem(0) }
    LazyColumn(
        modifier.fillMaxWidth(),
        list,
        PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Top),
    ) {
        chat.error?.let { item("error") { Failed(it, chat::retry) } }
        val many = items.size
        // Each one looks at the list as it is now, which can be shorter than when it was put on the screen.
        items(many, key = { many - 1 - it }) { i -> items.getOrNull(items.lastIndex - i)?.let { Item(it, chat, onShowActions, onAllow) } }
    }
}

@Composable
private fun Welcome(chat: ChatViewModel, modifier: Modifier) = Column(
    modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
    Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    Text(
        stringResource(
            when (chat.model.kind) {
                Model.Kind.TEXT -> R.string.chat_welcome
                Model.Kind.IMAGE -> R.string.image_welcome
                Model.Kind.VIDEO -> R.string.video_welcome
            },
        ),
        Modifier.padding(bottom = 12.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall,
    )
    if (!chat.model.canUseTools) return@Column
    for (suggestion in stringArrayResource(R.array.chat_suggestions)) {
        Surface({ chat.send(suggestion) }, shape = CircleShape, color = MaterialTheme.colorScheme.card) {
            Text(suggestion, Modifier.padding(horizontal = 20.dp, vertical = 14.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Item(item: ChatItem, chat: ChatViewModel, onShowActions: (App) -> Unit, onAllow: (Access) -> Unit) = when (item) {
    is ChatItem.Mine -> Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.End) {
        if (item.media.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                item.media.forEach { Picture(chat.media(it), Modifier.size(132.dp), ContentScale.Crop) }
            }
        }
        if (item.text.isNotEmpty()) {
            Surface(Modifier.widthIn(max = 300.dp), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer) {
                SelectionContainer { Text(item.text, Modifier.padding(horizontal = 18.dp, vertical = 12.dp), style = reading) }
            }
        }
    }
    is ChatItem.Made -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { item.media.forEach { Made(chat.media(it), chat) } }
    is ChatItem.Making -> Expandable(
        stringResource(if (item.kind == Model.Kind.VIDEO) R.string.making_video else R.string.making_image), emptyList(), isRunning = true,
    )
    is ChatItem.Reply -> Column {
        SelectionContainer {
            val body = reading
            val title = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
            Markdown(
                rememberMarkdownState(item.markdown, retainState = true), // Otherwise it blinks each time more text arrives.
                typography = markdownTypography(
                    h1 = title, h2 = title, h3 = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    text = body, paragraph = body, ordered = body, bullet = body, list = body,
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
    is ChatItem.Cards -> Cards(item.apps, chat, onShowActions)
    is ChatItem.Step -> Expandable(
        title = item.title ?: stringResource(
            when (item.tool) {
                CategoryTools.LIST -> R.string.tool_list_running
                CategoryTools.USAGE -> R.string.tool_usage_running
                "set_categories" -> R.string.tool_set_running
                "rename_category" -> R.string.tool_rename_running
                "clear_categories" -> R.string.tool_clear_running
                "order_categories" -> R.string.tool_order_running
                CategoryTools.SHOW -> R.string.tool_show_running
                else -> Section.of(item.tool)?.running(item.tool) ?: R.string.tool_other_running
            },
        ),
        details = item.lines,
        isRunning = item.title == null,
        icon = if (item.failed) R.drawable.ic_failed else R.drawable.ic_check,
    )
    is ChatItem.Changed -> Row(verticalAlignment = Alignment.CenterVertically) {
        val apps = item.apps?.let { if (it == 0) stringResource(R.string.order_changed) else pluralStringResource(R.plurals.changed, it, it) }
        val undone = if (item.wasUndone) stringResource(if (item.isPartly) R.string.undone_partly else R.string.undone) else null
        val parts = listOfNotNull(apps) + item.sections.map { stringResource(it.changed) } + listOfNotNull(undone)
        Quiet(parts.joinToString(" · "), Modifier.weight(1f, fill = false))
        when {
            item.wasUndone -> {}
            item.isLast && chat.canUndo && !chat.isWorking ->
                TextButton(chat::undo) { Text(stringResource(R.string.undo), style = MaterialTheme.typography.bodyMedium) }
        }
    }
    ChatItem.Waiting -> Expandable(stringResource(R.string.working), emptyList(), isRunning = true)
    is ChatItem.Ask -> Ask(item.access, chat, onAllow)
}

/** What the model wants to use, where it goes and your answer. */
@Composable
private fun Ask(access: Access, chat: ChatViewModel, onAllow: (Access) -> Unit) = Surface(
    Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer,
) {
    val context = LocalContext.current
    // Another question may come in the same place, and a second tap was not for it.
    var isReady by remember(access) { mutableStateOf(false) }
    LaunchedEffect(access) {
        delay(500)
        isReady = true
    }
    Column(Modifier.padding(20.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(access.question), style = MaterialTheme.typography.titleMedium)
        Quiet(stringResource(R.string.ask_where, chat.model.name))
        if (!chat.onlyPrivate || !chat.model.isPrivate) Quiet(stringResource(R.string.ask_kept))
        if (access == Access.JOURNAL) Quiet(stringResource(R.string.ask_journal_about))
        if (access == Access.USAGE && !Usage(context).isAllowed) Quiet(stringResource(R.string.ask_usage_about))
        MainButton(stringResource(R.string.ask_yes), Modifier.padding(top = 8.dp)) { if (isReady) onAllow(access) }
        TextButton({ if (isReady) chat.decide(access, false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.ask_no), style = MaterialTheme.typography.titleMedium) }
    }
}

/** Tap an app to open its Android page, where you can uninstall it. */
@Composable
private fun Cards(cards: List<AppCard>, chat: ChatViewModel, onShowActions: (App) -> Unit) = Surface(
    Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer,
) {
    val context = LocalContext.current
    Column(Modifier.padding(vertical = 6.dp)) {
        for (card in cards) {
            val app = chat.apps.all.find { it.key == card.key }
            val isGone = app == null && chat.apps.all.isNotEmpty()
            Row(
                Modifier.fillMaxWidth().clickable(enabled = app != null) { app?.let(onShowActions) }
                    .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterVertically,
            ) {
                val icon by produceState<ImageBitmap?>(null, app) {
                    value = app?.let { withContext(Dispatchers.IO) { context.iconOf(it)?.toBitmap(144, 144)?.asImageBitmap() } }
                }
                Box(Modifier.size(40.dp)) { icon?.let { Image(it, null) } }
                Column(Modifier.weight(1f).alpha(if (isGone) 0.5f else 1f)) {
                    Text(card.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    val note = if (isGone) stringResource(R.string.not_installed) else card.note
                    if (note.isNotEmpty()) Quiet(note)
                }
                if (app != null) Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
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

/** A little bolder than the menus, as there is more to read. */
private val reading @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Failed(reason: String, onRetry: () -> Unit) = Column {
    Text(reason, style = MaterialTheme.typography.bodyLarge)
    TextButton(onRetry, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.retry), style = MaterialTheme.typography.bodyLarge) }
}

@Composable
private fun Composer(chat: ChatViewModel, onChooseModel: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(chat.start) {
        if (text.isBlank()) text = chat.start ?: return@LaunchedEffect
        chat.start = null
    }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(12.dp), RoundedCornerShape(28.dp), colors.surfaceContainer) {
        Column(Modifier.padding(8.dp)) {
            Drafts(chat, onChooseModel)
            BasicTextField(
                text,
                { text = it },
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                textStyle = reading.copy(color = colors.onSurface),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                maxLines = 6,
                cursorBrush = SolidColor(colors.onSurface),
                decorationBox = { field ->
                    if (text.isEmpty()) {
                        val hint = when (chat.model.kind) {
                            Model.Kind.TEXT -> R.string.message_hint
                            Model.Kind.IMAGE -> R.string.image_hint
                            Model.Kind.VIDEO -> R.string.video_hint
                        }
                        Text(stringResource(hint), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    }
                    field()
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                AttachButton(chat)
                Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Surface(onChooseModel, shape = CircleShape, color = colors.card) {
                        // What doesn't fit next to the name goes away, before the name gets shorter.
                        FlowRow(
                            Modifier.heightIn(min = 44.dp).padding(horizontal = 16.dp).wrapContentHeight(), Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically, maxLines = 1,
                        ) {
                            Text(
                                chat.model.shortName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                            )
                            chat.estimate?.let { Quiet("≈ " + about(it)) }
                            chat.currentEffort?.takeIf { chat.model.efforts.isNotEmpty() }?.let { Quiet(effortName(it)) }
                        }
                    }
                }
                val canSend = chat.isWorking || (!chat.isAttaching && chat.obstacle == null && (text.isNotBlank() || chat.drafts.isNotEmpty()))
                Surface(
                    onClick = { if (chat.isWorking) chat.stop() else if (chat.send(text)) text = "" },
                    enabled = canSend, shape = CircleShape, color = if (canSend) colors.primary else colors.card,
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

/** What goes with the next message, and why it can't go to this model, if so. */
@Composable
private fun Drafts(chat: ChatViewModel, onChooseModel: () -> Unit) {
    if (chat.drafts.isNotEmpty() || chat.isAttaching) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            for (draft in chat.drafts) {
                Box {
                    Picture(draft, Modifier.size(84.dp), ContentScale.Crop)
                    Surface({ chat.detach(draft) }, Modifier.align(Alignment.TopEnd).padding(4.dp), shape = CircleShape) {
                        Icon(painterResource(R.drawable.ic_failed), stringResource(R.string.remove), Modifier.padding(4.dp).size(16.dp))
                    }
                }
            }
            if (chat.isAttaching) {
                CircularProgressIndicator(Modifier.padding(32.dp).size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 1.5.dp)
            }
        }
    }
    chat.attachError?.let { Quiet(it, Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
    chat.obstacle?.let { reason ->
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Quiet(stringResource(reason, chat.model.maxPhotos), Modifier.weight(1f))
            TextButton(onChooseModel) { Text(stringResource(R.string.change_model), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun AttachButton(chat: ChatViewModel) {
    var isOpen by remember { mutableStateOf(false) }
    var taken by rememberSaveable { mutableStateOf<String?>(null) } // Android may close the app while you are in the camera.
    val context = LocalContext.current
    fun onTaken(isDone: Boolean) {
        val file = File(taken ?: return)
        if (isDone) chat.attach(listOf(Media(file).uri(context)), file) else file.delete()
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture(), ::onTaken)
    val takeVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo(), ::onTaken)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { if (it.isNotEmpty()) chat.attach(it) }
    fun use(camera: ActivityResultLauncher<Uri>, file: File) {
        taken = file.path
        try {
            camera.launch(Media(file).uri(context))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_camera, Toast.LENGTH_SHORT).show()
        }
    }
    IconButton({ isOpen = true }, enabled = !chat.isAttaching) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.attach)) }
    if (isOpen) {
        MenuSheet(R.string.attach, onClose = { isOpen = false }) { leave ->
            Choice(stringResource(R.string.take_photo)) { leave { use(takePhoto, chat.newPhotoFile()) } }
            Choice(stringResource(R.string.take_video)) { leave { use(takeVideo, chat.newVideoFile()) } }
            Choice(stringResource(R.string.gallery)) { leave { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) } }
        }
    }
}

/** A photo, or the first moment of a video. Tap it to see it whole. */
@Composable
private fun Picture(media: Media, modifier: Modifier, scale: ContentScale) {
    val context = LocalContext.current
    val picture by produceState<ImageBitmap?>(null, media) { value = withContext(Dispatchers.IO) { media.thumbnail(1024) }?.asImageBitmap() }
    Box(
        modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable {
            show(context, Intent(Intent.ACTION_VIEW).setDataAndType(media.uri(context), media.type))
        },
        Alignment.Center,
    ) {
        picture?.let { Image(it, stringResource(if (media.isVideo) R.string.video else R.string.image), contentScale = scale) }
        if (media.isVideo) {
            Surface(shape = CircleShape) { Icon(painterResource(R.drawable.ic_play), null, Modifier.padding(8.dp).size(24.dp)) }
        }
    }
}

@Composable
private fun Made(media: Media, chat: ChatViewModel) = Column {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Picture(media, Modifier.heightIn(min = 120.dp, max = 420.dp), ContentScale.Fit)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
        Pill(stringResource(R.string.save)) {
            scope.launch {
                val message = try {
                    withContext(Dispatchers.IO) { media.saveToGallery(context.applicationContext) }
                    R.string.saved
                } catch (_: IOException) {
                    R.string.not_saved
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
        Pill(stringResource(R.string.share)) {
            val share = Intent(Intent.ACTION_SEND).setType(media.type).putExtra(Intent.EXTRA_STREAM, media.uri(context))
            share.clipData = ClipData.newRawUri(null, media.uri(context)) // Shows a preview.
            show(context, Intent.createChooser(share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
        }
        Pill(stringResource(R.string.use_in_message)) { chat.attachCopy(media) }
    }
}

private fun show(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_viewer, Toast.LENGTH_SHORT).show()
    }
}
