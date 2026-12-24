package com.kinetica.keyboard.ui

/**
 * Which Keyboard look > Motion effects are switched on (from upstream Kinetica 4.0). Each still
 * passes [MotionGate] where it is drawn: off with the phone's animations off, in zen mode and in
 * a private field.
 */
data class Motion(
    /** A pressed key pops up and settles; released, it sinks back ([KeySprings]). */
    val spring: Boolean = false,
    /** A magnified key over each thumb, showing the letter under it ([TouchPills]). */
    val pill: Boolean = false,
    /** A band on the spacebar pulsing with each word ([RhythmMeter]). */
    val meter: Boolean = false,
)
