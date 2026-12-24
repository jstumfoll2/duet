package com.kinetica.keyboard.ui

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Decides whether a touch on backspace is the delete slide or a word that started on backspace.
 *
 * The slide stages a word per step of leftward travel and read only x, so any stroke that left
 * backspace heading left counted. Backspace sits at the end of the bottom letter row, and a
 * stroke that lands on it a little wide and heads up the board to type a word deleted one or two
 * words instead (owner report, 2026-12-24; the batch of that day holds 80 slide deletes, and in
 * 17 of them a word just deleted is typed again within the next three words).
 *
 * The slide now has to be meant:
 *  - Horizontal. Once the touch is [DECIDE_KW] from its down, a rise or fall steeper than
 *    [MAX_SLOPE] (about 35 degrees) before the first word is staged refuses the slide.
 *  - On its row. A staged slide that then climbs more than [MAX_RISE_KW] toward the letters is a
 *    stroke after all: the staged span is dropped.
 *  - Alone. A touch that lands while the other thumb is drawing a word, or within
 *    [MID_WORD_MS] of its lift, is part of that word ([locked]): it never slides.
 *
 * A refused touch is handed to the gesture engine once it has gone further over the letters than a
 * flick does ([FLICK_LETTERS], [FLICK_MAX_KW]), from the first sample
 * that lay on one, with the samples since replayed, as [ShiftSwipe] does for shift. A refused touch
 * that never reaches a letter deletes nothing at lift: it was not a tap.
 */
class BackspaceSwipe {
    enum class Verdict { SLIDE, REFUSED, HANDOVER }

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

    /** Part of a two-thumb word: the slide is off for this touch. */
    var locked = false
        private set

    /** Why the slide was refused, or null while it may still slide. */
    var refusal: String? = null
        private set

    /** Letter keys the touch has entered, for the edge-swipe contact cap. */
    val lettersCrossed: Int get() = letters.size

    /** Refused and moved off the key's tap allowance: the lift is neither a tap nor a slide. */
    var spent = false
        private set

    fun isTracking(p: Int): Boolean = p == pid && p != -1

    fun begin(p: Int, x: Float, y: Float, t: Long, locked: Boolean) {
        pid = p
        downX = x
        downY = y
        n = 0
        firstLetter = -1
        lastKey = -1
        letters.clear()
        this.locked = locked
        refusal = null
        spent = false
        add(x, y, t, keyIdx = -1, onLetter = false)
    }

    fun end(p: Int) {
        if (p == pid) reset()
    }

    fun reset() {
        pid = -1
        n = 0
        letters.clear()
        locked = false
        refusal = null
        spent = false
    }

    /**
     * One move sample on key [keyIdx] ([onLetter] when it is a letter), with key width
     * [letterWidthPx], tap allowance [slopPx], and whether the slide has [staged] a unit yet.
     */
    fun onMove(
        p: Int, x: Float, y: Float, t: Long,
        keyIdx: Int, onLetter: Boolean,
        letterWidthPx: Float, slopPx: Float, staged: Boolean,
    ): Verdict {
        if (!isTracking(p)) return Verdict.SLIDE
        add(x, y, t, keyIdx, onLetter)
        val left = downX - x
        val dy = y - downY
        val travel = sqrt(left * left + dy * dy)
        if (refusal == null && letterWidthPx > 0f) {
            refusal = refuses(locked, staged, left / letterWidthPx, dy / letterWidthPx, travel > slopPx)
        }
        if (refusal == null) return Verdict.SLIDE
        if (travel > slopPx) spent = true
        val word = onLetter && firstLetter >= 0 && letterWidthPx > 0f && handsOver(letters.size, travel / letterWidthPx)
        return if (word) Verdict.HANDOVER else Verdict.REFUSED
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
        /** Travel from the down, in key widths, before the slide's direction is judged. */
        const val DECIDE_KW = 0.6f

        /** Steepest rise or fall per unit of leftward travel a slide may make: tan 35 degrees. */
        const val MAX_SLOPE = 0.7f

        /** How far a staged slide may climb toward the letters, in key widths (a row is ~1.4). */
        const val MAX_RISE_KW = 1.0f

        /**
         * Letters a flick off backspace may cross and still be backspace's own swipe (up types
         * `!` or the user's binding). A flick up lands on the key above and maybe one more, so a
         * refused touch becomes a word only past this, as shift's does ([ShiftSwipe.FLICK_LETTERS]).
         * Handing over sooner took the flick to the letters and lost its shortcut (owner report,
         * 2026-12-24, after PR #201).
         */
        const val FLICK_LETTERS = ShiftSwipe.FLICK_LETTERS

        /** Key widths a flick off backspace travels at most before it reads as a word. */
        const val FLICK_MAX_KW = ShiftSwipe.FLICK_MAX_KW

        /** Whether a refused touch that crossed [letters] letters and is [travelKw] from its down is a word. */
        fun handsOver(letters: Int, travelKw: Float): Boolean = ShiftSwipe.handsOver(letters, travelKw)

        /** A backspace landing this soon after a letter stroke's lift is part of the word. */
        const val MID_WORD_MS = 150L

        private const val MAX_SAMPLES = 256

        /** Whether a touch landing on backspace is part of a two-thumb word. */
        fun locks(otherSwiping: Boolean, sinceLetterLiftMs: Long): Boolean =
            otherSwiping || sinceLetterLiftMs in 0 until MID_WORD_MS

        /**
         * Why a touch [leftKw] left of its down and [dyKw] below it (both in key widths) is not
         * the delete slide, or null if it still may be. [pastSlop] when it has left the key's tap
         * allowance.
         */
        fun refuses(locked: Boolean, staged: Boolean, leftKw: Float, dyKw: Float, pastSlop: Boolean): String? {
            val travelKw = sqrt(leftKw * leftKw + dyKw * dyKw)
            return when {
                locked && pastSlop -> "twothumb"
                staged && -dyKw > MAX_RISE_KW -> "rose"
                !staged && travelKw >= DECIDE_KW && abs(dyKw) > MAX_SLOPE * leftKw.coerceAtLeast(0f) -> "steep"
                else -> null
            }
        }
    }
}
