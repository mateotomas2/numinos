package io.github.mateotomas2.numinos.launcher

import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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

@Composable
private fun LinkSheet(address: String, onOpen: (Uri) -> Unit, onClose: () -> Unit) {
    val page = pageOf(address)
    if (page != null) return Question(stringResource(R.string.link_open), address, stringResource(R.string.open), { onOpen(page) }, onClose)
    MenuSheet(R.string.link_strange, onClose) { leave ->
        Text(address, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)
        Choice(stringResource(R.string.go_back)) { leave {} }
    }
}

/** Letters that can't be seen, as those that turn the text around, would make it look like another. */
internal fun shownAddress(link: String): String {
    val address = if (link.startsWith("www.", ignoreCase = true)) "https://$link" else link
    return address.map { if (it.category == CharCategory.FORMAT || it.category == CharCategory.CONTROL) Uri.encode(it.toString()) else it.toString() }.joinToString("")
}

/** Only web pages. Other links could open any app, with anything. */
internal fun pageOf(address: String): Uri? = Uri.parse(address).normalizeScheme().takeIf { it.scheme in listOf("http", "https") && !it.host.isNullOrEmpty() }
