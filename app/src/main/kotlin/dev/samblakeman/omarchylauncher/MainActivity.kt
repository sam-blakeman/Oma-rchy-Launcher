package dev.samblakeman.omarchylauncher

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext

/**
 * One entry in the app list. Usually an app; search also adds actions (a calculator answer,
 * a settings page, a web search), which carry an icon and have no app menu.
 */
data class AppEntry(val key: String, val label: String, val icon: String? = null, val launch: () -> Unit) {
    val packageName: String get() = key.substringBefore('/')
    val isAction: Boolean get() = key.startsWith(ACTION_PREFIX)
}

internal const val ACTION_PREFIX = "action:"

sealed interface Command {
    data class Type(val char: Char) : Command
    data object Backspace : Command
    data object Search : Command
    data object Themes : Command
    data object NextBackground : Command
    data object PreviousPage : Command
    data object NextPage : Command
    data object Favourites : Command
    data object Menu : Command
    data object Assistant : Command
}

class MainActivity : ComponentActivity() {
    // Bumped on every Home press so the UI can reset itself.
    private var homePresses by mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { Home(homePresses) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        homePresses++
    }

    /** Keyboard and controller input that no focused element claimed, for the UI to act on. */
    val commands = MutableSharedFlow<Command>(extraBufferCapacity = 32)

    /**
     * Set by the UI while the clear wallpaper page is showing. There, Left and Right flip
     * pages and Enter or A opens the app list, whatever happens to hold focus.
     */
    var arrowsFlipPages = false

    /** Set by the UI while the clear page is showing, whether or not a favourite has focus. */
    var clearPage = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val left = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
        val down = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        val flips = left || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || event.keyCode in OPEN_KEYS
        if (arrowsFlipPages && (flips || down)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                commands.tryEmit(
                    when {
                        down -> Command.Favourites // Down steps onto the pinned apps.
                        left -> Command.PreviousPage
                        else -> Command.NextPage
                    },
                )
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Esc and controller B don't reliably arrive as Back, so do it here.
        if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        val modified = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed
        val char = event.unicodeChar
        val command = when {
            keyCode == KeyEvent.KEYCODE_BUTTON_SELECT -> Command.Menu
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_M -> Command.Menu
            keyCode == KeyEvent.KEYCODE_BUTTON_THUMBL -> Command.Assistant
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_I -> Command.Assistant
            keyCode == KeyEvent.KEYCODE_BUTTON_X -> Command.Search
            keyCode == KeyEvent.KEYCODE_BUTTON_Y -> Command.Themes
            keyCode == KeyEvent.KEYCODE_BUTTON_L1 -> Command.PreviousPage
            keyCode == KeyEvent.KEYCODE_BUTTON_R1 -> Command.NextPage
            keyCode == KeyEvent.KEYCODE_BUTTON_THUMBR -> Command.NextBackground
            // Moving past either end of the favourites row flips the page.
            clearPage && keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> Command.PreviousPage
            clearPage && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> Command.NextPage
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_T -> Command.Themes
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_B -> Command.NextBackground
            modified -> null
            keyCode == KeyEvent.KEYCODE_DEL -> Command.Backspace
            char >= 32 && char and KeyCharacterMap.COMBINING_ACCENT == 0 -> Command.Type(char.toChar())
            else -> null
        }
        if (command != null) {
            commands.tryEmit(command)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    // Our bar replaces Android's status bar; swiping down from the top still reveals it.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.insetsController?.apply {
            hide(WindowInsets.Type.statusBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** Full display dimensions in pixels (including areas behind system bars) for crisp wallpapers. */
    fun displayPixelSize(): Pair<Int, Int> {
        val bounds = windowManager.maximumWindowMetrics.bounds
        return bounds.width() to bounds.height()
    }

    /** Pulls down the notification shade. Uses a hidden API, so it may quietly do nothing. */
    @android.annotation.SuppressLint("WrongConstant")
    fun expandNotifications() {
        runCatching {
            Class.forName("android.app.StatusBarManager")
                .getMethod("expandNotificationsPanel")
                .invoke(getSystemService("statusbar"))
        }
    }

    fun openAppInfo(packageName: String) {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * Searches the web in the default browser. A web-search intent would show a chooser on
     * devices where several apps claim it, so this opens the search page directly.
     */
    fun webSearch(query: String) {
        val url = android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(query))
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun copyToClipboard(text: String) {
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("result", text))
    }

    fun isInstalled(packageName: String) = packageManager.getLaunchIntentForPackage(packageName) != null

    private fun openApp(packageName: String) {
        packageManager.getLaunchIntentForPackage(packageName)?.let { runCatching { startActivity(it) } }
    }

    /** Sends a question to an AI app, the same way sharing text to it would. */
    fun askAi(packageName: String, question: String) {
        val share = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, question)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(share) }.onFailure { openApp(packageName) }
    }

    /** Opens an AI app's assistant overlay, or the app itself if it doesn't have one. */
    fun openAssistant(packageName: String) {
        val assist = Intent(Intent.ACTION_ASSIST).setPackage(packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(assist) }.onFailure { openApp(packageName) }
    }

    fun open(action: String) {
        runCatching { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun showVolumePanel() {
        getSystemService(AudioManager::class.java)
            .adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
    }

    /** Dark icons on light themes, light icons on dark ones. */
    fun styleSystemBars(light: Boolean) {
        val style = if (light) {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    private companion object {
        val OPEN_KEYS = setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A)
    }
}

internal suspend fun loadApps(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
    val launcherApps = context.getSystemService(LauncherApps::class.java)
    val user = Process.myUserHandle()
    launcherApps.getActivityList(null, user)
        .filter { it.applicationInfo.packageName != context.packageName }
        .map { info ->
            AppEntry(info.componentName.flattenToShortString(), info.label.toString()) {
                launcherApps.startMainActivity(info.componentName, user, null, null)
            }
        }
        .sortedBy { it.label.lowercase() }
}
