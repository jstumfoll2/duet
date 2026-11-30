package com.kinetica.keyboard.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** The hand-over keep table (upstream Kinetica 3.2) reads exactly what the formula does. */
class HandoverKeepTableTest {
    private fun formula(back: Long): Float =
        Math.pow(KineticaConstants.HANDOVER_CHARGE_KEEP.toDouble(), KineticaConstants.handoverExcess(back).toDouble()).toFloat()

    @Test
    fun everyStepUpToTheChargeMaxIsTheFormula() {
        for (back in KineticaConstants.HANDOVER_ALLOWANCE_MS + 1..KineticaConstants.HANDOVER_CHARGE_MAX_MS) {
            assertEquals("$back ms", formula(back).toRawBits(), KineticaConstants.handoverKeep(back).toRawBits())
        }
    }

    @Test
    fun insideTheAllowanceKeepsAllAndPastTheTableTheFormulaRuns() {
        assertEquals(1f, KineticaConstants.handoverKeep(KineticaConstants.HANDOVER_ALLOWANCE_MS), 0f)
        assertEquals(1f, KineticaConstants.handoverKeep(0L), 0f)
        val past = KineticaConstants.HANDOVER_CHARGE_MAX_MS + 250
        assertEquals(formula(past), KineticaConstants.handoverKeep(past), 0f)
    }
}
