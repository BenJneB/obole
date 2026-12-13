package fr.obole.app.data.eurik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Lecteur .xls sur les fichiers synthétiques de scripts/make_eurik_test_files.py (écrits par xlwt). */
class XlsReaderTest {
    private fun sheet(name: String) = XlsReader.readFirstSheet(javaClass.getResourceAsStream("/eurik/$name")!!.readBytes())

    @Test
    fun `monnaie courante - textes, nombres RK et MULRK, cellules vides`() {
        val rows = sheet("RegCoins_2026-12-13_10-00.xls")
        assertEquals(7, rows.size)
        assertEquals(listOf("Pays", "Années", "Série", "2 euro"), rows[0].take(4))
        assertEquals(listOf("Allemagne", "2002-2026", null, 5.0, 5.0, 4.0, 3.0, 2.0, 1.0, 0.0, 0.0), rows[1])
        assertEquals(listOf("Belgique", "2008", "Les erreurs", 1.0), rows[3].take(4))
        assertNull(rows[3][4]) // valeur absente de la série
        assertEquals("Saint Marin", rows[4][0])
    }

    @Test
    fun `commemoratives - table des textes coupee en plusieurs blocs, accents et euro`() {
        val rows = sheet("CommCoins_2026-12-13_10-00.xls")
        assertEquals(608, rows.size)
        assertEquals(listOf("Année", "Pays", "Série", "Titre", "Quantité"), rows[0])
        assertEquals(listOf(2012.0, "Allemagne", "Normales", "Château de Neuschwanstein (Bavière)", 5.0), rows[1])
        assertEquals("Pièce annoncée 2 € — titre provisoire", rows[5][3])
        assertNull(rows[6][0])
        // Les 600 titres de remplissage, de part et d'autre des coupures de la table des textes
        for (i in 0 until 600) {
            val expected = if (i % 3 == 0) "Commémorative n°$i — 2 € « édition spéciale »" else "Pièce de test numéro $i éè"
            assertEquals(expected, rows[8 + i][3])
            assertEquals((2004 + i % 20).toDouble(), rows[8 + i][0])
        }
    }

    @Test(expected = XlsException::class)
    fun `fichier qui n'est pas un xls`() {
        XlsReader.readFirstSheet("Pays;Années\nAllemagne;2002".toByteArray() + ByteArray(600))
    }
}
