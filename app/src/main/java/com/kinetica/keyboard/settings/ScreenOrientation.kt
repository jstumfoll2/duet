package com.kinetica.keyboard.settings

import android.content.SharedPreferences
import android.content.res.Configuration
import com.kinetica.keyboard.layout.ScreenShape

/**
 * The one landscape question every screen asks: the keyboard, its settings, the image cut and the
 * tutor all read the same sizes, so they read them by the same rule ([ScreenShape]).
 */
object ScreenOrientation {

    fun landscape(config: Configuration, prefs: SharedPreferences): Boolean = ScreenShape.landscape(
        orientationLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE,
        widthDp = config.screenWidthDp,
        heightDp = config.screenHeightDp,
        smallestWidthDp = config.smallestScreenWidthDp,
        squareToo = prefs.getBoolean(Prefs.SQUARE_AS_LANDSCAPE, Prefs.DEFAULT_SQUARE_AS_LANDSCAPE),
    )
}
