package com.kinetica.keyboard.ui

/**
 * A touch that lands on shift and travels on across the letters: a word started a little low,
 * not a case flick.
 *
 * Shift's own swipes (up: WORD, right: Word, down: word) re-case the word before the cursor.
 * Before this, a left-thumb word that began on shift and headed up the board fired them: the
 * word in hand was lost and the word before it went to capitals or a capital (batch of 2026-12-24:
 * three in one capture, each deleted by hand). Shift is no letter, so the
 * contact cap that keeps `Connecticut` from firing `c`'s binding never applied to it.
 *
 * The touch keeps its samples from the down; once it has crossed more letters than a flick does,
 * or travelled further than one, the view hands it to the gesture engine from the first sample
 * that lay on a letter, and replays the rest, so the stroke decodes as if it had started there.
 * A flick up from shift crosses `a` and at most `q`; to the right, `z` and at most `x`.
 */
class ShiftSwipe {
    private var pid = -1
    private var downX = 0f
    private var downY = 0f
    private val xs = FloatArray(MAX_SAMPLES)
    private val ys = FloatArray(MAX_SAMPLES)
    private val ts = LongArray(MAX_SAMPLES)
    private var n = 0
    private var firstLetter = -1
    private var lastKey = -1
    private val letters = HashSet<Int>()

    /** Letter keys the touch on shift has entered, for the edge-swipe contact cap. */
    val lettersCrossed: Int get() = letters.size

    fun isTracking(p: Int): Boolean = p == pid && p != -1

    fun begin(p: Int, x: Float, y: Float, t: Long) {
        pid = p
        downX = x
        downY = y
        n = 0
        firstLetter = -1
        lastKey = -1
        letters.clear()
        add(x, y, t, keyIdx = -1, onLetter = false)
    }

    fun end(p: Int) {
        if (p == pid) reset()
    }

    fun reset() {
        pid = -1
        n = 0
        letters.clear()
    }

    /**
     * One move sample on key [keyIdx] ([onLetter] when it is a letter). True when the touch is now
     * a word stroke, measured against [letterWidthPx].
     */
    fun onMove(p: Int, x: Float, y: Float, t: Long, keyIdx: Int, onLetter: Boolean, letterWidthPx: Float): Boolean {
        if (!isTracking(p)) return false
        add(x, y, t, keyIdx, onLetter)
        if (!onLetter || letterWidthPx <= 0f) return false
        val dx = (x - downX) / letterWidthPx
        val dy = (y - downY) / letterWidthPx
        return handsOver(letters.size, kotlin.math.sqrt(dx * dx + dy * dy))
    }

    /** The samples from the first one on a letter on: (x, y, t). Empty if none. */
    fun stroke(): List<Triple<Float, Float, Long>> {
        if (firstLetter < 0) return emptyList()
        return (firstLetter until n).map { Triple(xs[it], ys[it], ts[it]) }
    }

    private fun add(x: Float, y: Float, t: Long, keyIdx: Int, onLetter: Boolean) {
        if (onLetter && keyIdx != lastKey) letters.add(keyIdx)
        lastKey = keyIdx
        if (n == MAX_SAMPLES) return
        if (onLetter && firstLetter < 0) firstLetter = n
        xs[n] = x
        ys[n] = y
        ts[n] = t
        n++
    }

    companion object {
        /** Letters a case flick off shift may cross: `a` then `q`, or `z` then `x`. */
        const val FLICK_LETTERS = 2

        /** Key widths a case flick off shift travels at most (30dp is about 0.85 kw). */
        const val FLICK_MAX_KW = 2.2f

        private const val MAX_SAMPLES = 256

        /** Whether a touch on shift that crossed [letters] letters and is [travelKw] from its down is a word. */
        fun handsOver(letters: Int, travelKw: Float): Boolean =
            letters > FLICK_LETTERS || (letters > 0 && travelKw > FLICK_MAX_KW)
    }
}
