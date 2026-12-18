package dev.samblakeman.omarchylauncher

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {

    @Test
    fun parseModernColorsToml() {
        val toml = """
            mode = "dark"
            accent = "#7aa2f7"
            muted = "#414868"
            background = "#1a1b26"
            dark_background = "#13141c"
            foreground = "#a9b1d6"
            dark_foreground = "#565f89"
        """.trimIndent()

        val theme = Theme.parse("stock:tokyo-night", "tokyo-night", false, toml, emptyList())
        assertEquals("Tokyo Night", theme.title)
        assertFalse(theme.light)
        assertEquals(Color(0xFF1A1B26), theme.bg)
        assertEquals(Color(0xFF13141C), theme.barBg)
        assertEquals(Color(0xFFA9B1D6), theme.fg)
        assertEquals(Color(0xFF565F89), theme.dim)
        assertEquals(Color(0xFF414868), theme.border)
        assertEquals(Color(0xFF7AA2F7), theme.accent)
    }

    @Test
    fun parseSingleQuotesLegacyKeysAndLightMarker() {
        val toml = """
            background = '#eff1f5'
            foreground = '#4c4f69'
            color4 = '#1e66f5'
        """.trimIndent()

        val theme = Theme.parse("user:custom", "custom_light", true, toml, emptyList(), lightMarker = true)
        assertEquals("Custom Light", theme.title)
        assertTrue(theme.light)
        assertEquals(Color(0xFFEFF1F5), theme.bg)
        assertEquals(Color(0xFF1E66F5), theme.accent)
    }

    @Test
    fun parseAlacrittyFallback() {
        val alacritty = """
            [colors.primary]
            background = '#262335'
            foreground = '#ffffff'

            [colors.normal]
            black = '#241b2f'
            blue = '#36f9f6'

            [colors.bright]
            black = '#614d85'
        """.trimIndent()

        val converted = Theme.colorsTomlFromAlacritty(alacritty)
        assertNotNull(converted)
        val theme = Theme.parse("user:synthwave84", "synthwave84", true, converted!!, emptyList())
        assertEquals(Color(0xFF262335), theme.bg)
        assertEquals(Color(0xFFFFFFFF), theme.fg)
        assertEquals(Color(0xFF36F9F6), theme.accent)
        assertEquals(Color(0xFF614D85), theme.border)
    }

    @Test
    fun staleWallpaperListDetection() {
        assertTrue(OmarchyRemote.isStaleWallpaperList(emptyList()))
        assertTrue(
            OmarchyRemote.isStaleWallpaperList(
                listOf("1-liftoff.webp\thttps://raw.githubusercontent.com/omacom/omarchy/master/themes/tokyo-night/backgrounds/1-liftoff.webp"),
            ),
        )
        assertFalse(
            OmarchyRemote.isStaleWallpaperList(
                listOf("0-liftoff.webp\thttps://raw.githubusercontent.com/omacom/omarchy-themes-backgrounds/HEAD/tokyo-night/0-liftoff.webp"),
            ),
        )
    }

    @Test
    fun parseBackgroundsTreeGroupsAndEncodes() {
        val json = """
            {
              "tree": [
                {"path": "README.md", "type": "blob"},
                {"path": ".github/workflows/ci.yml", "type": "blob"},
                {"path": "tokyo-night", "type": "tree"},
                {"path": "tokyo-night/2-quattro.webp", "type": "blob"},
                {"path": "tokyo-night/0-liftoff.webp", "type": "blob"},
                {"path": "tokyo-night/notes.txt", "type": "blob"},
                {"path": "nord/my wall.png", "type": "blob"}
              ]
            }
        """.trimIndent()

        val parsed = OmarchyRemote.parseBackgroundsTree(json)
        assertEquals(setOf("tokyo-night", "nord"), parsed.keys)
        assertEquals(listOf("0-liftoff.webp", "2-quattro.webp"), parsed["tokyo-night"]?.map { it.first })
        assertEquals(
            "https://raw.githubusercontent.com/omacom/omarchy-themes-backgrounds/HEAD/nord/my%20wall.png",
            parsed["nord"]?.single()?.second,
        )
    }

    @Test
    fun parseGithubRepoAndSafeNames() {
        assertEquals("omacom" to "omarchy-synthwave84-theme", OmarchyRemote.parseGithubRepo("https://github.com/omacom/omarchy-synthwave84-theme.git"))
        assertEquals("user" to "my-theme", OmarchyRemote.parseGithubRepo("git@github.com:user/my-theme"))
        assertNull(OmarchyRemote.parseGithubRepo("https://example.com/not-github"))

        assertEquals("synthwave84", OmarchyRemote.themeNameFromRepo("omarchy-synthwave84-theme"))
        assertEquals("theme", OmarchyRemote.themeNameFromRepo("omarchy-theme"))
        assertEquals("omarchy--theme", OmarchyRemote.themeNameFromRepo("omarchy--theme"))

        assertTrue(OmarchyRemote.isSafeEntryName("0-liftoff.webp"))
        assertFalse(OmarchyRemote.isSafeEntryName(".."))
        assertFalse(OmarchyRemote.isSafeEntryName("a/b.png"))
    }
}
