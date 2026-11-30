package com.kinetica.keyboard.settings

import com.kinetica.keyboard.settings.PersonalWordRows.Order
import com.kinetica.keyboard.settings.PersonalWordRows.Row
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The learned-words list sorted to review what was learned lately: by when a word was added or
 * last used, newest first, as well as by count and by word.
 */
class PersonalWordOrderTest {

    private val day = 86_400_000L

    // `qd` is a fresh misfire, `casa` an old word typed today, `zorro` old and idle.
    private val rows = listOf(
        Row("casa", 9, addedAt = 1 * day, usedAt = 30 * day),
        Row("qd", 2, addedAt = 29 * day, usedAt = 29 * day),
        Row("zorro", 3, addedAt = 2 * day, usedAt = 5 * day),
        Row("abeja", 3, addedAt = 2 * day, usedAt = 5 * day),
    )

    private fun words(order: Order) = PersonalWordRows.ordered(rows, order).map { it.word }

    @Test
    fun mostUsedIsTheCountOrderTheListAlwaysHad() {
        assertEquals(listOf("casa", "abeja", "zorro", "qd"), words(Order.MOST_USED))
        assertEquals(
            PersonalWordRows.sortedForDisplay(rows.map { it.word to it.count }).map { it.first },
            words(Order.MOST_USED),
        )
    }

    @Test
    fun newestAddedPutsAFreshMisfireFirst() {
        assertEquals(listOf("qd", "abeja", "zorro", "casa"), words(Order.ADDED))
    }

    @Test
    fun lastUsedPutsTodaysWordFirst() {
        assertEquals(listOf("casa", "qd", "abeja", "zorro"), words(Order.USED))
    }

    @Test
    fun aToZIsByWord() {
        assertEquals(listOf("abeja", "casa", "qd", "zorro"), words(Order.A_TO_Z))
    }

    @Test
    fun onlyTheDateOrdersShowADate() {
        val qd = rows[1]
        assertEquals(29 * day, PersonalWordRows.shownDate(qd, Order.ADDED))
        assertEquals(29 * day, PersonalWordRows.shownDate(qd, Order.USED))
        assertNull(PersonalWordRows.shownDate(qd, Order.MOST_USED))
        assertNull(PersonalWordRows.shownDate(qd, Order.A_TO_Z))
        // A row with no date shows none, not 1970.
        assertNull(PersonalWordRows.shownDate(Row("x", 1, 0L, 0L), Order.ADDED))
        assertNull(PersonalWordRows.shownDate(Row("x", 1, 0L, 0L), Order.USED))
    }

    private fun res(rel: String): String {
        val direct = Paths.get("src/main/res/$rel")
        val p: Path = if (Files.exists(direct)) direct else Paths.get("app/src/main/res/$rel")
        if (!Files.exists(p)) throw AssertionError("$rel not found")
        return Files.newBufferedReader(p).use { it.readText() }
    }

    private fun items(xml: String, name: String): List<String> {
        val block = Regex("""<string-array name="$name"[^>]*>(.*?)</string-array>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1) ?: return emptyList()
        return Regex("""<item>([^<]*)</item>""").findAll(block).map { it.groupValues[1] }.toList()
    }

    @Test
    fun thePickerNamesEveryOrderInBothLanguages() {
        // The picker's position is the enum's ordinal: one label per order, in its order.
        for (dir in listOf("values", "values-it")) {
            assertEquals(dir, Order.values().size, items(res("$dir/arrays.xml"), "dict_words_order_entries").size)
        }
        assertEquals("Newest added", items(res("values/arrays.xml"), "dict_words_order_entries")[Order.ADDED.ordinal])
    }
}
