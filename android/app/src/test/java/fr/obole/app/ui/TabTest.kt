package fr.obole.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TabTest {
    @Test
    fun `cinq onglets dans l'ordre de la barre`() {
        assertEquals(listOf("Euro", "Commemo", "Coins", "Banknotes", "Settings"), Tab.entries.map { it.name })
    }

    @Test
    fun `onglet enregistre retrouve, inconnu ou absent ramene a Euro`() {
        assertEquals(Tab.Banknotes, Tab.fromName("Banknotes"))
        assertEquals(Tab.Euro, Tab.fromName("Inconnu"))
        assertEquals(Tab.Euro, Tab.fromName(null))
    }
}
