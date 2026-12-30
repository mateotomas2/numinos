package io.github.mateotomas2.numinos.launcher

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** The links in [content] first show where they really go, as the model can write anything, even in a link with another name. */
@Composable
fun AskingLinks(onOpen: (Uri) -> Unit, content: @Composable () -> Unit) {
    var asked by remember { mutableStateOf<String?>(null) }
    val asking = remember {
        object : UriHandler {
            override fun openUri(uri: String) {
                asked = shownAddress(uri)
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides asking, content)
    asked?.let { LinkSheet(it, onOpen, onClose = { asked = null }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinkSheet(address: String, onOpen: (Uri) -> Unit, onClose: () -> Unit) {
    val page = pageOf(address)
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp), Arrangement.spacedBy(8.dp)) {
            Text(stringResource(if (page != null) R.string.link_open else R.string.link_strange), style = MaterialTheme.typography.titleLarge)
            Text(address, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge)
            if (page != null) {
                Button({ onClose(); onOpen(page) }, Modifier.padding(top = 8.dp).fillMaxWidth()) {
                    Text(stringResource(R.string.open), style = MaterialTheme.typography.titleMedium)
                }
            }
            TextButton(onClose, Modifier.fillMaxWidth()) { Text(stringResource(R.string.go_back), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

/** Letters that can't be seen, as those that turn the text around, would make it look like another. */
internal fun shownAddress(link: String): String {
    val address = if (link.startsWith("www.", ignoreCase = true)) "https://$link" else link
    return address.map { if (it.category == CharCategory.FORMAT || it.category == CharCategory.CONTROL) Uri.encode(it.toString()) else it.toString() }.joinToString("")
}

/** Only web pages. Other links could open any app, with anything. */
internal fun pageOf(address: String): Uri? = Uri.parse(address).normalizeScheme().takeIf { it.scheme in listOf("http", "https") && !it.host.isNullOrEmpty() }
