package io.github.mateotomas2.numinos.launcher

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** A few good models, how hard to think and, one step further, every other model. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(chat: ChatViewModel, onClose: () -> Unit) {
    var page by remember { mutableStateOf(R.string.model) }
    LaunchedEffect(Unit) { chat.refreshCatalog() }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetTitle(page, onBack = { page = R.string.model }.takeIf { page != R.string.model })
        when (page) {
            R.string.model -> MainPage(chat, onOpen = { page = it }, onClose)
            R.string.effort -> for (effort in chat.model.efforts) {
                Choice(effortName(effort), null, effort == chat.currentEffort) { chat.chooseEffort(effort); page = R.string.model }
            }
            else -> AllModels(chat, onClose)
        }
    }
}

@Composable
private fun MainPage(chat: ChatViewModel, onOpen: (Int) -> Unit, onClose: () -> Unit) = LazyColumn {
    val recommended = Model.recommended(available(chat))
    val shown = if (recommended.any { it.id == chat.model.id }) recommended else listOf(chat.model) + recommended
    items(shown) { model -> Choice(model.shortName, price(model), model.id == chat.model.id) { chat.choose(model); onClose() } }
    item {
        CatalogState(chat)
        HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        if (chat.model.efforts.isNotEmpty()) More(R.string.effort, chat.currentEffort?.let { effortName(it) }) { onOpen(R.string.effort) }
        More(R.string.more_models, null) { onOpen(R.string.more_models) }
    }
}

@Composable
private fun AllModels(chat: ChatViewModel, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    OutlinedTextField(
        query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        placeholder = { Text(stringResource(R.string.search)) }, singleLine = true, shape = RoundedCornerShape(16.dp),
    )
    CatalogState(chat)
    LazyColumn(Modifier.fillMaxHeight()) {
        items(available(chat).filter { query.trim().lowercase() in it.name.lowercase() }, key = { it.id }) { model ->
            Choice(model.name, price(model), model.id == chat.model.id) { chat.choose(model); onClose() }
        }
    }
}

/** With the privacy setting on, models that no private provider offers would only fail. */
private fun available(chat: ChatViewModel) = chat.catalog.filter { it.isPrivate || !chat.onlyPrivate }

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
private fun Choice(title: String, note: String?, isChosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onChoose).heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 10.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (note != null) Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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
private fun price(model: Model) =
    if (model.isFree) stringResource(R.string.free) else stringResource(R.string.price, model.inPrice, model.outPrice)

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
