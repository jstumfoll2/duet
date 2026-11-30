package com.kinetica.keyboard.ui

/**
 * The long-press menu opened at the lift, under its switch: a hold past the long-press time arms
 * it, a slide past the hold slop disarms it, and the lift opens it. Dwelling opens nothing, so the
 * long-press time can be short without a slow tap landing in a menu.
 *
 * One hold at a time, as the hold timer. No Android imports, so the rule is testable without a device.
 */
class LiftMenu {

    /** The pointer whose lift opens the menu, or -1. */
    var armedPid = -1
        private set

    private var armedKey = -1
    private var downX = 0f
    private var downY = 0f

    fun arm(pid: Int, keyIdx: Int, x: Float, y: Float) {
        armedPid = pid
        armedKey = keyIdx
        downX = x
        downY = y
    }

    /** True when this sample disarms the hold: the thumb slid past [slopPx] from where it went down. */
    fun onMove(pid: Int, x: Float, y: Float, slopPx: Float): Boolean {
        if (pid != armedPid) return false
        val dx = x - downX
        val dy = y - downY
        if (dx * dx + dy * dy <= slopPx * slopPx) return false
        clear()
        return true
    }

    /** The key [pid]'s lift opens the menu of, or -1; the arm ends either way. */
    fun takeAtLift(pid: Int): Int {
        if (pid != armedPid) return -1
        val key = armedKey
        clear()
        return key
    }

    fun clear() {
        armedPid = -1
        armedKey = -1
    }
}
