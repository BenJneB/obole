package fr.obole.app.data.stats

import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.ObjectType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SpreadTest {
    /** Asset réel, construit par scripts/build_world_map.py (le test tourne depuis le module app). */
    private val map by lazy { WorldMap.parse(File("src/main/assets/world_map.json").readText()) }

    private fun row(
        quantity: Int = 1,
        objectType: String = ObjectType.COIN,
        issuer: String? = null,
        country: String? = null,
        year: Int? = null,
        euroCountry: String? = null,
        euroKind: String? = null,
        euroYear: Int? = null,
        euroType: Boolean = false,
    ) = SpreadRow(quantity, objectType, issuer, country, year, euroCountry, euroKind, euroYear, euroType)

    @Test
    fun `pays - catalogue euro, emetteur Numista (historique compris), nom saisi`() {
        assertEquals("BE", map.countryOf("BE", null, null))
        assertEquals("DE", map.countryOf(null, "allemagne", "Allemagne, République fédérale d'"))
        assertEquals("RU", map.countryOf(null, "ancienne_urss", null))
        assertEquals("RS", map.countryOf(null, "yougoslavie", null))
        assertEquals("JP", map.countryOf(null, "japon", null))
        assertEquals("BE", map.countryOf(null, null, "  Belgique "))
        assertEquals("ES", map.countryOf(null, null, "Espagne"))
        assertNull(map.countryOf(null, null, "Atlantide"))
    }

    @Test
    fun `micro-Etats de la zone euro en points, toucher un pays`() {
        listOf("VA", "SM", "MC", "AD", "MT").forEach { assertTrue(it, map.country(it)?.let { c -> c.dot != null || c.rings.isNotEmpty() } == true) }
        val vatican = map.country("VA")!!.dot!!
        assertEquals("VA", map.countryAt(vatican.x + 1, vatican.y, dots = listOf("VA"), dotRadius = 5f)?.code)
        // Centre de la France métropolitaine (2,5° E, 46,5° N) projeté à la main n'est pas nécessaire : un point
        // intérieur d'un de ses anneaux suffit
        val fr = map.country("FR")!!
        val ring = fr.rings.maxBy { it.size }
        val cx = (0 until ring.size step 2).map { ring[it] }.average().toFloat()
        val cy = (1 until ring.size step 2).map { ring[it] }.average().toFloat()
        assertEquals("FR", map.countryAt(cx, cy)?.code)
    }

    @Test
    fun `repartition par pays et par annee`() {
        val spread = Spread.of(
            listOf(
                row(quantity = 2, euroCountry = "BE", euroKind = CoinEntity.KIND_REGULAR, euroYear = 2002),
                row(euroCountry = "FR", euroKind = CoinEntity.KIND_COMMEMORATIVE, euroYear = 2008),
                row(euroCountry = "DE", euroType = true),
                row(issuer = "belgique", year = 1971),
                row(objectType = ObjectType.BANKNOTE, country = "Roumanie", year = 2005),
                row(country = "Atlantide", year = 1975),
                row(quantity = 0, issuer = "japon", year = 1985),
            ),
            map,
        )
        assertEquals(mapOf("BE" to 3, "FR" to 1, "DE" to 1, "RO" to 1), spread.byCountry)
        assertEquals(1, spread.unplaced)
        assertEquals(1, spread.undated)
        val decades = spread.byDecade()
        assertEquals(mapOf(SpreadCategory.Coins to 2), decades[1970])
        assertEquals(
            mapOf(SpreadCategory.EuroRegular to 2, SpreadCategory.EuroCommemorative to 1, SpreadCategory.Banknotes to 1),
            decades[2000],
        )
        assertEquals(10, spread.yearsOf(2000).size)
        assertEquals(mapOf(SpreadCategory.EuroRegular to 2), spread.yearsOf(2000)[2002])
    }

    @Test
    fun `filtre par categorie - billets seuls`() {
        val rows = listOf(
            row(quantity = 2, euroCountry = "BE", euroKind = CoinEntity.KIND_REGULAR, euroYear = 2002),
            row(objectType = ObjectType.BANKNOTE, country = "Roumanie", year = 2005),
            row(issuer = "belgique", year = 1971),
        )
        val notes = Spread.of(rows, map, setOf(SpreadCategory.Banknotes))
        assertEquals(mapOf("RO" to 1), notes.byCountry)
        assertEquals(mapOf(2000 to mapOf(SpreadCategory.Banknotes to 1)), notes.byDecade())
        val coins = Spread.of(rows, map, setOf(SpreadCategory.EuroRegular, SpreadCategory.Coins))
        assertEquals(mapOf("BE" to 3), coins.byCountry)
    }

    @Test
    fun `legende coherente avec les couleurs`() {
        for (max in 1..600) {
            val ranges = levelRanges(max, 4)
            for (count in 1..max) {
                val level = colorLevel(count, max, 4)
                assertTrue("max $max, $count -> $level, ${ranges[level]}", count in ranges[level])
            }
        }
        assertEquals(-1, colorLevel(0, 10, 4))
        assertEquals(3, colorLevel(10, 10, 4))
        assertEquals(0, colorLevel(1, 10, 4))
    }
}
