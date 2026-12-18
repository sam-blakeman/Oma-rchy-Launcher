package dev.samblakeman.omarchylauncher

import android.graphics.Bitmap
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val LocalTheme = compositionLocalOf { Theme.Fallback }

internal val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_regular),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

/** Base text style in the current theme's foreground colour. */
@Composable
internal fun mono(size: Int = 16) =
    TextStyle(fontFamily = JetBrainsMono, color = LocalTheme.current.fg, fontSize = size.sp)

/** False for everything behind an open overlay, so focus can't wander underneath it. */
internal val LocalInteractive = staticCompositionLocalOf { true }

/** False on the clear page, where keys only flip pages, so the bar never shows a focus highlight. */
internal val LocalBarFocusable = staticCompositionLocalOf { true }

// Enough pages that swiping never reaches an end in practice. Kept small on purpose:
// a focus search that runs off a page walks every page after it looking for a target.
private const val PAGE_COUNT = 200

/** How many recently opened apps lead the app list. */
private const val RECENT_COUNT = 8

private enum class WallpaperStatus { Idle, Loading, Ready, Failed }

/** Submits single-line text fields on hardware keyboard Enter / NumPad Enter. */
internal fun Modifier.onEnterKey(onEnter: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val enter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
    if (enter) onEnter()
    enter
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Home(homePresses: Long) {
    val context = LocalContext.current
    val activity = context as? MainActivity
    val store = remember { ThemeStore(context.applicationContext) }

    var themes by remember { mutableStateOf(emptyList<Theme>()) }
    var themesLoaded by remember { mutableStateOf(false) }
    var themeId by remember { mutableStateOf(store.currentId) }
    val theme = themes.firstOrNull { it.id == themeId }
        ?: themes.firstOrNull { it.id == "stock:tokyo-night" }
        ?: themes.firstOrNull()
        ?: Theme.Fallback
    var backgroundIndex by remember(theme.id) { mutableIntStateOf(store.backgroundIndex(theme)) }
    var manifestLoading by remember { mutableStateOf(false) }
    var wallpaperRetry by remember { mutableIntStateOf(0) }
    var wallpaperStatus by remember { mutableStateOf(WallpaperStatus.Idle) }

    val packagesVersion by packageChangeVersion()
    val link by linkState()
    val online = link != Link.Offline

    var apps by remember { mutableStateOf(emptyList<AppEntry>()) }
    var field by remember { mutableStateOf(TextFieldValue()) }
    val query = field.text
    var pickerOpen by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    // True while any panel is over the home screen; the pages underneath then ignore input.
    val blocked = pickerOpen || overlay != null
    val searchFocus = remember { FocusRequester() }
    val gridFocus = remember { FocusRequester() }
    val favouriteFocus = remember { FocusRequester() }
    val favouriteStore = remember { Favourites(context.applicationContext) }
    var favourites by remember { mutableStateOf(favouriteStore.load()) }
    var favouritesFocused by remember { mutableStateOf(false) }
    val recentStore = remember { Recents(context.applicationContext) }
    val appPrefs = remember { AppPrefs(context.applicationContext) }
    var hidden by remember { mutableStateOf(appPrefs.hidden()) }
    var names by remember { mutableStateOf(appPrefs.names()) }
    var aiChoice by remember { mutableStateOf(appPrefs.aiApp) }
    // Re-checked on Home press or any package install/uninstall.
    val installedAi = remember(homePresses, packagesVersion) {
        AI_APPS.filter { activity?.isInstalled(it.packageName) == true }
    }
    val ai = installedAi.firstOrNull { it.packageName == aiChoice } ?: installedAi.firstOrNull()

    fun openAssistant() {
        ai?.let { activity?.openAssistant(it.packageName) }
    }
    var recents by remember { mutableStateOf(recentStore.load()) }
    val haptics = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    // An endless strip of pages alternating clear wallpaper (even) and app list (odd),
    // so a swipe in either direction from one always reaches the other.
    val pager = rememberPagerState(initialPage = PAGE_COUNT / 2) { PAGE_COUNT }
    val onApps = pager.currentPage % 2 != 0

    fun dismissKeyboard() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun setQuery(text: String) {
        field = TextFieldValue(text, TextRange(text.length))
    }

    fun nextBackground() {
        if (theme.backgrounds.isEmpty()) {
            wallpaperRetry++
            return
        }
        backgroundIndex = (backgroundIndex + 1).mod(theme.backgrounds.size)
        store.setBackgroundIndex(theme, backgroundIndex)
    }

    fun togglePin(app: AppEntry) {
        favourites = if (app.key in favourites) favourites - app.key else favourites + app.key
        favouriteStore.save(favourites)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    // What the launcher shows: renamed where the user chose a name, hidden apps left out.
    val visible = remember(apps, hidden, names) {
        apps.filter { it.key !in hidden }
            .map { app -> names[app.key]?.let { app.copy(label = it) } ?: app }
            .sortedBy { it.label.lowercase() }
    }
    val pinned = remember(visible, favourites) { favourites.mapNotNull { key -> visible.firstOrNull { it.key == key } } }

    fun setHidden(app: AppEntry, hide: Boolean) {
        hidden = if (hide) hidden + app.key else hidden - app.key
        appPrefs.setHidden(hidden)
    }

    fun rename(app: AppEntry, name: String) {
        appPrefs.setName(app.key, name)
        names = appPrefs.names()
    }

    // Initial load of bundled, synced, and user themes.
    LaunchedEffect(Unit) {
        themes = store.loadAll()
        themesLoaded = true
    }

    // If built without bundled stock assets and no synced stock themes exist yet, bootstrap from GitHub once online.
    LaunchedEffect(themesLoaded, online, wallpaperRetry) {
        if (!themesLoaded || !online) return@LaunchedEffect
        if (themes.none { !it.user }) {
            manifestLoading = true
            runCatching { store.syncStockThemes() }.onSuccess {
                themes = store.loadAll()
            }
            manifestLoading = false
        }
    }

    // Stock themes' wallpapers come from omacom/omarchy-themes-backgrounds, fetched in one batch
    // the first time any stock theme needs them (or after a stale cache is invalidated).
    LaunchedEffect(theme.id, theme.backgrounds.isEmpty(), themesLoaded, online, wallpaperRetry) {
        if (!themesLoaded || theme.user || theme.backgrounds.isNotEmpty() || !online) return@LaunchedEffect
        manifestLoading = true
        val updated = store.fetchStockWallpapers(theme)
        if (updated != null) {
            // Reload all themes so every other stock theme picks up the batch-saved list.txt too.
            themes = store.loadAll()
        }
        manifestLoading = false
    }

    // Full display size in pixels (including system bar areas), updated on rotation.
    val config = LocalConfiguration.current
    val density = LocalDensity.current.density
    val screen = remember(config.screenWidthDp, config.screenHeightDp, config.orientation, density) {
        activity?.displayPixelSize()
            ?: ((config.screenWidthDp * density).toInt() to (config.screenHeightDp * density).toInt())
    }

    // Android's own wallpaper follows the launcher's, so the lock screen and recents match.
    LaunchedEffect(theme.id, backgroundIndex, theme.backgrounds.size, themesLoaded, screen, online, wallpaperRetry) {
        if (!themesLoaded || themes.isEmpty()) return@LaunchedEffect
        // A stock theme whose wallpaper list hasn't arrived yet is handled when it does.
        if (!theme.user && theme.backgrounds.isEmpty()) return@LaunchedEffect
        val key = store.systemWallpaperKey(theme, backgroundIndex)
        if (key == store.systemWallpaper) return@LaunchedEffect
        delay(500) // Let quick runs of changes settle before rendering.
        for (attempt in 1..3) {
            if (store.setSystemWallpaper(theme, backgroundIndex, screen.first, screen.second)) break
            delay(5_000L * attempt)
        }
    }

    // Reload apps whenever packages change on the device (install/uninstall/update) or on Home press.
    LaunchedEffect(packagesVersion, homePresses) {
        apps = loadApps(context)
    }

    LaunchedEffect(homePresses) {
        dismissKeyboard()
        setQuery("")
        pickerOpen = false
        overlay = null
        // Home always lands on the clear wallpaper page.
        if (pager.currentPage % 2 != 0) {
            val clear = pager.currentPage - 1
            // A focus change can interrupt the slide; if so, finish the move without it.
            runCatching { pager.animateScrollToPage(clear) }
            if (pager.currentPage != clear) pager.scrollToPage(clear)
        }
    }

    // Clear pages are identical, so quietly jump back to the middle of the strip
    // whenever it has drifted far to one side.
    LaunchedEffect(pager.settledPage) {
        val page = pager.settledPage
        if (page % 2 == 0 && kotlin.math.abs(page - PAGE_COUNT / 2) > PAGE_COUNT / 4) pager.scrollToPage(PAGE_COUNT / 2)
    }

    // Leaving the app list, by swipe or otherwise, resets it.
    LaunchedEffect(onApps) {
        if (!onApps) {
            dismissKeyboard()
            setQuery("")
        }
    }

    SideEffect {
        activity?.clearPage = !onApps && !blocked
        activity?.arrowsFlipPages = !onApps && !blocked && !favouritesFocused
    }

    fun flipPage(delta: Int) {
        dismissKeyboard()
        scope.launch {
            pager.animateScrollToPage(pager.currentPage + delta)
            // Arriving at the app list by key or controller, start on the first app.
            // In touch mode this request is ignored.
            if (pager.currentPage % 2 != 0) runCatching { gridFocus.requestFocus() }
        }
    }

    LaunchedEffect(theme.light) { activity?.styleSystemBars(theme.light) }

    BackHandler {
        if (overlay != null) overlay = null
        else if (pickerOpen) pickerOpen = false
        else {
            dismissKeyboard()
            // Back first clears a search, then returns to the clear page.
            if (field.text.isNotEmpty()) setQuery("") else if (onApps) flipPage(-1)
        }
    }

    // Typing anywhere searches. On a controller: X search, Y themes, L1/R1 pages, R3 wallpaper.
    val latestCommand by rememberUpdatedState<(Command) -> Unit> { command ->
        when (command) {
            Command.Assistant -> {
                overlay = null
                pickerOpen = false
                openAssistant()
            }
            Command.Menu -> {
                pickerOpen = false
                overlay = if (overlay == Overlay.Menu) null else Overlay.Menu
            }
            Command.Themes -> {
                overlay = null
                pickerOpen = !pickerOpen
            }
            Command.NextBackground -> nextBackground()
            Command.Favourites -> runCatching { favouriteFocus.requestFocus() }
            Command.PreviousPage -> if (!blocked) flipPage(-1)
            Command.NextPage -> if (!blocked) flipPage(1)
            else -> if (!blocked) {
                when (command) {
                    // Read the live text, not this composition's copy: fast typing can
                    // deliver several keys before the screen redraws.
                    is Command.Type -> {
                        if (command.char == ' ' && field.text.isEmpty()) return@rememberUpdatedState
                        setQuery(field.text + command.char)
                    }
                    Command.Backspace -> {
                        if (field.text.isEmpty()) return@rememberUpdatedState
                        setQuery(field.text.dropLast(1))
                    }
                    else -> Unit
                }
                // From the clear page, slide the app list in before focusing its search box.
                scope.launch {
                    if (pager.currentPage % 2 == 0) pager.animateScrollToPage(pager.currentPage + 1)
                    runCatching { searchFocus.requestFocus() }
                    if (command == Command.Search) keyboard?.show()
                }
            }
        }
    }
    LaunchedEffect(activity) { activity?.commands?.collect { latestCommand(it) } }

    val shown = remember(visible, query, recents, ai) {
        // A leading "?" means "just ask the AI", so Enter sends the question.
        val asking = query.trimStart().startsWith("?")
        val needle = query.trim().removePrefix("?").trim()
        val ask = ai?.takeIf { needle.isNotEmpty() }?.let { app ->
            AppEntry(ACTION_PREFIX + "ask", "Ask ${app.name}: $needle", "\uf27a") { activity?.askAi(app.packageName, needle) }
        }
        if (asking) listOfNotNull(ask)
        else if (needle.isEmpty()) {
            // The last few apps opened come first, newest first; the rest stay alphabetical.
            val recent = visible.filter { it.key in recents }.sortedByDescending { recents[it.key] }.take(RECENT_COUNT)
            recent + (visible - recent.toSet())
        } else {
            val matches = visible.mapNotNull { app ->
                rankAppMatch(app.label, needle)?.let { rank -> rank to app }
            }.sortedBy { it.first }.map { it.second }

            // A sum comes first, so Enter copies its answer. Settings pages follow the apps,
            // and a web search is always last, so Enter falls through to it when nothing matches.
            val answer = Calculator.evaluate(needle)?.let { Calculator.format(it) }?.let { result ->
                AppEntry(ACTION_PREFIX + "calc", "= $result", "\uf1ec") { activity?.copyToClipboard(result) }
            }
            val settings = settingMatches(needle).map { shortcut ->
                AppEntry(ACTION_PREFIX + "setting:" + shortcut.action, shortcut.label + " settings", "\uf013") {
                    activity?.open(shortcut.action)
                }
            }
            val web = AppEntry(ACTION_PREFIX + "web", "Search web for \"$needle\"", "\uf0ac") { activity?.webSearch(needle) }
            listOfNotNull(answer) + matches + settings + listOfNotNull(ask) + web
        }
    }

    val backgroundChipLabel = when {
        manifestLoading || wallpaperStatus == WallpaperStatus.Loading -> "bg ..."
        theme.backgrounds.isEmpty() && !theme.user && themesLoaded -> if (online) "bg retry" else "bg offline"
        theme.backgrounds.isEmpty() -> null
        wallpaperStatus == WallpaperStatus.Failed -> "bg retry"
        else -> "bg ${backgroundIndex.mod(theme.backgrounds.size) + 1}/${theme.backgrounds.size}"
    }

    CompositionLocalProvider(LocalTheme provides theme) {
        Box(
            Modifier
                .fillMaxSize()
                .background(theme.bg)
                // Tapping any empty space leaves the search box and closes the keyboard.
                .pointerInput(Unit) { detectTapGestures { dismissKeyboard() } },
        ) {
            WallpaperLayer(
                store = store,
                theme = theme,
                index = backgroundIndex,
                screen = screen,
                online = online,
                retryToken = wallpaperRetry,
                onStatus = { wallpaperStatus = it },
                onManifestInvalidated = {
                    // A 404 deleted a stale list.txt; reload and let the manifest effect refresh it.
                    scope.launch {
                        themes = store.loadAll()
                        wallpaperRetry++
                    }
                },
            )

            CompositionLocalProvider(LocalInteractive provides !blocked) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    CompositionLocalProvider(LocalBarFocusable provides onApps) {
                        Bar(
                            backgroundLabel = backgroundChipLabel,
                            link = link,
                            onMenu = { overlay = Overlay.Menu },
                            onTheme = { pickerOpen = true },
                            onBackgroundClick = {
                                if (theme.backgrounds.isEmpty() || wallpaperStatus == WallpaperStatus.Failed) {
                                    wallpaperRetry++
                                } else {
                                    nextBackground()
                                }
                            },
                        )
                    }
                    HorizontalPager(
                        state = pager,
                        userScrollEnabled = !blocked,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        val isCurrentPage = page == pager.currentPage
                        Box(
                            Modifier
                                .fillMaxSize()
                                // Arrow and Tab focus must not leave a page sideways: the search
                                // would run through every other page. Page flips handle that instead.
                                .focusProperties {
                                    exit = { direction ->
                                        if (direction == FocusDirection.Up || direction == FocusDirection.Down) {
                                            FocusRequester.Default
                                        } else {
                                            FocusRequester.Cancel
                                        }
                                    }
                                }
                                .focusGroup(),
                        ) {
                            // Only the page in view takes input and owns shared FocusRequesters.
                            // Otherwise focus can land on an app in an offscreen page, and the pager scrolls back.
                            CompositionLocalProvider(
                                LocalInteractive provides (!blocked && isCurrentPage),
                            ) {
                                val launch: (AppEntry) -> Unit = { app ->
                                    app.launch()
                                    if (!app.isAction) {
                                        recentStore.record(app.key)
                                        recents = recentStore.load()
                                    }
                                    dismissKeyboard()
                                    setQuery("")
                                }
                                if (page % 2 != 0) {
                                    AppsPage(
                                        apps = shown,
                                        total = visible.size,
                                        pinnedKeys = favourites,
                                        field = field,
                                        searchFocus = if (isCurrentPage) searchFocus else null,
                                        gridFocus = if (isCurrentPage) gridFocus else null,
                                        onQuery = { field = it },
                                        onLaunch = launch,
                                        onMenu = { overlay = Overlay.AppMenu(it) },
                                    )
                                } else {
                                    ClearPage(
                                        favourites = pinned,
                                        firstFocus = if (isCurrentPage) favouriteFocus else null,
                                        onLaunch = launch,
                                        onMenu = { overlay = Overlay.AppMenu(it) },
                                        onFocus = { favouritesFocused = it },
                                        onSwipeDown = { activity?.expandNotifications() },
                                        onLongPress = ::openAssistant,
                                        onSwipeUp = { flipPage(1) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (pickerOpen) {
                ThemePicker(
                    themes = themes,
                    currentId = theme.id,
                    store = store,
                    onPick = {
                        themeId = it.id
                        store.currentId = it.id
                        pickerOpen = false
                    },
                    onInstalled = { id ->
                        themes = store.loadAll()
                        themeId = id
                        store.currentId = id
                    },
                    onSynced = {
                        themes = store.loadAll()
                        wallpaperRetry++
                    },
                    onDeleted = { deleted ->
                        themes = store.loadAll()
                        if (themeId == deleted.id) {
                            themeId = store.currentId
                        }
                    },
                    onDismiss = { pickerOpen = false },
                )
            }

            when (val open = overlay) {
                null -> Unit
                Overlay.Menu -> MenuPanel(
                    title = "menu",
                    onDismiss = { overlay = null },
                    items = listOf(
                        MenuItem("\uf00a", "Apps", "L1 / R1") {
                            overlay = null
                            if (!onApps) flipPage(1)
                        },
                        MenuItem("\uf002", "Search", "type / X") {
                            overlay = null
                            latestCommand(Command.Search)
                        },
                        MenuItem("\uf27a", "Ask ${ai?.name ?: "AI"}", "ctrl+i / L3") {
                            overlay = null
                            openAssistant()
                        },
                        MenuItem("\uf1fc", "Theme", "ctrl+t / Y") {
                            overlay = null
                            pickerOpen = true
                        },
                        MenuItem("\uf03e", "Next wallpaper", "ctrl+b / R3") { nextBackground() },
                        MenuItem("\uf0f3", "Notifications") {
                            overlay = null
                            activity?.expandNotifications()
                        },
                        MenuItem("\uf1eb", "Wi-Fi") {
                            overlay = null
                            activity?.open(Settings.ACTION_WIFI_SETTINGS)
                        },
                        MenuItem("\uf0e7", "AI app", ai?.name ?: "none installed") { overlay = Overlay.AiPicker },
                        MenuItem("\uf070", "Hidden apps", if (hidden.isEmpty()) null else "${hidden.size}") {
                            overlay = Overlay.Hidden
                        },
                        MenuItem("\uf013", "Android settings") {
                            overlay = null
                            activity?.open(Settings.ACTION_SETTINGS)
                        },
                    ),
                )
                is Overlay.AppMenu -> {
                    val app = open.app
                    val isPinned = app.key in favourites
                    MenuPanel(
                        title = app.label,
                        onDismiss = { overlay = null },
                        items = listOf(
                            MenuItem("\uf04b", "Open") {
                                overlay = null
                                recentStore.record(app.key)
                                recents = recentStore.load()
                                app.launch()
                            },
                            MenuItem("\uf08d", if (isPinned) "Unpin" else "Pin to home", "ctrl+p") {
                                togglePin(app)
                                overlay = null
                            },
                            MenuItem("\uf044", "Rename") { overlay = Overlay.Rename(app) },
                            MenuItem("\uf070", "Hide") {
                                setHidden(app, true)
                                overlay = null
                            },
                            MenuItem("\uf05a", "App info") {
                                overlay = null
                                activity?.openAppInfo(app.packageName)
                            },
                        ),
                    )
                }
                is Overlay.Rename -> RenamePanel(
                    app = open.app,
                    original = apps.firstOrNull { it.key == open.app.key }?.label ?: open.app.label,
                    onSave = { name ->
                        rename(open.app, name)
                        overlay = null
                    },
                    onDismiss = { overlay = null },
                )
                Overlay.AiPicker -> MenuPanel(
                    title = if (installedAi.isEmpty()) "no AI apps installed" else "ask with",
                    onDismiss = { overlay = null },
                    items = installedAi.map { app ->
                        MenuItem(if (app == ai) "\uf00c" else " ", app.name) {
                            aiChoice = app.packageName
                            appPrefs.aiApp = app.packageName
                            overlay = null
                        }
                    },
                )
                Overlay.Hidden -> {
                    val hiddenApps = apps.filter { it.key in hidden }
                        .map { app -> names[app.key]?.let { app.copy(label = it) } ?: app }
                        .sortedBy { it.label.lowercase() }
                    MenuPanel(
                        title = if (hiddenApps.isEmpty()) "no hidden apps" else "hidden apps, select to show",
                        onDismiss = { overlay = null },
                        items = hiddenApps.map { app ->
                            MenuItem("\uf06e", app.label) { setHidden(app, false) }
                        },
                    )
                }
            }
        }
    }
}

/** The app list: a search box over a grid, in a panel set inside gaps like a tiled window. */
@Composable
private fun AppsPage(
    apps: List<AppEntry>,
    total: Int,
    pinnedKeys: List<String>,
    field: TextFieldValue,
    searchFocus: FocusRequester?,
    gridFocus: FocusRequester?,
    onQuery: (TextFieldValue) -> Unit,
    onLaunch: (AppEntry) -> Unit,
    onMenu: (AppEntry) -> Unit,
) {
    val theme = LocalTheme.current
    val keyboard = LocalSoftwareKeyboardController.current
    val gridState = rememberLazyGridState()
    val searching = field.text.isNotBlank()

    // Dragging the grid puts the on-screen keyboard away; a new search starts from the top.
    LaunchedEffect(gridState) {
        gridState.interactionSource.interactions.collect { if (it is DragInteraction.Start) keyboard?.hide() }
    }
    LaunchedEffect(field.text) { gridState.scrollToItem(0) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(12.dp)
            .background(theme.bg.copy(alpha = 0.88f))
            .border(1.dp, theme.accent)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SearchBox(
            field = field,
            placeholder = "search $total apps",
            focus = searchFocus,
            onChange = onQuery,
            onGo = { apps.firstOrNull()?.let(onLaunch) },
        )
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 220.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(apps, key = { _, app -> app.key }) { index, app ->
                // While searching, the first match is what Enter will open.
                val focusMod = if (index == 0 && gridFocus != null) Modifier.focusRequester(gridFocus) else Modifier
                AppCell(
                    app,
                    primary = searching && index == 0,
                    pinned = app.key in pinnedKeys,
                    onClick = { onLaunch(app) },
                    onMenu = { if (!app.isAction) onMenu(app) },
                    modifier = focusMod.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun WallpaperLayer(
    store: ThemeStore,
    theme: Theme,
    index: Int,
    screen: Pair<Int, Int>,
    online: Boolean,
    retryToken: Int,
    onStatus: (WallpaperStatus) -> Unit,
    onManifestInvalidated: () -> Unit,
) {
    val wallpaper = theme.backgrounds.getOrNull(index.mod(theme.backgrounds.size.coerceAtLeast(1)))
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(wallpaper, screen, online, retryToken) {
        if (wallpaper == null) {
            bitmap = null
            onStatus(WallpaperStatus.Idle)
            return@LaunchedEffect
        }
        onStatus(WallpaperStatus.Loading)
        val decoded = store.loadWallpaper(wallpaper, screen.first, screen.second)
        if (decoded != null) {
            bitmap = decoded
            onStatus(WallpaperStatus.Ready)
        } else {
            bitmap = null
            onStatus(WallpaperStatus.Failed)
            // If a 404 deleted list.txt for a remote wallpaper, trigger a manifest refresh once.
            if (wallpaper is Wallpaper.Remote && online && !java.io.File(wallpaper.cache.parentFile, "list.txt").isFile) {
                onManifestInvalidated()
            }
        }
    }

    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun SearchBox(
    field: TextFieldValue,
    placeholder: String,
    focus: FocusRequester?,
    onChange: (TextFieldValue) -> Unit,
    onGo: () -> Unit,
) {
    val theme = LocalTheme.current
    val query = field.text
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val focusMod = if (focus != null) Modifier.focusRequester(focus) else Modifier
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BasicTextField(
            value = field,
            onValueChange = onChange,
            enabled = LocalInteractive.current,
            singleLine = true,
            textStyle = mono(18),
            cursorBrush = SolidColor(theme.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .then(focusMod)
                // A text field keeps arrow keys for itself; hand Down to the app grid and Enter to launch.
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> {
                            focusManager.moveFocus(FocusDirection.Down)
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            onGo()
                            true
                        }
                        else -> false
                    }
                }
                .onFocusChanged { focused = it.isFocused }
                .border(1.dp, if (focused) theme.accent else theme.border)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            decorationBox = { inner ->
                Row {
                    BasicText("> ", style = mono(18).copy(color = theme.accent))
                    Box {
                        if (query.isEmpty()) BasicText(placeholder, style = mono(18).copy(color = theme.dim))
                        inner()
                    }
                }
            },
        )
    }
}

/** The clear page: nothing but the wallpaper, with any pinned apps in a row along the bottom. */
@Composable
private fun ClearPage(
    favourites: List<AppEntry>,
    firstFocus: FocusRequester?,
    onLaunch: (AppEntry) -> Unit,
    onMenu: (AppEntry) -> Unit,
    onFocus: (Boolean) -> Unit,
    onSwipeDown: () -> Unit,
    onSwipeUp: () -> Unit,
    onLongPress: () -> Unit,
) {
    val threshold = with(LocalDensity.current) { 80.dp.toPx() }
    val enabled = LocalInteractive.current
    Box(
        Modifier
            .fillMaxSize()
            // Swipe down for notifications, up for the app list. Sideways swipes stay with the pager.
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var travel = 0f
                detectVerticalDragGestures(
                    onDragStart = { travel = 0f },
                    onVerticalDrag = { change, amount ->
                        travel += amount
                        change.consume()
                    },
                    onDragEnd = {
                        when {
                            travel > threshold -> onSwipeDown()
                            travel < -threshold -> onSwipeUp()
                        }
                    },
                )
            }
            // Long press on the wallpaper opens the AI assistant.
            .pointerInput(enabled) {
                if (enabled) detectTapGestures(onLongPress = { onLongPress() })
            }
            .padding(24.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            Modifier
                .onFocusChanged { onFocus(it.hasFocus) }
                .focusGroup()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            favourites.forEachIndexed { index, app ->
                key(app.key) {
                    val focusMod = if (index == 0 && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier
                    AppCell(
                        app,
                        primary = false,
                        pinned = false,
                        solid = true,
                        onClick = { onLaunch(app) },
                        onMenu = { onMenu(app) },
                        modifier = focusMod.widthIn(max = 240.dp),
                    )
                }
            }
        }
    }
}

/** One app. Tap or Enter opens it; a long press, Menu key or the controller's Start button opens its menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppCell(
    app: AppEntry,
    primary: Boolean,
    pinned: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
) {
    val theme = LocalTheme.current
    var focused by remember { mutableStateOf(false) }
    val background = when {
        focused -> theme.accent
        solid -> theme.bg.copy(alpha = 0.88f)
        else -> Color.Transparent
    }
    Row(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .background(background)
            .border(1.dp, if (focused || primary) theme.accent else theme.border)
            .onKeyEvent { event ->
                val menu = event.type == KeyEventType.KeyDown &&
                    (event.key == Key.ButtonStart || event.key == Key.Menu || (event.isCtrlPressed && event.key == Key.P))
                if (menu) onMenu()
                menu
            }
            .combinedClickable(enabled = LocalInteractive.current, onClick = onClick, onLongClick = onMenu)
            .padding(14.dp),
    ) {
        app.icon?.let {
            BasicText("$it  ", style = mono().copy(color = if (focused) theme.bg else theme.accent))
        }
        BasicText(
            app.label,
            style = mono().copy(color = if (focused) theme.bg else if (primary) theme.accent else theme.fg),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Grid cells stretch so the pin sits at the right edge; favourites hug their label.
            modifier = Modifier.weight(1f, fill = !solid),
        )
        if (pinned) {
            BasicText("\uf08d", style = mono().copy(color = if (focused) theme.bg else theme.accent))
        }
    }
}
