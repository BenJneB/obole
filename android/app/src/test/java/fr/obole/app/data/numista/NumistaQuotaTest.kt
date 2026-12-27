package fr.obole.app.data.numista

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumistaQuotaTest {
    @Test
    fun `alerte au-dela du seuil, requetes prevues comprises`() {
        assertFalse(NumistaQuota.isHigh(NumistaQuota.ALERT))
        assertTrue(NumistaQuota.isHigh(NumistaQuota.ALERT + 1))
        assertFalse(NumistaQuota.isHigh(NumistaQuota.ALERT - 50, planned = 50))
        assertTrue(NumistaQuota.isHigh(NumistaQuota.ALERT - 50, planned = 51))
    }
}
