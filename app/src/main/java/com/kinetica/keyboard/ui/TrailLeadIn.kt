package com.kinetica.keyboard.ui

/**
 * Per pointer, the samples from touch-down until the engine calls the touch a swipe, flushed
 * into the trail at that moment: the trail then starts where the thumb went down, not a few
 * millimetres later where the swipe was recognised.
 *
 * A sample within [minStepPx] of the last one held moves it instead, so a thumb resting before
 * it slides holds one point, not one per frame. At [capacity] the last point moves too.
 *
 * No Android imports, so the rule is testable without a device.
 */
class TrailLeadIn(pointers: Int, private val capacity: Int, private val minStepPx: Float) {

    private val xs = Array(pointers) { FloatArray(capacity) }
    private val ys = Array(pointers) { FloatArray(capacity) }
    private val ts = Array(pointers) { LongArray(capacity) }
    private val counts = IntArray(pointers)

    /** A new touch on [pid]: what it held before is dropped, its down point held. */
    fun begin(pid: Int, x: Float, y: Float, t: Long) {
        if (pid !in counts.indices) return
        counts[pid] = 0
        put(pid, 0, x, y, t)
        counts[pid] = 1
    }

    /** A sample before the swipe is recognised; nothing when [pid] has no touch begun. */
    fun hold(pid: Int, x: Float, y: Float, t: Long) {
        if (pid !in counts.indices) return
        val n = counts[pid]
        if (n == 0) return
        val dx = x - xs[pid][n - 1]
        val dy = y - ys[pid][n - 1]
        // The down point stays where it is: only a later point moves.
        val near = dx * dx + dy * dy < minStepPx * minStepPx
        if (n > 1 && (near || n == capacity)) {
            put(pid, n - 1, x, y, t)
        } else if (!near && n < capacity) {
            put(pid, n, x, y, t)
            counts[pid] = n + 1
        }
    }

    /** The points held for [pid], oldest first, into [sink]; then none. */
    inline fun drain(pid: Int, sink: (x: Float, y: Float, t: Long) -> Unit) {
        val n = heldCount(pid)
        for (i in 0 until n) sink(heldX(pid, i), heldY(pid, i), heldT(pid, i))
        drop(pid)
    }

    fun drop(pid: Int) {
        if (pid in counts.indices) counts[pid] = 0
    }

    fun heldCount(pid: Int): Int = if (pid in counts.indices) counts[pid] else 0

    fun heldX(pid: Int, i: Int): Float = xs[pid][i]

    fun heldY(pid: Int, i: Int): Float = ys[pid][i]

    fun heldT(pid: Int, i: Int): Long = ts[pid][i]

    private fun put(pid: Int, i: Int, x: Float, y: Float, t: Long) {
        xs[pid][i] = x
        ys[pid][i] = y
        ts[pid][i] = t
    }
}
