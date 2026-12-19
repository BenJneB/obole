package fr.obole.app.data.objects

import fr.obole.app.data.db.ObjectRow
import fr.obole.app.data.db.ObjectStatsRow
import fr.obole.app.data.db.ObjectType
import org.junit.Assert.assertEquals
import org.junit.Test

/** Recherche, filtres et tri des listes Pièces / Billets ; totaux de l'écran Stats. */
class ObjectFiltersTest {
    private fun row(id: Long, country: String?, year: Int?, value: Double? = null, title: String? = null, tags: String? = null, condition: String? = null) =
        ObjectRow(
            id = id, quantity = 1, country = country, denomination = null, currency = null, year = year, numistaId = id * 100,
            numistaTitle = title, condition = condition, storageLocation = null, tags = tags, notes = null,
            estimatedValue = value, createdAt = id, photo = null, obverseThumb = null,
        )

    private val rows = listOf(
        row(3, "Égypte", 1990, 2.0, "1 Pound Toutânkhamon", "album 2"),
        row(2, "Belgique", 1950, null, "5 Francs", condition = "SUP"),
        row(1, null, null, 10.0, "Jeton"),
    )

    @Test
    fun `recherche sans accents ni casse, sur plusieurs mots et le N#`() {
        assertEquals(listOf(3L), ObjectFilters(query = "egypte TOUTANKHAMON").apply(rows).map { it.id })
        assertEquals(listOf(2L), ObjectFilters(query = "N#200").apply(rows).map { it.id })
        assertEquals(emptyList<Long>(), ObjectFilters(query = "egypte francs").apply(rows).map { it.id })
    }

    @Test
    fun `filtres pays, etat, tag`() {
        assertEquals(listOf(2L), ObjectFilters(country = "Belgique").apply(rows).map { it.id })
        assertEquals(listOf(2L), ObjectFilters(condition = "SUP").apply(rows).map { it.id })
        assertEquals(listOf(3L), ObjectFilters(tag = "Album 2").apply(rows).map { it.id })
    }

    @Test
    fun `tris, valeurs absentes en dernier`() {
        assertEquals(listOf(3L, 2L, 1L), ObjectFilters().apply(rows).map { it.id }) // ordre de la requête (récents)
        assertEquals(listOf(2L, 3L, 1L), ObjectFilters(sort = ObjectSort.Country).apply(rows).map { it.id })
        assertEquals(listOf(2L, 3L, 1L), ObjectFilters(sort = ObjectSort.Year).apply(rows).map { it.id })
        assertEquals(listOf(1L, 3L, 2L), ObjectFilters(sort = ObjectSort.Value).apply(rows).map { it.id })
    }

    @Test
    fun `totaux par nature et pays les plus representes`() {
        val stats = ObjectStats.of(
            listOf(
                ObjectStatsRow(ObjectType.COIN, "France", items = 2, pieces = 5, value = 3.0),
                ObjectStatsRow(ObjectType.COIN, null, items = 1, pieces = 1, value = 0.0),
                ObjectStatsRow(ObjectType.BANKNOTE, "France", items = 1, pieces = 1, value = 20.0),
                ObjectStatsRow(ObjectType.BANKNOTE, "Belgique", items = 1, pieces = 2, value = 0.0),
            ),
        )
        assertEquals(ObjectTotals(items = 3, pieces = 6, countries = 1, value = 3.0), stats.coins)
        assertEquals(ObjectTotals(items = 2, pieces = 3, countries = 2, value = 20.0), stats.banknotes)
        assertEquals(listOf("France" to 6, "Belgique" to 2), stats.topCountries)
    }

    @Test
    fun `monnaie euro reconnue, fiche Numista ou saisie libre`() {
        listOf("Euro", "euros", " EURO ", "€").forEach { assertEquals(it, true, isEuroCurrency(it)) }
        listOf(null, "", "Franc", "Diner", "European Currency Unit").forEach { assertEquals(it, false, isEuroCurrency(it)) }
    }

    @Test
    fun `sections des pieces, euro de collection et autres pays`() {
        val higgs = row(10, "Belgique", 2024, title = "5 Euros (Boson de Higgs)").copy(currency = "Euro")
        val franc = row(11, "France", 1960, title = "5 Francs").copy(currency = "Franc")
        val free = row(12, null, null).copy(currency = null)
        val all = listOf(higgs, franc, free)
        assertEquals(listOf(10L), all.filter(CoinSection.Euro::keeps).map { it.id })
        assertEquals(listOf(11L, 12L), all.filter(CoinSection.World::keeps).map { it.id })
    }
}
