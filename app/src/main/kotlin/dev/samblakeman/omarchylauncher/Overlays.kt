package dev.samblakeman.omarchylauncher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Which panel, if any, is open over the home screen. */
internal sealed interface Overlay {
    data object Menu : Overlay
    data class AppMenu(val app: AppEntry) : Overlay
    data class Rename(val app: AppEntry) : Overlay
    data object Hidden : Overlay
    data object AiPicker : Overlay
}

internal data class MenuItem(val icon: String, val label: String, val hint: String? = null, val action: () -> Unit)

/** A centred panel over the home screen, styled like an Omarchy menu. Focus stays inside it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Panel(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val theme = LocalTheme.current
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
                .widthIn(max = 520.dp)
                .heightIn(max = 640.dp)
                .background(theme.bg)
                .border(1.dp, theme.accent)
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
internal fun MenuPanel(title: String, items: List<MenuItem>, onDismiss: () -> Unit) {
    val theme = LocalTheme.current
    val first = remember { FocusRequester() }
    // Puts keyboard and controller focus on the first entry. A no-op in touch mode.
    LaunchedEffect(items.size) { runCatching { first.requestFocus() } }
    Panel(onDismiss) {
        BasicText(title, style = mono().copy(color = theme.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            items.forEachIndexed { index, item ->
                MenuRow(item, if (index == 0) Modifier.focusRequester(first) else Modifier)
            }
        }
    }
}

@Composable
private fun MenuRow(item: MenuItem, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) theme.accent else Color.Transparent)
            .clickable(onClick = item.action)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (focused) theme.bg else theme.fg
        BasicText(item.icon, style = mono().copy(color = if (focused) theme.bg else theme.accent), modifier = Modifier.width(32.dp))
        BasicText(item.label, style = mono().copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        item.hint?.let { BasicText(it, style = mono(13).copy(color = if (focused) theme.bg else theme.dim)) }
    }
}

@Composable
internal fun RenamePanel(app: AppEntry, original: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val theme = LocalTheme.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var field by remember { mutableStateOf(TextFieldValue(app.label, TextRange(0, app.label.length))) }
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    Panel(onDismiss) {
        BasicText("rename $original", style = mono().copy(color = theme.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(
            value = field,
            onValueChange = { field = it },
            singleLine = true,
            textStyle = mono(18),
            cursorBrush = SolidColor(theme.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave(field.text) }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onEnterKey { onSave(field.text) }
                .border(1.dp, theme.accent)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
        Row {
            Chip("save", { onSave(field.text) }, color = theme.accent)
            Chip("reset", { onSave("") }, color = theme.dim)
            Chip("cancel", onDismiss, color = theme.dim)
        }
    }
}
