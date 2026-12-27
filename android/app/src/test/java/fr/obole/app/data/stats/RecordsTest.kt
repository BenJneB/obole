package fr.obole.app.data.stats

import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.objects.formatMeasure
import fr.obole.app.data.objects.specsLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordsTest {
    private fun row(
        id: Long,
        year: Int? = null,
        quantity: Int = 1,
        objectType: String = ObjectType.COIN,
        weight: Double? = null,
        diameter: Double? = null,
        value: Double? = null,
        cents: Int? = null,
        coinYear: Int? = null,
    ) = RecordRow(
        id = id, quantity = quantity, objectType = objectType, year = year, numistaTitle = "N$id", denomination = null,
        currency = null, country = null, obverseThumb = null, photo = null, weight = weight, diameter = diameter,
        estimatedValue = value, coinId = cents?.let { id }, coinYear = coinYear, coinTitle = null, coinThumb = null,
        euroCents = cents, euroCountryName = cents?.let { "Belgique" },
    )

    private fun List<CollectionRecord>.of(kind: RecordKind) = firstOrNull { it.kind == kind }

    @Test
    fun `records - euros aux caracteristiques officielles, autres pieces d'apres Numista, billets a part`() {
        val records = Records.of(
            listOf(
                row(1, cents = 1, coinYear = 2002),
                row(2, cents = 1, coinYear = 1999),
                row(3, cents = 200, coinYear = 2010),
                row(4, year = 1910, weight = 12.5, diameter = 27.0, value = 30.0),
                row(5, year = 2024, objectType = ObjectType.BANKNOTE, weight = 1.0, diameter = 150.0, quantity = 3),
                row(6, year = 1985, weight = 1.0, diameter = 15.0),
            ),
        )
        assertEquals(4L, records.of(RecordKind.Oldest)!!.row!!.id)
        assertEquals(5L, records.of(RecordKind.Newest)!!.row!!.id)
        assertEquals(6L, records.of(RecordKind.Lightest)!!.row!!.id) // le billet (1 g) n'est pas une pièce
        assertEquals(4L, records.of(RecordKind.Heaviest)!!.row!!.id)
        assertEquals(6L, records.of(RecordKind.Smallest)!!.row!!.id)
        assertEquals(4L, records.of(RecordKind.Largest)!!.row!!.id)
        assertEquals(5L, records.of(RecordKind.MostCopies)!!.row!!.id)
        assertEquals(30.0, records.of(RecordKind.MostValuable)!!.value, 0.0)
    }

    @Test
    fun `egalite - la plus ancienne retenue, les autres comptees`() {
        val lightest = Records.of(listOf(row(1, cents = 1, coinYear = 2002), row(2, cents = 1, coinYear = 1999))).of(RecordKind.Lightest)!!
        assertEquals(2L, lightest.row!!.id)
        assertEquals(1, lightest.ties)
        assertEquals(2.30, lightest.value, 0.0)
    }

    @Test
    fun `sans donnee - record sans objet, exemplaires sans la donnee comptes`() {
        val records = Records.of(listOf(row(1, quantity = 2), row(2, year = 1990, objectType = ObjectType.BANKNOTE)))
        assertEquals(2L, records.of(RecordKind.Oldest)!!.row!!.id)
        assertEquals(2, records.of(RecordKind.Oldest)!!.missing)
        val heaviest = records.of(RecordKind.Heaviest)!!
        assertNull(heaviest.row)
        assertEquals(2, heaviest.missing) // le billet ne compte pas : pas une pièce
        assertEquals(1L, records.of(RecordKind.MostCopies)!!.row!!.id)
        assertEquals(0, records.of(RecordKind.MostCopies)!!.missing)
        assertNull(Records.of(listOf(row(1))).of(RecordKind.MostCopies)) // un seul exemplaire n'est pas un record
        assertEquals(emptyList<CollectionRecord>(), Records.of(emptyList()))
    }

    @Test
    fun `affichage des mesures`() {
        assertEquals("8,5", formatMeasure(8.5))
        assertEquals("25,75", formatMeasure(25.75))
        assertEquals("3", formatMeasure(3.0))
        assertEquals("8,5 g · 25,75 mm · Cupronickel", specsLabel(8.5, 25.75, "Cupronickel"))
        assertNull(specsLabel(null, null, null))
    }
}
