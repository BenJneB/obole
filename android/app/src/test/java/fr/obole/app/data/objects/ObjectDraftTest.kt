package fr.obole.app.data.objects

import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.numista.NumistaCurrency
import fr.obole.app.data.numista.NumistaIssuer
import fr.obole.app.data.numista.NumistaType
import fr.obole.app.data.numista.NumistaTypeDetail
import fr.obole.app.data.numista.NumistaValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saisie d'une fiche : conversion des champs tapés, erreurs, tags, pré-remplissage Numista. */
class ObjectDraftTest {
    private val draft = ObjectDraft(objectType = ObjectType.BANKNOTE)

    @Test
    fun `tags normalises comme en v1`() {
        assertEquals("pays-bas, album 2", normalizeTags(" pays-bas,  album   2,Album 2 ,, "))
        assertNull(normalizeTags(" , "))
        assertEquals(listOf("pays-bas", "album 2"), splitTags("pays-bas, album 2"))
    }

    @Test
    fun `champs convertis a l'enregistrement`() {
        val item = draft.copy(
            country = " France ", year = "1993", acquiredPrice = "12,5", estimatedValue = "3", acquiredDate = "2026-12-14",
            tags = "b, a", notes = "  ", mintMark = "",
        ).toEntity(createdAt = 1, updatedAt = 2)
        assertEquals("France", item.country)
        assertEquals(1993, item.year)
        assertEquals(12.5, item.acquiredPrice!!, 0.0)
        assertEquals(3.0, item.estimatedValue!!, 0.0)
        assertEquals("2026-12-14", item.acquiredDate)
        assertEquals("b, a", item.tags)
        assertNull(item.notes)
        assertNull(item.mintMark)
        assertEquals(ObjectType.BANKNOTE, item.objectType)
    }

    @Test
    fun `saisies invalides signalees`() {
        val bad = draft.copy(quantity = 0, year = "19x3", acquiredDate = "14/12/2026", acquiredPrice = "-2", estimatedValue = "abc")
        assertEquals(DraftField.entries.toSet(), bad.errors())
        assertTrue(draft.copy(year = "-44").errors().isEmpty()) // av. J.-C.
        assertEquals(setOf(DraftField.Year), draft.copy(year = "0").errors())
    }

    @Test
    fun `aller-retour fiche - objet - fiche`() {
        val original = draft.copy(country = "Belgique", year = "1950", estimatedValue = "2,50", tags = "a", photos = mapOf("obverse" to "photos/x.jpg"))
        val back = ObjectDraft.from(original.toEntity(1, 1), original.photos)
        assertEquals(original, back)
        assertEquals("2,50", formatAmount(2.5))
        assertEquals("3", formatAmount(3.0))
    }

    @Test
    fun `pre-remplissage Numista, annee seulement si unique`() {
        val type = NumistaType(id = 42, title = "100 Francs", issuer = NumistaIssuer("france", "France"), minYear = 1978, maxYear = 1995, obverseThumbnail = "o")
        val detail = NumistaTypeDetail(
            id = 42, url = "https://fr.numista.com/42", title = "100 Francs Delacroix", minYear = 1978, maxYear = 1995,
            value = NumistaValue("100 Francs", NumistaCurrency("Franc")),
        )
        val withDetail = numistaDraft(ObjectType.BANKNOTE, type, detail)
        assertEquals("100 Francs Delacroix", withDetail.numistaTitle)
        assertEquals("100 Francs", withDetail.denomination)
        assertEquals("Franc", withDetail.currency)
        assertEquals("", withDetail.year)
        assertEquals("o", withDetail.obverseThumb)
        assertEquals("france", withDetail.issuerCode)

        val searchOnly = numistaDraft(ObjectType.COIN, type.copy(maxYear = 1978), null)
        assertEquals("1978", searchOnly.year)
        assertEquals("France", searchOnly.country)
        assertNull(searchOnly.numistaUrl)
    }

    @Test
    fun `titre affiche`() {
        assertEquals("N", objectTitle("N", "5", "francs"))
        assertEquals("5 francs", objectTitle(null, "5", "francs"))
        assertNull(objectTitle(" ", null, ""))
    }

    @Test
    fun `section Euro de collection, monnaie par defaut si le detail manque`() {
        val type = NumistaType(id = 5, title = "5 Euros (Boson de Higgs)", issuer = NumistaIssuer("belgique", "Belgique"))
        assertEquals("Euro", numistaDraft(ObjectType.COIN, type, null, defaultCurrency = "Euro").currency)
        // La monnaie de la fiche Numista prime
        val detail = NumistaTypeDetail(id = 5, value = NumistaValue("5 Euros", NumistaCurrency("Euro")))
        assertEquals("Euro", numistaDraft(ObjectType.COIN, type, detail).currency)
        assertEquals("", numistaDraft(ObjectType.COIN, type, null).currency)
    }

    @Test
    fun `resultats Numista des pays euro en premier, ordre garde sinon`() {
        val results = listOf(
            NumistaType(id = 1, issuer = NumistaIssuer("suisse", "Suisse")),
            NumistaType(id = 2, issuer = NumistaIssuer("belgique", "Belgique")),
            NumistaType(id = 3),
            NumistaType(id = 4, issuer = NumistaIssuer("france", "France")),
        )
        assertEquals(listOf(2L, 4L, 1L, 3L), euroIssuersFirst(results, setOf("belgique", "france")).map { it.id })
    }

    @Test
    fun `fiche euro - pays de la zone euro et frappee depuis 1999`() {
        val euro = setOf("belgique", "france")
        assertTrue(isEuroType(NumistaType(id = 1, issuer = NumistaIssuer("belgique", "Belgique"), minYear = 2014), euro))
        assertTrue(isEuroType(NumistaType(id = 2, issuer = NumistaIssuer("france", "France")), euro))
        assertFalse(isEuroType(NumistaType(id = 3, issuer = NumistaIssuer("france", "France"), minYear = 1960), euro))
        assertFalse(isEuroType(NumistaType(id = 4, issuer = NumistaIssuer("suisse", "Suisse"), minYear = 2014), euro))
        assertFalse(isEuroType(NumistaType(id = 5, minYear = 2014), euro))
    }
}
