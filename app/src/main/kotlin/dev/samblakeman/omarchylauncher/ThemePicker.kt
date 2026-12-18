package dev.samblakeman.omarchylauncher

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ThemePicker(
    themes: List<Theme>,
    currentId: String,
    store: ThemeStore,
    onPick: (Theme) -> Unit,
    onInstalled: suspend (String) -> Unit,
    onSynced: suspend () -> Unit,
    onDeleted: suspend (Theme) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalTheme.current
    val scope = rememberCoroutineScope()
    val currentIndex = themes.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 3).coerceAtLeast(0))
    val currentRow = remember { FocusRequester() }
    var url by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Theme?>(null) }

    // Puts keyboard and controller focus on the active theme. A no-op in touch mode.
    LaunchedEffect(Unit) { runCatching { currentRow.requestFocus() } }

    fun install() {
        if (busy || url.isBlank()) return
        busy = true
        pendingDelete = null
        status = "installing..."
        scope.launch {
            status = runCatching { store.installFromGithub(url) }.fold(
                onSuccess = { id ->
                    onInstalled(id)
                    url = ""
                    "installed ${id.removePrefix("user:")}"
                },
                onFailure = { "failed: ${it.message ?: it.javaClass.simpleName}" },
            )
            busy = false
        }
    }

    fun syncOmarchy() {
        if (busy) return
        busy = true
        pendingDelete = null
        status = "syncing omarchy themes..."
        scope.launch {
            status = runCatching { store.syncStockThemes() }.fold(
                onSuccess = { count ->
                    onSynced()
                    "synced $count omarchy themes"
                },
                onFailure = { "sync failed: ${it.message ?: it.javaClass.simpleName}" },
            )
            busy = false
        }
    }

    fun confirmDelete(target: Theme) {
        if (busy) return
        busy = true
        pendingDelete = null
        scope.launch {
            val ok = store.deleteUserTheme(target)
            if (ok) {
                onDeleted(target)
                status = "removed ${target.name}"
            } else {
                status = "could not remove ${target.name}"
            }
            busy = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(theme.bg.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxHeight(0.9f)
                .background(theme.bg)
                .border(1.dp, theme.accent)
                // Keep arrow-key and D-pad focus inside the picker.
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup()
                // Swallow taps so touching the panel doesn't dismiss it.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText("theme", style = mono().copy(color = theme.dim), modifier = Modifier.weight(1f))
                Chip(if (busy) "..." else "sync omarchy", ::syncOmarchy, color = theme.accent)
            }

            LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                itemsIndexed(themes, key = { _, item -> item.id }) { index, item ->
                    ThemeRow(
                        item = item,
                        current = item.id == currentId,
                        onClick = { onPick(item) },
                        onRequestDelete = if (item.user) {
                            { pendingDelete = item }
                        } else {
                            null
                        },
                        modifier = if (index == currentIndex) Modifier.focusRequester(currentRow) else Modifier,
                    )
                }
            }

            pendingDelete?.let { target ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .border(1.dp, theme.accent)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        "remove ${target.title}?",
                        style = mono(14).copy(color = theme.fg),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Chip("remove", { confirmDelete(target) }, color = theme.accent)
                    Chip("cancel", { pendingDelete = null }, color = theme.dim)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = url,
                    onValueChange = { url = it },
                    singleLine = true,
                    textStyle = mono(14),
                    cursorBrush = SolidColor(theme.accent),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { install() }),
                    modifier = Modifier
                        .weight(1f)
                        .onEnterKey { install() }
                        .border(1.dp, theme.border)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    decorationBox = { inner ->
                        Box {
                            if (url.isEmpty()) {
                                BasicText("github url of an omarchy theme", style = mono(14).copy(color = theme.dim))
                            }
                            inner()
                        }
                    },
                )
                Spacer(Modifier.width(8.dp))
                Chip("install", ::install, color = theme.accent)
            }
            status?.let { BasicText(it, style = mono(14).copy(color = theme.dim)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeRow(
    item: Theme,
    current: Boolean,
    onClick: () -> Unit,
    onRequestDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTheme.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) theme.accent else Color.Transparent)
            .onKeyEvent { event ->
                val deleteKey = onRequestDelete != null &&
                    event.type == KeyEventType.KeyDown &&
                    (event.key == Key.Delete || event.key == Key.Backspace || event.key == Key.Menu || event.key == Key.ButtonStart)
                if (deleteKey) onRequestDelete?.invoke()
                deleteKey
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onRequestDelete,
            )
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(if (current) "> " else "  ", style = mono().copy(color = if (focused) theme.bg else theme.accent))
        // The theme's own background, foreground and accent, as a preview.
        Row(Modifier.border(1.dp, theme.border)) {
            for (swatch in listOf(item.bg, item.fg, item.accent)) {
                Box(Modifier.size(18.dp).background(swatch))
            }
        }
        Spacer(Modifier.width(12.dp))
        BasicText(
            item.title,
            style = mono().copy(color = if (focused) theme.bg else if (current) theme.accent else theme.fg),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (item.user) {
            BasicText("added", style = mono(13).copy(color = if (focused) theme.bg else theme.dim))
            if (onRequestDelete != null) {
                Spacer(Modifier.width(8.dp))
                BasicText(
                    "×",
                    style = mono(16).copy(color = if (focused) theme.bg else theme.dim),
                    modifier = Modifier
                        .clickable(onClick = onRequestDelete)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}
