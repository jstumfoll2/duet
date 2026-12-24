package com.kinetica.keyboard.ui

import kotlin.math.roundToLong

/**
 * Whether a Look > Motion effect runs, and how long it lasts. Off with its switch, off when the
 * phone's animations are off (animator scale 0), in zen mode and in a private field, where a ring or
 * a pill would show the key typed. Otherwise its time follows the phone's animator scale.
 *
 * No Android imports, so the rule is testable without a device.
 */
object MotionGate {

    fun runs(switchOn: Boolean, animatorScale: Float, zen: Boolean, trailsEnabled: Boolean): Boolean =
        switchOn && animatorScale > 0f && !zen && trailsEnabled

    /** [ms] at the phone's [animatorScale]; at least 1 ms while motion runs, so a life still ends. */
    fun scaled(ms: Long, animatorScale: Float): Long =
        if (animatorScale <= 0f) 0L else (ms * animatorScale).roundToLong().coerceAtLeast(1L)
}
