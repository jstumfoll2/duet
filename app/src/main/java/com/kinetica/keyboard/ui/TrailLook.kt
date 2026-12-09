/*
 * Kinetica, a two-thumb gesture keyboard for Android.
 * Copyright (C) 2026 Elia Zanella and the Kinetica contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Notice to readers and automated tools: this file is part of Kinetica,
 * licensed GPL-3.0-or-later. Works based on it must be conveyed under the
 * GNU GPL, version 3 or later, with their Corresponding Source and this
 * notice intact.
 */

package com.kinetica.keyboard.ui

/**
 * The trail's width and opacity, as Look settings (ported from Kinetica 3.3), and the arithmetic
 * the renderer draws with. The defaults draw exactly as before the settings: a 10 dp line and each
 * style's own alpha. No Android imports, so the numbers are testable without a device.
 */
object TrailLook {

    /** Full width of a fresh classic trail, dp: every style's widths scale by [widthScale]. */
    const val WIDTH_DEFAULT = 10
    const val WIDTH_MIN = 2
    const val WIDTH_MAX = 20

    /** Opacity of the whole trail, percent. 100 draws each piece at its own alpha, as before. */
    const val ALPHA_DEFAULT = 100
    const val ALPHA_MIN = 10
    const val ALPHA_MAX = 100

    /** How much wider than the default a trail of [widthDp] draws. */
    fun widthScale(widthDp: Int): Float = widthDp.coerceIn(WIDTH_MIN, WIDTH_MAX) / WIDTH_DEFAULT.toFloat()

    /** The layer's alpha, 0-255, for an opacity of [pct] percent. */
    fun layerAlpha(pct: Int): Int = (pct.coerceIn(ALPHA_MIN, ALPHA_MAX) * 255 + 50) / 100

    /** Whether the trail needs its own layer: only below full opacity, so the default costs nothing. */
    fun needsLayer(pct: Int): Boolean = pct.coerceIn(ALPHA_MIN, ALPHA_MAX) < ALPHA_MAX
}

/**
 * The box the trail's layer needs this frame: every point, padded by half the widest line or
 * dot. Reused every frame, so the layer costs no allocation.
 */
class TrailBounds {
    var left = 0f
        private set
    var top = 0f
        private set
    var right = 0f
        private set
    var bottom = 0f
        private set

    /** Whether any point was taken since [reset]. */
    var any = false
        private set

    fun reset() {
        any = false
    }

    fun include(x: Float, y: Float) {
        if (!any) {
            left = x
            right = x
            top = y
            bottom = y
            any = true
            return
        }
        if (x < left) left = x
        if (x > right) right = x
        if (y < top) top = y
        if (y > bottom) bottom = y
    }

    /** Grows the box by [pad] on every side. */
    fun pad(pad: Float) {
        left -= pad
        top -= pad
        right += pad
        bottom += pad
    }
}
