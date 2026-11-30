package com.kinetica.keyboard.ime

import java.nio.file.Files
import java.nio.file.Paths

/**
 * The text of a main source file, for wiring tests on code that needs a live editor. Run from the
 * app module or the repository root; a missing file fails, as a skipped test would pass.
 */
internal object ImeSourceText {

    fun read(file: String = "ime/KineticaIME.kt"): String {
        val rel = "src/main/java/com/kinetica/keyboard/$file"
        val p = listOf(Paths.get(rel), Paths.get("app/$rel")).firstOrNull { Files.exists(it) }
            ?: throw AssertionError("$file not found")
        return Files.newBufferedReader(p).use { it.readText() }
    }

    /** The body of the first function whose declaration starts with [decl], up to its closing brace at 4 spaces. */
    fun body(decl: String, file: String = "ime/KineticaIME.kt"): String {
        val src = read(file)
        val start = src.indexOf(decl)
        if (start < 0) throw AssertionError("$decl not found in $file")
        val end = src.indexOf("\n    }\n", start)
        return src.substring(start, if (end < 0) src.length else end)
    }
}
