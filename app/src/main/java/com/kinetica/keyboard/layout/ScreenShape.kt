package com.kinetica.keyboard.layout

/**
 * Whether the keyboard takes its landscape sizes. An unfolded book foldable reports portrait held
 * upright, yet its near-square inner screen is as wide as a turned phone is.
 */
object ScreenShape {

    /**
     * Height over width, in percent, at or below which a wide screen counts as square. Integer
     * percent so the boundary is exact.
     *
     * 130: unfolded foldables run 1.1 to 1.2 once the system bars are taken off (2184 x 1968 and
     * 2176 x 1812 panels), a 16:10 tablet upright 1.54. A 4:3 tablet upright, 1.25, counts too.
     */
    const val SQUARE_SCREEN_MAX_PCT = 130

    /**
     * Landscape when the phone says so, or when [squareToo] is on and the screen is at least
     * [LandscapeArrangement.WIDE_SCREEN_DP] on its short side and square by
     * [SQUARE_SCREEN_MAX_PCT]. A size Android has not filled in (0) leaves the phone's word.
     */
    fun landscape(
        orientationLandscape: Boolean,
        widthDp: Int,
        heightDp: Int,
        smallestWidthDp: Int,
        squareToo: Boolean,
    ): Boolean {
        if (orientationLandscape) return true
        if (!squareToo || widthDp <= 0 || heightDp <= 0) return false
        return smallestWidthDp >= LandscapeArrangement.WIDE_SCREEN_DP &&
            heightDp * 100 <= widthDp * SQUARE_SCREEN_MAX_PCT
    }
}
