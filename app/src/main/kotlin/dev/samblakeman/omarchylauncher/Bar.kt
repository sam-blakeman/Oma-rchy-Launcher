package dev.samblakeman.omarchylauncher

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun Bar(
    backgroundLabel: String?,
    link: Link,
    onMenu: () -> Unit,
    onTheme: () -> Unit,
    onBackgroundClick: () -> Unit,
) {
    val theme = LocalTheme.current
    val clock by clockState()

    Box(
        Modifier
            .fillMaxWidth()
            .background(theme.barBg)
            .padding(horizontal = 12.dp),
    ) {
        val activity = LocalContext.current as? MainActivity
        val battery by batteryState()
        val volume by volumeState()

        Row(Modifier.align(Alignment.CenterStart)) {
            Chip("\uf303", onMenu, color = theme.accent)
            Chip(theme.title, onTheme, color = theme.accent)
            if (backgroundLabel != null) Chip(backgroundLabel, onBackgroundClick, color = theme.dim)
        }
        // Tapping the clock pulls down notifications, since Android's own bar is hidden.
        Chip(clock, { activity?.expandNotifications() }, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.CenterEnd)) {
            Chip(link.icon, { activity?.open(Settings.ACTION_WIFI_SETTINGS) })
            Chip("${volume.icon} ${volume.percent}%", { activity?.showVolumePanel() })
            Chip(
                "${battery.icon} ${battery.percent}%",
                { activity?.open(Intent.ACTION_POWER_USAGE_SUMMARY) },
                color = if (battery.percent <= 15 && !battery.charging) theme.accent else theme.fg,
            )
        }
    }
}

/** A piece of tappable bar text that highlights when a keyboard or controller focuses it. */
@Composable
internal fun Chip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalTheme.current.fg,
) {
    val theme = LocalTheme.current
    val focusable = LocalBarFocusable.current
    var focused by remember { mutableStateOf(false) }
    BasicText(
        text,
        style = mono().copy(color = if (focused) theme.bg else color),
        modifier = modifier
            .focusProperties { canFocus = focusable }
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) theme.accent else Color.Transparent)
            .clickable(enabled = LocalInteractive.current, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}
