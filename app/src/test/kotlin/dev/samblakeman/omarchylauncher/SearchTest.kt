package dev.samblakeman.omarchylauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {

    @Test
    fun calculatorHandlesPrecedenceOperatorsAndCommas() {
        assertEquals(84.0, Calculator.evaluate("12*7")!!, 1e-9)
        assertEquals(49.0, Calculator.evaluate("(3+4)^2")!!, 1e-9)
        assertEquals(100.0, Calculator.evaluate("10X10")!!, 1e-9)
        assertEquals(1500.0, Calculator.evaluate("1,000 + 500")!!, 1e-9)
        assertEquals(625000.0, Calculator.evaluate("1,250,000 / 2")!!, 1e-9)
        assertEquals(3001.0, Calculator.evaluate("1,500.50 * 2")!!, 1e-9)
        assertEquals(7.0, Calculator.evaluate("3,5 * 2")!!, 1e-9)
        assertEquals(8.0, Calculator.evaluate("+5 + 3")!!, 1e-9)
        assertEquals(-2.0, Calculator.evaluate("-5 + 3")!!, 1e-9)

        assertNull(Calculator.evaluate("42"))
        assertNull(Calculator.evaluate("-42"))
        assertNull(Calculator.evaluate("hello"))
        assertNull(Calculator.evaluate("12+"))
        assertNull(Calculator.evaluate("1/0"))

        assertEquals("84", Calculator.format(84.0))
        assertEquals("2.5", Calculator.format(2.5))
    }

    @Test
    fun appMatchRankingCoversPrefixWordsAcronymsAndFuzzy() {
        assertEquals(0, rankAppMatch("YouTube", "you"))
        assertEquals(1, rankAppMatch("Google Photos", "pho"))
        assertEquals(1, rankAppMatch("YouTube", "tube"))
        assertEquals(2, rankAppMatch("YouTube", "yt"))
        assertEquals(2, rankAppMatch("VS Code", "vc"))
        assertEquals(2, rankAppMatch("Google Photos", "gp"))
        assertEquals(3, rankAppMatch("Calculator", "cul"))
        assertEquals(4, rankAppMatch("Settings", "stgs"))

        assertNull(rankAppMatch("Settings", "xyz"))
        assertNull(rankAppMatch("Settings", ""))
    }

    @Test
    fun settingMatchesRequireTwoCharacters() {
        assertTrue(settingMatches("w").isEmpty())
        val wifi = settingMatches("wi")
        assertNotNull(wifi.firstOrNull { it.label == "Wi-Fi" })
        val bt = settingMatches("bt")
        assertNotNull(bt.firstOrNull { it.label == "Bluetooth" })
    }
}
