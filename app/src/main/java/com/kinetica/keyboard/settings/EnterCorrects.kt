package com.kinetica.keyboard.settings

/**
 * When Enter lets a tapped word's correction in: always, only where it writes a newline, or never.
 * A setting, not a guess: a search box and a chat box both run an action, and only the user knows
 * which of them wants the letters as typed (#78).
 */
enum class EnterCorrects(val value: String) {
    ALWAYS("always"),
    NEW_LINE("newline"),
    NEVER("never"),
    ;

    companion object {
        fun fromPref(value: String?): EnterCorrects = entries.firstOrNull { it.value == value } ?: ALWAYS
    }
}
