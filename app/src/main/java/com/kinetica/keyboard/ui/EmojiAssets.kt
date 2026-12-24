package com.kinetica.keyboard.ui

import android.content.Context
import android.graphics.Paint
import android.util.Log
import java.io.IOException

/**
 * The emoji set and its search words, read from assets once and shared by the pane and the
 * search panel. The set reaches Unicode 16 and ZWJ sequences, newer than many phones' fonts, so
 * what the font cannot draw as one glyph is left out here, once, not as a tofu box or as parts.
 *
 * Never throws: an empty pane is an inconvenience, a dead IME leaves the user unable to type.
 *
 * In Duet one instance is shared by the picker (main thread) and the bar's emoji index (built
 * on the database thread), so the glyph check and the word cache are synchronized. Ported from
 * upstream Kinetica 3.0.
 */
class EmojiAssets(private val context: Context) {

    private val glyphPaint = Paint()

    @Synchronized
    fun canDraw(ch: String): Boolean = glyphPaint.hasGlyph(ch)

    val catalog: EmojiCatalog by lazy {
        read("emoji/emoji.tsv") { EmojiCatalog.parse(it, ::canDraw) } ?: EmojiCatalog(emptyList())
    }

    /**
     * The kaomoji (from upstream Kinetica 4.0): text, not emoji, so checked a character at a
     * time, never as one glyph. Searched in English on their own lines' words.
     */
    val kaomoji: EmojiCatalog by lazy {
        read("emoji/kaomoji.tsv") { EmojiCatalog.parse(it) { t -> EmojiCatalog.drawsAsText(t, ::canDraw) } }
            ?: EmojiCatalog(emptyList())
    }

    val kaomojiWords: List<EmojiCatalog.Words> by lazy { kaomoji.ownWords() }

    fun isKaomoji(text: String): Boolean = text in kaomoji.texts

    private val words = HashMap<String, List<EmojiCatalog.Words>>()

    /** One language's words, loaded on its first search; a language without a file has none. */
    @Synchronized
    fun words(lang: String): List<EmojiCatalog.Words> =
        words.getOrPut(lang) { read("emoji/kw_$lang.tsv") { EmojiCatalog.parseWords(it) } ?: emptyList() }

    private fun <T> read(path: String, parse: (Sequence<String>) -> T): T? = try {
        context.assets.open(path).bufferedReader().useLines(parse)
    } catch (e: IOException) {
        Log.w(TAG, "emoji asset unreadable: $path", e)
        null
    } catch (e: RuntimeException) {
        Log.w(TAG, "emoji asset unusable: $path", e)
        null
    }

    private companion object {
        const val TAG = "EmojiAssets"
    }
}
