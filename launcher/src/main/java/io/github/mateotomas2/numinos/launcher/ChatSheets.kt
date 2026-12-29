package io.github.mateotomas2.numinos.launcher

import android.icu.text.CompactDecimalFormat
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

/** A few good models, how to use the chosen one and, one step further, every other model. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(chat: ChatViewModel, onClose: () -> Unit) {
    var page by remember { mutableIntStateOf(R.string.model) }
    var kind by remember { mutableStateOf(chat.model.kind) }
    var risky by remember { mutableStateOf<Model?>(null) }
    fun choose(model: Model) {
        if (chat.onlyPrivate && !model.isPrivate) {
            risky = model
        } else {
            chat.choose(model)
            onClose()
        }
    }
    LaunchedEffect(Unit) { chat.refreshCatalog() }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetTitle(page, onBack = { page = R.string.model }.takeIf { page != R.string.model })
        if (page == R.string.model || page == R.string.more_models) KindTabs(kind) { kind = it }
        when (page) {
            R.string.model -> MainPage(chat, kind, onOpen = { page = it }, ::choose)
            R.string.more_models -> AllModels(chat, kind, ::choose)
            else -> {
                val values = optionValues(chat, page)
                LazyColumn {
                    items(values) { (value, label) ->
                        Choice(label ?: stringResource(R.string.automatic), null, null, value == optionValue(chat, page)) {
                            if (page == R.string.effort) value?.let(chat::chooseEffort) else chat.chooseOption(OPTIONS.getValue(page), value)
                            page = R.string.model
                        }
                    }
                }
            }
        }
    }
    risky?.let { model ->
        Question(
            model.shortName, stringResource(R.string.keeps_data_about), stringResource(R.string.use_anyway),
            onYes = { chat.choose(model); onClose() }, onClose = { risky = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KindTabs(chosen: Model.Kind, onChoose: (Model.Kind) -> Unit) =
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        for (kind in Model.Kind.entries) {
            SegmentedButton(
                kind == chosen, { onChoose(kind) }, SegmentedButtonDefaults.itemShape(kind.ordinal, Model.Kind.entries.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primary, activeContentColor = MaterialTheme.colorScheme.onPrimary,
                    inactiveContainerColor = Color.Transparent,
                ),
                icon = {},
            ) {
                Text(
                    stringResource(when (kind) { Model.Kind.TEXT -> R.string.text; Model.Kind.IMAGE -> R.string.image; Model.Kind.VIDEO -> R.string.video }),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

@Composable
private fun MainPage(chat: ChatViewModel, kind: Model.Kind, onOpen: (Int) -> Unit, onChoose: (Model) -> Unit) = LazyColumn {
    val recommended = Model.recommended(chat.catalog, kind)
    val isCurrent = chat.model.kind == kind
    val shown = if (!isCurrent || recommended.any { it.id == chat.model.id }) recommended else listOf(chat.model) + recommended
    items(shown) { ModelChoice(it, it.shortName, it.id == chat.model.id, onChoose) }
    item {
        CatalogState(chat)
        HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        if (isCurrent) {
            for (option in listOf(R.string.effort) + OPTIONS.keys) {
                val values = optionValues(chat, option)
                if (values.any { it.first != null }) {
                    val current = optionValue(chat, option)
                    More(option, values.find { it.first == current }?.second ?: stringResource(R.string.automatic)) { onOpen(option) }
                }
            }
            chat.estimate?.let { Quiet(stringResource(R.string.next_costs, about(it)), Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
        }
        More(R.string.more_models, null) { onOpen(R.string.more_models) }
    }
}

/** The names under which the choices for images and videos are saved. */
private val OPTIONS = linkedMapOf(R.string.shape to "shape", R.string.resolution to "resolution", R.string.duration to "seconds", R.string.sound to "sound")

/** Each value with its name. The null one leaves it to the model. */
@Composable
private fun optionValues(chat: ChatViewModel, option: Int): List<Pair<String?, String?>> {
    val model = chat.model
    return when (option) {
        R.string.effort -> model.efforts.map { it to effortName(it) }
        R.string.shape -> listOf(null to null) + model.shapes.map { it to it }
        R.string.resolution -> (if (model.usualResolution == null) listOf(null to null) else emptyList()) + model.resolutions.map { it to it }
        R.string.duration -> model.seconds.map { "$it" to stringResource(R.string.seconds, it) }
        else -> if (model.hasSound) listOf("true" to stringResource(R.string.yes), "false" to stringResource(R.string.no)) else emptyList()
    }
}

private fun optionValue(chat: ChatViewModel, option: Int) = when (option) {
    R.string.effort -> chat.currentEffort
    R.string.shape -> chat.shape
    R.string.resolution -> chat.resolution
    R.string.duration -> chat.seconds?.toString()
    else -> chat.withSound.toString()
}

@Composable
private fun AllModels(chat: ChatViewModel, kind: Model.Kind, onChoose: (Model) -> Unit) {
    var words by remember { mutableStateOf("") }
    var needs by remember { mutableStateOf(emptySet<Need>()) }
    var chosenOrder by remember { mutableStateOf(Order.NEWEST) }
    val order = if (chosenOrder.isFor(kind)) chosenOrder else Order.NEWEST
    val found = remember(chat.catalog, kind, words, needs, order) { chat.catalog.matching(kind, words, needs, order) }
    val list = rememberLazyListState()
    LaunchedEffect(kind, words, needs, order) { list.scrollToItem(0) }

    OutlinedTextField(
        words, { words = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        placeholder = { Text(stringResource(R.string.search)) }, singleLine = true, shape = RoundedCornerShape(16.dp),
    )
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        for (need in Need.entries.filter { it.isFor(kind) }) {
            FilterChip(
                need in needs, { needs = if (need in needs) needs - need else needs + need },
                { Text(needName(need), style = MaterialTheme.typography.bodyMedium) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        }
    }
    Row(Modifier.padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Quiet(pluralStringResource(R.plurals.models, found.size, found.size), Modifier.weight(1f))
        var isOpen by remember { mutableStateOf(false) }
        Box {
            TextButton({ isOpen = true }) { Text(orderName(order) + "  ▾", style = MaterialTheme.typography.bodyMedium) }
            DropdownMenu(isOpen, { isOpen = false }) {
                for (option in Order.entries.filter { it.isFor(kind) }) {
                    DropdownMenuItem({ Text(orderName(option), style = MaterialTheme.typography.bodyLarge) }, { chosenOrder = option; isOpen = false })
                }
            }
        }
    }
    CatalogState(chat)
    LazyColumn(Modifier.fillMaxHeight(), list) {
        items(found, key = { it.id }) { ModelChoice(it, it.name, it.id == chat.model.id, onChoose) }
    }
}

@Composable
private fun needName(need: Need) = stringResource(
    when (need) {
        Need.FREE -> R.string.free
        Need.PHOTOS -> R.string.need_photos
        Need.VIDEOS -> R.string.need_videos
        Need.TOOLS -> R.string.need_tools
        Need.THINKS -> R.string.need_thinks
        Need.SOUND -> R.string.need_sound
        Need.PRIVATE -> R.string.need_private
    },
)

@Composable
private fun orderName(order: Order) = stringResource(
    when (order) {
        Order.NEWEST -> R.string.order_newest
        Order.CHEAPEST -> R.string.order_cheapest
        Order.DEAREST -> R.string.order_dearest
        Order.SMARTEST -> R.string.order_smartest
        Order.LONGEST -> R.string.order_longest
    },
)

@Composable
private fun ModelChoice(model: Model, name: String, isChosen: Boolean, onChoose: (Model) -> Unit) =
    Choice(name, priceOf(model), factsOf(model), isChosen) { onChoose(model) }

@Composable
private fun priceOf(model: Model): String {
    val price = model.price ?: return stringResource(R.string.price_varies)
    return when {
        model.isFree -> stringResource(R.string.free)
        model.kind == Model.Kind.TEXT -> stringResource(R.string.price, dollars(model.inPrice!!), dollars(model.outPrice!!))
        model.kind == Model.Kind.IMAGE -> stringResource(R.string.price_image, dollars(price))
        else -> stringResource(R.string.price_second, dollars(price), model.usualResolution.orEmpty())
    }
}

@Composable
private fun factsOf(model: Model) = listOfNotNull(
    model.intelligence?.let { stringResource(R.string.fact_intelligence, it) },
    if (model.context > 0) stringResource(R.string.fact_context, CompactDecimalFormat.getInstance(LocalLocale.current.platformLocale, CompactDecimalFormat.CompactStyle.SHORT).format(model.context)) else null,
    if ("image" in model.inputs) stringResource(R.string.need_photos) else null,
    if ("video" in model.inputs) stringResource(R.string.need_videos) else null,
    if (model.canUseTools) stringResource(R.string.need_tools) else null,
    if (model.thinks) stringResource(R.string.need_thinks) else null,
    model.seconds.maxOrNull()?.let { stringResource(R.string.fact_seconds, it) },
    if (model.hasSound) stringResource(R.string.need_sound) else null,
    if (model.needsPhoto) stringResource(R.string.needs_photo) else null,
    if (!model.isPrivate) stringResource(R.string.keeps_data) else null,
).joinToString(" · ")

/** What this chat and this phone's key have cost. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpentSheet(chat: ChatViewModel, onOpenPage: (Uri) -> Unit, onClose: () -> Unit) {
    LaunchedEffect(Unit) { chat.refreshAccount() }
    val spent = spentIn(chat.messages)
    val number = NumberFormat.getInstance()
    @Composable
    fun Line(name: Int, value: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(stringResource(name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetTitle(R.string.spent, onBack = null)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Line(R.string.spent_chat, dollars(spent.dollars))
            Line(R.string.tokens_sent, number.format(spent.sent))
            if (spent.cached > 0) Line(R.string.tokens_cached, number.format(spent.cached))
            Line(R.string.tokens_received, number.format(spent.received))
            if (spent.thinking > 0) Line(R.string.tokens_thinking, number.format(spent.thinking))
            chat.account?.let { account ->
                HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Line(R.string.spent_total, dollars(account.spent))
                Line(R.string.spent_left, account.left?.let { dollars(it) } ?: stringResource(R.string.no_limit))
            }
            TextButton({ onOpenPage(Uri.parse("https://openrouter.ai/settings/keys")) }, Modifier.padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.change_limit), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Two decimals, or more when it is only a fraction of a cent. */
fun dollars(amount: Double): String = NumberFormat.getInstance().run {
    minimumFractionDigits = 2
    maximumFractionDigits = if (amount < 0.1) 4 else 2
    if (amount > 0 && amount < 0.0001) "< ${format(0.0001)} $" else "${format(amount)} $"
}

/** For guesses, which don't deserve so many decimals. */
fun about(amount: Double) = dollars(if (amount < 0.01) amount else Math.round(amount * 100) / 100.0)

@Composable
fun Question(title: String, text: String, yes: String, onYes: () -> Unit, onClose: () -> Unit) = AlertDialog(
    onClose,
    confirmButton = { TextButton({ onClose(); onYes() }) { Text(yes, style = MaterialTheme.typography.bodyLarge) } },
    dismissButton = { TextButton(onClose) { Text(stringResource(android.R.string.cancel), style = MaterialTheme.typography.bodyLarge) } },
    title = { Text(title, style = MaterialTheme.typography.titleLarge) },
    text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
)

@Composable
private fun CatalogState(chat: ChatViewModel) {
    val message = chat.catalogError ?: if (chat.catalog.isEmpty()) stringResource(R.string.loading_models) else return
    Text(message, Modifier.padding(24.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

/** What leaves the phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySheet(chat: ChatViewModel, onClose: () -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetTitle(R.string.privacy, onBack = null)
        LazyColumn {
            item {
                Toggle(stringResource(R.string.only_private), chat.onlyPrivate, chat::shareOnlyPrivately) { Switch(it, null) }
                if (chat.apps.workProfile != null) Toggle(stringResource(R.string.include_work), chat.includeWork, chat::shareWork) { Switch(it, null) }
                val context = LocalContext.current
                Toggle(stringResource(R.string.share_usage), chat.sharesUsage, { on ->
                    chat.shareUsage(on)
                    if (on && !Usage(context).isAllowed) Usage.openSettings(context)
                }) { Switch(it, null) }
                Column(Modifier.padding(vertical = 12.dp)) {
                    Quiet(stringResource(R.string.share_sections), Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
                    for (section in Section.entries.filter { it.isPrivate }) {
                        Toggle(stringResource(section.label), section in chat.sections, { chat.share(section, it) }) { Switch(it, null) }
                    }
                }
                Text(
                    stringResource(R.string.apps_to_send), Modifier.padding(start = 24.dp, top = 20.dp, bottom = 4.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(chat.candidates, key = { it.key }) { app ->
                val label = if (app.isWork) stringResource(R.string.app_work, app.label) else app.label
                Toggle(label, app.key !in chat.excluded, { chat.share(app, it) }) { Checkbox(it, null) }
            }
        }
    }

@Composable
private fun SheetTitle(title: Int, onBack: (() -> Unit)?) = Row(Modifier.heightIn(min = 48.dp).padding(start = if (onBack == null) 24.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
    if (onBack != null) IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun Choice(title: String, note: String?, facts: String?, isChosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onChoose).heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 10.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
        if (!facts.isNullOrEmpty()) Text(facts, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (isChosen) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(22.dp))
}

@Composable
private fun More(title: Int, value: String?, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 56.dp).padding(horizontal = 24.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    if (value != null) Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    Icon(painterResource(R.drawable.ic_chevron), null, Modifier.padding(start = 8.dp).size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Toggle(title: String, isOn: Boolean, onChange: (Boolean) -> Unit, control: @Composable (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(isOn, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 52.dp).padding(horizontal = 24.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(title, Modifier.weight(1f).padding(end = 16.dp), style = MaterialTheme.typography.bodyLarge)
    control(isOn)
}

@Composable
fun effortName(effort: String) = when (effort) {
    "max" -> stringResource(R.string.effort_max)
    "xhigh" -> stringResource(R.string.effort_xhigh)
    "high" -> stringResource(R.string.effort_high)
    "medium" -> stringResource(R.string.effort_medium)
    "low" -> stringResource(R.string.effort_low)
    "minimal" -> stringResource(R.string.effort_minimal)
    "none" -> stringResource(R.string.effort_none)
    else -> effort
}
