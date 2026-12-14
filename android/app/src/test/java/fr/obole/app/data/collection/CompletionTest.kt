package fr.obole.app.data.collection

import fr.obole.app.data.db.CommemorativeRow
import org.junit.Assert.assertEquals
import org.junit.Test

class CompletionTest {
    private fun row(id: Long, quantity: Int, variant: Boolean = false, announced: Boolean = false, retired: Boolean = false) =
        CommemorativeRow(id, "DE", "Allemagne", 2026, "t$id", variant, common = false, announced, retired, thumb = null, quantity = quantity)

    private val rows = listOf(
        row(1, quantity = 2),
        row(2, quantity = 0),
        row(3, quantity = 1, variant = true),
        row(4, quantity = 0, announced = true),
        row(5, quantity = 1, retired = true), // retirée mais possédée : listée, pas comptée
    )

    @Test
    fun `annoncees et retirees jamais comptees, varietes selon le reglage`() {
        assertEquals(Completion(owned = 1, existing = 2), Commemoratives(rows, includeVariants = false).completion())
        assertEquals(Completion(owned = 2, existing = 3), Commemoratives(rows, includeVariants = true).completion())
    }
}
