package dev.samblakeman.omarchylauncher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * One wallpaper belonging to a theme: bundled in the APK, a file on the device, or one of
 * Omarchy's own wallpapers that is downloaded into [Remote.cache] the first time it's shown.
 */
sealed interface Wallpaper {
    data class Asset(val path: String) : Wallpaper
    data class OnDisk(val file: File) : Wallpaper
    data class Remote(val url: String, val cache: File) : Wallpaper
}

/** An Omarchy theme reduced to the handful of colours the launcher draws with. */
data class Theme(
    val id: String,
    val name: String,
    val user: Boolean,
    val light: Boolean,
    val bg: Color,
    val barBg: Color,
    val fg: Color,
    val dim: Color,
    val border: Color,
    val accent: Color,
    val backgrounds: List<Wallpaper>,
) {
    val title: String
        get() = name.split('-', '_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    companion object {
        /** Used before themes have loaded, and if the theme folder is somehow empty. */
        val Fallback by lazy { parse("fallback", "tokyo-night", false, "", emptyList()) }

        /**
         * Reads an Omarchy colors.toml. Handles both the current format (mode, muted,
         * dark_foreground, ...) and older ones (theme_type, single quotes, light.mode,
         * or only accent/foreground/background/color0-15), filling gaps by blending.
         */
        fun parse(
            id: String,
            name: String,
            user: Boolean,
            toml: String,
            backgrounds: List<Wallpaper>,
            lightMarker: Boolean = false,
        ): Theme {
            val values = LINE.findAll(toml).associate { match ->
                val key = match.groupValues[1]
                val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
                key to value
            }
            fun color(vararg keys: String): Color? = keys.firstNotNullOfOrNull { values[it]?.let(::parseHex) }

            val bg = color("background") ?: Color(0xFF1A1B26)
            val fg = color("foreground") ?: Color(0xFFA9B1D6)
            val mode = values["mode"] ?: values["theme_type"]
            val light = when {
                mode != null -> mode.equals("light", ignoreCase = true)
                lightMarker -> true
                else -> bg.luminance() > 0.5f
            }
            return Theme(
                id = id,
                name = name,
                user = user,
                light = light,
                bg = bg,
                barBg = color("dark_background") ?: bg,
                fg = fg,
                dim = color("dark_foreground") ?: lerp(fg, bg, 0.5f),
                border = color("muted") ?: lerp(fg, bg, 0.7f),
                accent = color("accent", "blue", "color4") ?: fg,
                backgrounds = backgrounds,
            )
        }

        /**
         * Converts an older Omarchy community theme's `alacritty.toml` into a minimal `colors.toml`
         * when the repo doesn't ship `colors.toml` directly. Returns null if no colours were found.
         */
        fun colorsTomlFromAlacritty(alacrittyToml: String): String? {
            var section = ""
            val colors = mutableMapOf<String, String>()
            for (rawLine in alacrittyToml.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val header = SECTION.matchEntire(line)
                if (header != null) {
                    section = header.groupValues[1].trim()
                    continue
                }
                val match = LINE.find(line) ?: continue
                val key = match.groupValues[1]
                val rawVal = match.groupValues[2].ifEmpty { match.groupValues[3] }
                val normalized = normalizeHex(rawVal) ?: continue
                when (section) {
                    "colors.primary" -> if (key == "background" || key == "foreground") colors[key] = normalized
                    "colors.normal" -> when (key) {
                        "blue" -> colors["blue"] = normalized
                        "cyan" -> colors["cyan"] = normalized
                        "magenta" -> colors["magenta"] = normalized
                        "black" -> colors["color0"] = normalized
                    }
                    "colors.bright" -> if (key == "black") colors["muted"] = normalized
                }
            }
            if ("background" !in colors && "foreground" !in colors) return null
            if ("accent" !in colors) {
                (colors["blue"] ?: colors["cyan"] ?: colors["magenta"])?.let { colors["accent"] = it }
            }
            return colors.entries.joinToString("\n") { (k, v) -> "$k = \"$v\"" }
        }

        private val SECTION = Regex("""^\[([^\]]+)\]\s*(?:#.*)?$""")
        private val LINE = Regex("""(?m)^\s*([A-Za-z0-9_]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

        private fun normalizeHex(raw: String): String? {
            val cleaned = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
            val rgb = when (cleaned.length) {
                3 -> cleaned.map { "$it$it" }.joinToString("")
                6 -> cleaned
                8 -> cleaned.take(6)
                else -> return null
            }
            return rgb.toLongOrNull(16)?.let { "#${rgb.lowercase()}" }
        }

        internal fun parseHex(raw: String): Color? {
            val normalized = normalizeHex(raw) ?: return null
            return normalized.removePrefix("#").toLongOrNull(16)?.let { Color(0xFF000000 or it) }
        }
    }
}

/** Pure helpers for GitHub theme/background parsing, kept internal for JVM unit tests. */
internal object OmarchyRemote {
    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    const val USER_AGENT = "Oma-rchy-Launcher"
    const val OMARCHY_THEMES_API = "https://api.github.com/repos/omacom/omarchy/contents/themes"
    const val OMARCHY_RAW_BASE = "https://raw.githubusercontent.com/omacom/omarchy/HEAD/themes"
    const val BACKGROUNDS_TREE_API = "https://api.github.com/repos/omacom/omarchy-themes-backgrounds/git/trees/HEAD?recursive=1"
    const val BACKGROUNDS_CONTENTS_API = "https://api.github.com/repos/omacom/omarchy-themes-backgrounds/contents"
    const val BACKGROUNDS_RAW_BASE = "https://raw.githubusercontent.com/omacom/omarchy-themes-backgrounds/HEAD"

    private val GITHUB_REPO = Regex("""github\.com[/:]([\w.-]+)/([\w.-]+?)(?:\.git)?/?$""")

    fun parseGithubRepo(rawUrl: String): Pair<String, String>? {
        val match = GITHUB_REPO.find(rawUrl.trim()) ?: return null
        return match.groupValues[1] to match.groupValues[2]
    }

    fun themeNameFromRepo(repo: String): String =
        repo.removePrefix("omarchy-").removeSuffix("-theme").lowercase().ifEmpty { repo.lowercase() }

    /**
     * Existing installs from before Omarchy split backgrounds into `omarchy-themes-backgrounds`
     * cached `list.txt` URLs pointing at `omacom/omarchy/.../backgrounds/...`, which now 404.
     * Treat any non-matching or empty manifest as stale so it refreshes automatically in place.
     */
    fun isStaleWallpaperList(lines: List<String>): Boolean {
        val entries = lines.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) parts[1] else null
        }
        if (entries.isEmpty()) return true
        return entries.any { url -> !url.startsWith("https://raw.githubusercontent.com/omacom/omarchy-themes-backgrounds/") }
    }

    /** Encodes a single path segment for a raw GitHub URL. */
    fun rawBackgroundUrl(themeName: String, fileName: String): String {
        val encodedTheme = URLEncoder.encode(themeName, "UTF-8").replace("+", "%20")
        val encodedFile = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        return "$BACKGROUNDS_RAW_BASE/$encodedTheme/$encodedFile"
    }

    /**
     * Parses the recursive git tree JSON from `omacom/omarchy-themes-backgrounds` into a map of
     * `themeName -> sorted list of (fileName, rawUrl)`.
     */
    fun parseBackgroundsTree(json: String): Map<String, List<Pair<String, String>>> {
        val root = JSONObject(json)
        val tree = root.optJSONArray("tree") ?: return emptyMap()
        val grouped = linkedMapOf<String, MutableList<Pair<String, String>>>()
        for (i in 0 until tree.length()) {
            val entry = tree.optJSONObject(i) ?: continue
            if (entry.optString("type") != "blob") continue
            val path = entry.optString("path")
            val parts = path.split('/')
            if (parts.size != 2) continue
            val (themeName, fileName) = parts
            if (themeName.startsWith(".") || fileName.startsWith(".")) continue
            if (fileName.substringAfterLast('.', "").lowercase() !in IMAGE_EXTENSIONS) continue
            grouped.getOrPut(themeName) { mutableListOf() }
                .add(fileName to rawBackgroundUrl(themeName, fileName))
        }
        return grouped.mapValues { (_, list) -> list.sortedBy { it.first } }
    }

    /** Parses a single-directory GitHub contents JSON array as a fallback if the tree is truncated. */
    fun parseContentsBackgrounds(json: String): List<Pair<String, String>> {
        val entries = JSONArray(json)
        return (0 until entries.length()).mapNotNull { i ->
            val obj = entries.optJSONObject(i) ?: return@mapNotNull null
            if (obj.optString("type") != "file") return@mapNotNull null
            val name = obj.optString("name")
            val url = obj.optString("download_url")
            if (name.isBlank() || url.isBlank()) return@mapNotNull null
            if (name.substringAfterLast('.', "").lowercase() !in IMAGE_EXTENSIONS) return@mapNotNull null
            name to url
        }.sortedBy { it.first }
    }

    fun isSafeEntryName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name
}

class ThemeStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("theme", Context.MODE_PRIVATE)

    /** User themes live here, one folder each, laid out like an Omarchy theme. */
    val userDir: File = File(context.getExternalFilesDir(null), "themes").apply { mkdirs() }

    /** Stock themes synced from Omarchy's repo at runtime, overriding/extending APK assets. */
    private val syncedStockDir = File(context.filesDir, "stock-themes")

    /** Downloaded Omarchy wallpapers, one folder per theme, each with a list.txt of what exists. */
    private val remoteDir = File(context.filesDir, "wallpapers")

    var currentId: String
        get() = prefs.getString("current", null) ?: "stock:tokyo-night"
        set(value) = prefs.edit().putString("current", value).apply()

    fun backgroundIndex(theme: Theme): Int = prefs.getInt("bg:${theme.id}", 0)

    fun setBackgroundIndex(theme: Theme, index: Int) = prefs.edit().putInt("bg:${theme.id}", index).apply()

    suspend fun loadAll(): List<Theme> = withContext(Dispatchers.IO) {
        val assets = context.assets
        val stockByName = linkedMapOf<String, Theme>()

        for (name in assets.list("themes").orEmpty()) {
            val toml = runCatching {
                assets.open("themes/$name/colors.toml").use { it.readBytes().decodeToString() }
            }.getOrNull() ?: continue
            val hasLightMarker = assets.list("themes/$name").orEmpty().contains("light.mode")
            val bundled = assets.list("themes/$name/backgrounds").orEmpty().sorted()
                .map { Wallpaper.Asset("themes/$name/backgrounds/$it") }
            stockByName[name] = Theme.parse(
                id = "stock:$name",
                name = name,
                user = false,
                toml = toml,
                backgrounds = bundled.ifEmpty { remoteWallpapers(name) },
                lightMarker = hasLightMarker,
            )
        }

        // Overlay runtime-synced stock themes so in-place upgrades and in-app refreshes pick up
        // new or updated Omarchy palettes without needing a fresh APK.
        for (dir in syncedStockDir.listFiles().orEmpty()) {
            if (!dir.isDirectory || dir.name.startsWith(".")) continue
            val toml = File(dir, "colors.toml").takeIf { it.isFile }?.readText() ?: continue
            val existingBundled = stockByName[dir.name]?.backgrounds?.filterIsInstance<Wallpaper.Asset>().orEmpty()
            stockByName[dir.name] = Theme.parse(
                id = "stock:${dir.name}",
                name = dir.name,
                user = false,
                toml = toml,
                backgrounds = existingBundled.ifEmpty { remoteWallpapers(dir.name) },
                lightMarker = File(dir, "light.mode").isFile,
            )
        }

        val user = userDir.listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir ->
                val toml = File(dir, "colors.toml").takeIf { it.isFile }?.readText()
                    ?: File(dir, "alacritty.toml").takeIf { it.isFile }?.readText()?.let(Theme::colorsTomlFromAlacritty)
                    ?: return@mapNotNull null
                val backgrounds = File(dir, "backgrounds").listFiles().orEmpty()
                    .filter { it.isFile && it.extension.lowercase() in OmarchyRemote.IMAGE_EXTENSIONS }
                    .sortedBy { it.name }
                    .map { Wallpaper.OnDisk(it) }
                Theme.parse(
                    id = "user:${dir.name}",
                    name = dir.name,
                    user = true,
                    toml = toml,
                    backgrounds = backgrounds,
                    lightMarker = File(dir, "light.mode").isFile,
                )
            }

        (stockByName.values + user).sortedBy { it.name }
    }

    private fun remoteWallpapers(name: String): List<Wallpaper> {
        val dir = File(remoteDir, name)
        val listFile = File(dir, "list.txt").takeIf { it.isFile } ?: return emptyList()
        val lines = runCatching { listFile.readLines() }.getOrElse { return emptyList() }
        // In-place upgrade migration: discard stale pre-split lists that point at omacom/omarchy.
        if (OmarchyRemote.isStaleWallpaperList(lines)) {
            listFile.delete()
            return emptyList()
        }
        return lines.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return@mapNotNull null
            Wallpaper.Remote(parts[1], File(dir, parts[0]))
        }
    }

    private fun writeRemoteList(themeName: String, entries: List<Pair<String, String>>) {
        if (entries.isEmpty()) return
        val dir = File(remoteDir, themeName).apply { mkdirs() }
        val text = entries.joinToString("\n") { (name, url) -> "$name\t$url" }
        File(dir, "list.txt").writeText(text)
    }

    /**
     * Fetches the wallpaper manifest for ALL stock themes from `omacom/omarchy-themes-backgrounds`
     * in a single GitHub API request (saving unauthenticated API quota) and saves each theme's
     * `list.txt`. Returns the number of themes updated, or null on network/API failure.
     */
    suspend fun fetchAllStockWallpapers(): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val body = httpGet(OmarchyRemote.BACKGROUNDS_TREE_API, githubApi = true) ?: return@runCatching null
            val grouped = OmarchyRemote.parseBackgroundsTree(body)
            if (grouped.isEmpty()) return@runCatching null
            for ((themeName, entries) in grouped) {
                writeRemoteList(themeName, entries)
            }
            grouped.size
        }.getOrNull()
    }

    /**
     * For a stock theme with no wallpapers yet (or after a stale cache was invalidated), refreshes
     * from `omacom/omarchy-themes-backgrounds` — trying the single-call tree manifest first so
     * every other stock theme is populated at the same time, with a single-directory fallback.
     */
    suspend fun fetchStockWallpapers(theme: Theme, force: Boolean = false): Theme? = withContext(Dispatchers.IO) {
        if (theme.user) return@withContext null
        if (!force && theme.backgrounds.isNotEmpty()) return@withContext null

        val batchCount = fetchAllStockWallpapers()
        if (batchCount != null) {
            val fresh = remoteWallpapers(theme.name)
            if (fresh.isNotEmpty()) return@withContext theme.copy(backgrounds = fresh)
        }

        // Fallback: single-directory listing in case the tree endpoint was truncated or unavailable.
        runCatching {
            val body = httpGet("${OmarchyRemote.BACKGROUNDS_CONTENTS_API}/${theme.name}", githubApi = true)
                ?: return@runCatching null
            val entries = OmarchyRemote.parseContentsBackgrounds(body)
            if (entries.isEmpty()) return@runCatching null
            writeRemoteList(theme.name, entries)
            theme.copy(backgrounds = remoteWallpapers(theme.name))
        }.getOrNull()
    }

    /**
     * Syncs the latest stock Omarchy theme palettes (`colors.toml`) and background manifests from
     * GitHub into app-private storage. Uses 2 GitHub REST API calls total (plus raw file fetches,
     * which do not count against the API rate limit). Returns the number of synced stock themes.
     */
    suspend fun syncStockThemes(): Int = withContext(Dispatchers.IO) {
        val dirJson = httpGet(OmarchyRemote.OMARCHY_THEMES_API, githubApi = true)
            ?: error("could not reach Omarchy on GitHub")
        val entries = JSONArray(dirJson)
        val themeNames = (0 until entries.length()).mapNotNull { i ->
            val obj = entries.optJSONObject(i) ?: return@mapNotNull null
            if (obj.optString("type") == "dir") obj.optString("name").takeIf { it.isNotBlank() } else null
        }
        if (themeNames.isEmpty()) error("no themes found in Omarchy repo")

        syncedStockDir.mkdirs()
        var synced = 0
        for (name in themeNames) {
            if (!OmarchyRemote.isSafeEntryName(name)) continue
            val toml = runCatching {
                httpGet("${OmarchyRemote.OMARCHY_RAW_BASE}/$name/colors.toml", githubApi = false)
            }.getOrNull() ?: continue
            val dir = File(syncedStockDir, name).apply { mkdirs() }
            File(dir, "colors.toml").writeText(toml)
            synced++
        }
        if (synced == 0) error("could not download theme palettes")
        fetchAllStockWallpapers()
        synced
    }

    private fun httpGet(url: String, githubApi: Boolean): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", OmarchyRemote.USER_AGENT)
        if (githubApi) connection.setRequestProperty("Accept", "application/vnd.github+json")
        return try {
            if (connection.responseCode != 200) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** One lock per wallpaper file, so two callers never download the same file at once. */
    private val downloads = ConcurrentHashMap<String, Any>()

    /** Makes sure a wallpaper is readable on the device, downloading it first if needed. */
    private fun local(wallpaper: Wallpaper): Wallpaper? {
        if (wallpaper !is Wallpaper.Remote) return wallpaper
        synchronized(downloads.getOrPut(wallpaper.cache.path) { Any() }) {
            return download(wallpaper)
        }
    }

    private fun download(wallpaper: Wallpaper.Remote): Wallpaper? {
        if (!wallpaper.cache.isFile) {
            wallpaper.cache.parentFile?.mkdirs()
            val partial = File(wallpaper.cache.path + ".part")
            val connection = URL(wallpaper.url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", OmarchyRemote.USER_AGENT)
            try {
                val code = connection.responseCode
                if (code == 404) {
                    // Self-heal if upstream renamed or moved a wallpaper file.
                    File(wallpaper.cache.parentFile, "list.txt").delete()
                    return null
                }
                if (code != 200) return null
                connection.inputStream.use { input -> partial.outputStream().use { input.copyTo(it) } }
                if (!partial.renameTo(wallpaper.cache)) return null
            } catch (_: IOException) {
                return null
            } finally {
                partial.delete()
                connection.disconnect()
            }
        }
        return Wallpaper.OnDisk(wallpaper.cache)
    }

    /**
     * Decodes a wallpaper with ImageDecoder (respecting EXIF orientation and WebP/PNG/JPEG),
     * downscaled so huge originals never exhaust memory while still covering [width] x [height].
     */
    suspend fun loadWallpaper(wallpaper: Wallpaper, width: Int, height: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (width <= 0 || height <= 0) return@withContext null
        val ready = local(wallpaper) ?: return@withContext null
        val source = when (ready) {
            is Wallpaper.Asset -> ImageDecoder.createSource(context.assets, ready.path)
            is Wallpaper.OnDisk -> ImageDecoder.createSource(ready.file)
            is Wallpaper.Remote -> return@withContext null
        }
        runCatching {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val srcW = info.size.width
                val srcH = info.size.height
                if (srcW > 0 && srcH > 0) {
                    // Scale down only when larger than the screen, keeping full cover for Crop.
                    val scale = maxOf(width.toFloat() / srcW, height.toFloat() / srcH)
                    if (scale < 1f) {
                        decoder.setTargetSize(
                            (srcW * scale).toInt().coerceAtLeast(1),
                            (srcH * scale).toInt().coerceAtLeast(1),
                        )
                    }
                }
            }
        }.getOrNull()
    }

    /** Which theme and background Android's own wallpaper was last set to, as "themeId#index". */
    var systemWallpaper: String?
        get() = prefs.getString("system-wallpaper", null)
        private set(value) = prefs.edit().putString("system-wallpaper", value).apply()

    fun systemWallpaperKey(theme: Theme, index: Int) = "${theme.id}#${index.mod(theme.backgrounds.size.coerceAtLeast(1))}"

    /**
     * Sets Android's home and lock screen wallpaper to exactly what the launcher shows: the
     * background cropped to fill a [width] x [height] screen over the theme's background
     * colour, or just the colour when the theme has no images. Returns whether it worked.
     */
    suspend fun setSystemWallpaper(theme: Theme, index: Int, width: Int, height: Int): Boolean = withContext(Dispatchers.IO) {
        if (width <= 0 || height <= 0) return@withContext false
        val wallpaper = theme.backgrounds.getOrNull(index.mod(theme.backgrounds.size.coerceAtLeast(1)))
        val image = wallpaper?.let { loadWallpaper(it, width, height) ?: return@withContext false }
        var out: Bitmap? = null
        try {
            runCatching {
                out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(out!!)
                canvas.drawColor(theme.bg.toArgb())
                if (image != null) {
                    // Centre-crop, matching ContentScale.Crop on the home screen.
                    val scale = maxOf(width.toFloat() / image.width, height.toFloat() / image.height)
                    val w = image.width * scale
                    val h = image.height * scale
                    val left = (width - w) / 2
                    val top = (height - h) / 2
                    canvas.drawBitmap(
                        image,
                        null,
                        android.graphics.RectF(left, top, left + w, top + h),
                        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
                    )
                }
                WallpaperManager.getInstance(context)
                    .setBitmap(out, null, true, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                systemWallpaper = systemWallpaperKey(theme, index)
            }.isSuccess
        } finally {
            out?.recycle()
            image?.recycle()
        }
    }

    /** Removes a user-installed theme from disk and clears its saved state. */
    suspend fun deleteUserTheme(theme: Theme): Boolean = withContext(Dispatchers.IO) {
        if (!theme.user || !OmarchyRemote.isSafeEntryName(theme.name)) return@withContext false
        val deleted = File(userDir, theme.name).deleteRecursively()
        if (deleted) {
            prefs.edit().remove("bg:${theme.id}").apply()
            if (currentId == theme.id) currentId = "stock:tokyo-night"
        }
        deleted
    }

    /**
     * Installs a theme from a GitHub repo, the same way `omarchy theme install` takes a
     * git URL. Downloads the repo's default branch as a zip and keeps `colors.toml`
     * (falling back to `alacritty.toml` for older themes), `light.mode`, and the top-level
     * images in `backgrounds/`. Returns the installed theme's id.
     */
    suspend fun installFromGithub(rawUrl: String): String = withContext(Dispatchers.IO) {
        val (owner, repo) = OmarchyRemote.parseGithubRepo(rawUrl) ?: error("not a GitHub repo URL")
        val name = OmarchyRemote.themeNameFromRepo(repo)
        if (!OmarchyRemote.isSafeEntryName(name)) error("invalid theme name")

        val connection = URL("https://github.com/$owner/$repo/archive/HEAD.zip").openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", OmarchyRemote.USER_AGENT)
        val staging = File(userDir, ".$name.partial")
        try {
            if (connection.responseCode != 200) error("GitHub answered ${connection.responseCode}")
            staging.deleteRecursively()
            File(staging, "backgrounds").mkdirs()
            var hasColors = false
            var alacrittyText: String? = null
            ZipInputStream(connection.inputStream).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    // Entries look like "<repo>-<branch>/backgrounds/1.jpg"; drop the root folder.
                    val path = entry.name.split('/').drop(1)
                    when {
                        path == listOf("colors.toml") -> {
                            File(staging, "colors.toml").outputStream().use { zip.copyTo(it) }
                            hasColors = true
                        }
                        path == listOf("light.mode") -> {
                            File(staging, "light.mode").writeText("")
                        }
                        path == listOf("alacritty.toml") && !hasColors -> {
                            alacrittyText = zip.readBytes().decodeToString()
                        }
                        path.size == 2 && path[0] == "backgrounds" &&
                            OmarchyRemote.isSafeEntryName(path[1]) &&
                            path[1].substringAfterLast('.', "").lowercase() in OmarchyRemote.IMAGE_EXTENSIONS -> {
                            File(staging, "backgrounds/${path[1]}").outputStream().use { zip.copyTo(it) }
                        }
                    }
                }
            }
            if (!hasColors) {
                val converted = alacrittyText?.let(Theme::colorsTomlFromAlacritty)
                    ?: error("no colors.toml in that repo")
                File(staging, "colors.toml").writeText(converted)
            }
            val destination = File(userDir, name)
            destination.deleteRecursively()
            if (!staging.renameTo(destination)) error("could not save the theme")
            "user:$name"
        } finally {
            staging.deleteRecursively()
            connection.disconnect()
        }
    }
}
