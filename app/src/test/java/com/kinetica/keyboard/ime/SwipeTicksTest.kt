package com.kinetica.keyboard.ime

import com.kinetica.keyboard.settings.KeyboardConfig
import com.kinetica.keyboard.settings.MapPrefs
import com.kinetica.keyboard.settings.Prefs
import com.kinetica.keyboard.settings.PrefsXml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The swipe tick: the gap between ticks, the strength map, the counts, the settings. */
class SwipeTicksTest {

    @Test
    fun aTickInsideTheGapIsHeldBack() {
        val t = SwipeTicks()
        t.gapMs = 30
        assertTrue(t.fires(1_000L))
        assertFalse(t.fires(1_029L))
        assertTrue("the gap runs from the last tick given", t.fires(1_030L))
        assertFalse(t.fires(1_031L))
        assertEquals(2, t.fired)
        assertEquals(2, t.held)
    }

    @Test
    fun theCountsAreTakenPerStroke() {
        val t = SwipeTicks()
        assertFalse(t.counted)
        t.fires(0L)
        assertTrue(t.counted)
        t.takeCounts()
        assertFalse(t.counted)
        assertEquals(0, t.fired + t.held)
    }

    @Test
    fun theStrengthMapsOntoTheMotorsRange() {
        assertEquals(255, SwipeTicks.amplitude(100))
        assertEquals(102, SwipeTicks.amplitude(40))
        assertEquals("floored", SwipeTicks.amplitude(SwipeTicks.STRENGTH_MIN), SwipeTicks.amplitude(0))
        assertEquals("capped", 255, SwipeTicks.amplitude(400))
        assertTrue(SwipeTicks.amplitude(SwipeTicks.STRENGTH_MIN) >= 1)
    }

    @Test
    fun theTickIsOffByDefaultAndStandsAlone() {
        val c = KeyboardConfig.from(MapPrefs(emptyMap()))
        assertFalse(c.swipeTicks)
        assertEquals(SwipeTicks.DEFAULT_STRENGTH, c.swipeTickStrength)
        assertEquals(SwipeTicks.DEFAULT_GAP_MS, c.swipeTickGapMs)
        val on = KeyboardConfig.from(MapPrefs(mapOf(Prefs.SWIPE_TICKS to true, Prefs.VIBRATION to false)))
        assertTrue("not under Vibration", on.swipeTicks)
        val wild = KeyboardConfig.from(MapPrefs(mapOf(Prefs.SWIPE_TICK_STRENGTH to 999, Prefs.SWIPE_TICK_GAP_MS to 1)))
        assertEquals(SwipeTicks.STRENGTH_MAX, wild.swipeTickStrength)
        assertEquals(SwipeTicks.GAP_MIN_MS, wild.swipeTickGapMs)
    }

    @Test
    fun theRowsMatchTheCode() {
        val xml = PrefsXml.read()
        val sw = openTag(xml, Prefs.SWIPE_TICKS)
        assertTrue(sw, sw.contains("android:defaultValue=\"${Prefs.DEFAULT_SWIPE_TICKS}\""))
        assertFalse("its own switch", sw.contains("android:dependency"))
        val strength = openTag(xml, Prefs.SWIPE_TICK_STRENGTH)
        assertTrue(strength, strength.contains("android:defaultValue=\"${SwipeTicks.DEFAULT_STRENGTH}\"") &&
            strength.contains("android:max=\"${SwipeTicks.STRENGTH_MAX}\"") && strength.contains("app:min=\"${SwipeTicks.STRENGTH_MIN}\""))
        val gap = openTag(xml, Prefs.SWIPE_TICK_GAP_MS)
        assertTrue(gap, gap.contains("android:defaultValue=\"${SwipeTicks.DEFAULT_GAP_MS}\"") &&
            gap.contains("android:max=\"${SwipeTicks.GAP_MAX_MS}\"") && gap.contains("app:min=\"${SwipeTicks.GAP_MIN_MS}\""))
        for (tag in listOf(strength, gap)) assertTrue(tag, tag.contains("android:dependency=\"${Prefs.SWIPE_TICKS}\""))
    }

    /** The opening tag that carries [key], from its '<' to its '>'. */
    private fun openTag(xml: String, key: String): String {
        val at = xml.indexOf("android:key=\"$key\"")
        assertTrue("$key is in keyboard_prefs.xml", at >= 0)
        return xml.substring(xml.lastIndexOf('<', at), xml.indexOf('>', at) + 1)
    }
}
