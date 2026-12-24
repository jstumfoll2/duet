package com.kinetica.keyboard.data

import com.kinetica.keyboard.engine.KineticaConstants
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An import made before the cap, too big to load, stays closed until it is imported again. */
class ImportCapTest {

    @Test
    fun anImportWithinTheCapOpens() {
        val cap = KineticaConstants.IMPORT_MAX_ADDED_ROWS
        assertTrue(DictionaryStore.ImportCap.opens(null, cap))
        assertTrue(DictionaryStore.ImportCap.opens(0, cap))
        assertTrue(DictionaryStore.ImportCap.opens(cap, cap))
        assertFalse(DictionaryStore.ImportCap.opens(cap + 1, cap))
    }
}
