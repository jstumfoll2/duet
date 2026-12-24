package com.kinetica.keyboard.ime

import com.kinetica.keyboard.settings.EnterCorrects

/** Which Enter ends the word, if any: [NEWLINE] writes one, [ACTION] runs the field's action. */
internal enum class EnterKind { NONE, NEWLINE, ACTION }

/**
 * Whether the delimiter [enter] lets a tapped word's correction in under [choice] (upstream
 * Kinetica 4.0). Any other delimiter always does; Enter by the setting, so a search can run on the
 * letters typed.
 */
internal fun enterMayCorrect(choice: EnterCorrects, enter: EnterKind): Boolean = when {
    enter == EnterKind.NONE -> true
    choice == EnterCorrects.ALWAYS -> true
    choice == EnterCorrects.NEW_LINE -> enter == EnterKind.NEWLINE
    else -> false
}
