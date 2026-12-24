package com.kinetica.keyboard.settings

import com.kinetica.keyboard.ui.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keyboard look > Motion (upstream Kinetica 4.0): every effect off until switched on, each read on its own. */
class MotionSettingsTest {

    @Test
    fun anUntouchedKeyboardHasNoMotion() {
        assertEquals(Motion(), MapPrefs.config().motion)
    }

    @Test
    fun eachSwitchTurnsOnItsOwnEffect() {
        val on = MapPrefs.config(mapOf(Prefs.MOTION_SPRING to true, Prefs.MOTION_METER to true)).motion
        assertEquals(Motion(spring = true, meter = true), on)
        assertEquals(Motion(pill = true), MapPrefs.config(mapOf(Prefs.MOTION_PILL to true)).motion)
    }

    @Test
    fun theSwitchesSitOnTheirOwnScreenUnderLookAndStartOff() {
        val xml = PrefsXml.read()
        val where = PrefsXml.walk(xml).first
        assertEquals("pref_group_look", where["pref_group_motion"])
        for (k in listOf(Prefs.MOTION_SPRING, Prefs.MOTION_PILL, Prefs.MOTION_METER)) {
            assertEquals(k, "pref_group_motion", where[k])
            val tag = xml.substring(xml.indexOf("android:key=\"$k\"")).substringBefore("/>")
            assertTrue(tag, tag.contains("android:defaultValue=\"false\""))
        }
    }
}
