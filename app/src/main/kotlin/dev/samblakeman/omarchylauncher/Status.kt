package dev.samblakeman.omarchylauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Live system readings for the bar's status modules. Icons are Font Awesome
// glyphs from the bundled JetBrains Mono Nerd Font.

data class Battery(val percent: Int, val charging: Boolean) {
    val icon: String
        get() = when {
            charging -> ""
            percent >= 88 -> ""
            percent >= 63 -> ""
            percent >= 38 -> ""
            percent >= 13 -> ""
            else -> ""
        }
}

enum class Link(val icon: String) {
    Wifi(""),
    Wired(""),
    Mobile(""),
    Offline(""),
}

/** Media volume as a percentage. */
data class Volume(val percent: Int) {
    val icon: String
        get() = when {
            percent == 0 -> ""
            percent < 50 -> ""
            else -> ""
        }
}

/** Tracks one or more system broadcasts, re-reading the value each time any of them fires. */
@Composable
private fun <T> broadcastState(vararg actions: String, read: (Context, Intent?) -> T): State<T> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(read(context, null)) }
    DisposableEffect(actions.contentHashCode()) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                state.value = read(context, intent)
            }
        }
        val filter = IntentFilter().apply { actions.forEach(::addAction) }
        // For sticky broadcasts this also returns the latest value straight away.
        val sticky = context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        if (sticky != null) state.value = read(context, sticky)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return state
}

@Composable
fun batteryState(): State<Battery> = broadcastState(Intent.ACTION_BATTERY_CHANGED) { _, intent ->
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    Battery(
        percent = if (level < 0 || scale <= 0) 0 else level * 100 / scale,
        charging = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
    )
}

@Composable
fun volumeState(): State<Volume> = broadcastState("android.media.VOLUME_CHANGED_ACTION") { context, _ ->
    val audio = context.getSystemService(AudioManager::class.java)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    Volume(audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max)
}

/** Formatted date + time driven by system time ticks, avoiding Doze timer drift and honouring 12h/24h. */
@Composable
fun clockState(): State<String> = broadcastState(
    Intent.ACTION_TIME_TICK,
    Intent.ACTION_TIME_CHANGED,
    Intent.ACTION_TIMEZONE_CHANGED,
    Intent.ACTION_LOCALE_CHANGED,
) { context, _ ->
    val pattern = if (DateFormat.is24HourFormat(context)) "EEE dd MMM  HH:mm" else "EEE dd MMM  h:mm a"
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
}

private fun linkFromCapabilities(capabilities: NetworkCapabilities?): Link = when {
    capabilities == null -> Link.Offline
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Link.Wifi
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Link.Wired
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Link.Mobile
    else -> Link.Wifi
}

@Composable
fun linkState(): State<Link> {
    val context = LocalContext.current
    val state = remember {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val initial = linkFromCapabilities(connectivity.getNetworkCapabilities(connectivity.activeNetwork))
        mutableStateOf(initial)
    }
    DisposableEffect(Unit) {
        val mainHandler = Handler(Looper.getMainLooper())
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val next = linkFromCapabilities(capabilities)
                mainHandler.post { state.value = next }
            }

            override fun onLost(network: Network) {
                val current = linkFromCapabilities(connectivity.getNetworkCapabilities(connectivity.activeNetwork))
                mainHandler.post { state.value = current }
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        onDispose { connectivity.unregisterNetworkCallback(callback) }
    }
    return state
}

/**
 * Increments whenever apps are installed, uninstalled, updated, or toggled on the device,
 * so the launcher stays current even when returning via Back or Recents rather than Home.
 */
@Composable
fun packageChangeVersion(): State<Long> {
    val context = LocalContext.current
    val version = remember { mutableLongStateOf(0L) }
    DisposableEffect(Unit) {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val mainHandler = Handler(Looper.getMainLooper())
        fun bump() {
            version.longValue++
        }
        val callback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String, user: UserHandle) = bump()
            override fun onPackageAdded(packageName: String, user: UserHandle) = bump()
            override fun onPackageChanged(packageName: String, user: UserHandle) = bump()
            override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = bump()
            override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = bump()
        }
        launcherApps.registerCallback(callback, mainHandler)
        onDispose { launcherApps.unregisterCallback(callback) }
    }
    return version
}
