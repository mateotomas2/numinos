package io.github.mateotomas2.numinos.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** A chat that can also make images and videos and arrange the apps into categories, with a model of your choice through your own OpenRouter account. */
class ChatActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    private var letters = ""
    private val chat by viewModels<ChatViewModel>()
    private val changes by lazy { AppChanges(this, chat::refreshApps) }
    private val owner by lazy { OwnerCheck(this) }
    private val appActions by lazy { AppActions(this, ::open, chat::refreshApps, chat::refreshApps) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        letters = Look(this).letters
        if (savedInstanceState == null) {
            intent.getStringExtra(CHAT)?.let(chat::open)
            chat.start = intent.getStringExtra(START)
        }
        enableEdgeToEdge()
        // The recent apps don't show what you talk about.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false) else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            ChatTheme {
                // Going back only hides the chat, so an answer can go on.
                BackHandler { moveTaskToBack(true) }
                AskingLinks(::openPage) { ChatScreen(chat, onOpenPage = ::openPage, onShowActions = appActions::show, onAllow = ::allow) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (Look(this).letters != letters) recreate() // Changed in the settings meanwhile.
        chat.onShown()
        changes.start()
    }

    override fun onStop() {
        super.onStop()
        chat.onHidden()
        changes.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        owner.cancel()
    }

    /** The journal also needs your fingerprint, and Android asks for the screen time in its settings. */
    private fun allow(access: Access) {
        val id = chat.chatId
        when {
            access == Access.USAGE && !Usage(this).isAllowed -> Usage.openSettings(this)
            access == Access.JOURNAL && owner.isPossible -> owner.ask(R.string.journal, R.string.ask_journal_owner) {
                if (chat.chatId == id) chat.decide(access, true)
            }
            else -> chat.decide(access, true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(CHAT)?.let(chat::open) ?: chat.enter()
        chat.start = intent.getStringExtra(START)
    }

    private fun open(app: App) {
        appActions.withinLimit(app) {
            if (start(app)) Recents(getSharedPreferences("launcher", MODE_PRIVATE)).add(app) else chat.refreshApps()
        }
    }

    private fun openPage(page: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, page))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val CHAT = "chat"
        private const val START = "start"

        /** To go on writing what starts with [text]. */
        fun write(context: Context, text: String) = context.startActivity(Intent(context, ChatActivity::class.java).putExtra(START, text))

        /** A saved chat. */
        fun open(context: Context, id: String) = context.startActivity(Intent(context, ChatActivity::class.java).putExtra(CHAT, id))
    }
}

/** The home screen's colors and letter. */
@Composable
fun ChatTheme(content: @Composable () -> Unit) {
    val text = colorResource(R.color.text)
    val quiet = colorResource(R.color.text_quiet)
    val context = LocalContext.current
    val background = Color(context.tinted(R.attr.paper))
    val raised = Color(context.tinted(R.attr.raised))
    val card = Color(context.tinted(R.attr.card))
    val base = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    val letters = remember { Look(context).run { familyOf(letter, weight) } }
    MaterialTheme(
        colorScheme = base.copy(
            primary = text, onPrimary = background, secondary = quiet, onSecondary = background,
            background = background, onBackground = text, surface = background, onSurface = text,
            onSurfaceVariant = quiet, outline = quiet, outlineVariant = quiet.copy(alpha = 0.3f),
            surfaceContainerLowest = raised, surfaceContainerLow = raised, surfaceContainer = raised,
            surfaceContainerHigh = raised, surfaceContainerHighest = card,
        ),
        typography = Typography().run {
            fun TextStyle.calm() = copy(fontFamily = letters, letterSpacing = 0.sp)
            copy(
                headlineSmall = headlineSmall.calm(), titleLarge = titleLarge.calm(),
                titleMedium = titleMedium.calm().copy(fontSize = 18.sp, fontWeight = FontWeight.Normal), // The rows of every menu.
                titleSmall = titleSmall.calm(), bodyLarge = bodyLarge.calm(), bodyMedium = bodyMedium.calm(),
                bodySmall = bodySmall.calm(), labelLarge = labelLarge.calm(), labelMedium = labelMedium.calm(),
                labelSmall = labelSmall.calm(),
            )
        },
        content = content,
    )
}

/** What stands out over the screen or over a menu, as in the rest of the app. */
val ColorScheme.card get() = surfaceContainerHighest

/** The weight of the rest of the app, with small steps from there. Only the bold of an answer really stands out. */
@OptIn(ExperimentalTextApi::class)
private fun familyOf(letter: Letter, weight: Int): FontFamily {
    fun font(name: FontWeight, drawn: Int) =
        Font(letter.file, name, variationSettings = FontVariation.Settings(FontVariation.weight(drawn.coerceIn(letter.lightest, letter.boldest))))
    return FontFamily(font(FontWeight.Normal, weight), font(FontWeight.Medium, weight + 50), font(FontWeight.SemiBold, weight + 100), font(FontWeight.Bold, weight + 350))
}
