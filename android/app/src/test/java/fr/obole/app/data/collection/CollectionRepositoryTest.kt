package fr.obole.app.data.collection

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Grille et panneau d'une case : quantités par lettre, placement des « à préciser », avancement par pays. */
@RunWith(RobolectricTestRunner::class)
class CollectionRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
    private val repo = CollectionRepository(db, now = { 1_000L })
    private val dao = db.collectionDao()

    private val catalog = """
        {"format":1,"version":"t1",
         "countries":[{"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0},
                      {"code":"BE","name":"Belgique","numista_issuer":"belgique","order":1}],
         "series":[{"key":"DE:2002","country":"DE","label":"","year_from":2002,"year_to":2003,"variant":false},
                   {"key":"DE:2002:erreurs","country":"DE","label":"Erreurs","year_from":2002,"year_to":2002,"variant":true}],
         "coins":[
          {"key":"R:DE:2002:2002:200","kind":"regular","country":"DE","year":2002,"cents":200,"series":"DE:2002",
           "mints":[{"mark":"A"},{"mark":"J"}]},
          {"key":"R:DE:2002:2003:200","kind":"regular","country":"DE","year":2003,"cents":200,"series":"DE:2002"},
          {"key":"R:DE:2002:erreurs:2002:200","kind":"regular","country":"DE","year":2002,"cents":200,
           "series":"DE:2002:erreurs","variant":true}]}
    """.trimIndent()

    private var coin2002 = 0L
    private var coin2003 = 0L

    @Before
    fun setUp() = runBlocking {
        CatalogLoader(db) { catalog.reader() }.load()
        coin2002 = db.catalogDao().coin("R:DE:2002:2002:200")!!.id
        coin2003 = db.catalogDao().coin("R:DE:2002:2003:200")!!.id
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `plus et moins par lettre, objet supprime a zero`() = runBlocking {
        repo.adjust(coin2002, "A", 1)
        repo.adjust(coin2002, "A", 1)
        repo.adjust(coin2002, null, 1)
        assertEquals(3, dao.gridCells("DE").first().single { it.coinId == coin2002 }.quantity)

        repo.adjust(coin2002, null, -1)
        repo.adjust(coin2002, null, -1) // jamais en dessous de 0
        assertNull(dao.coinItem(coin2002, null))
        assertEquals(2, dao.coinItem(coin2002, "A")!!.quantity)
    }

    @Test
    fun `placer un exemplaire a preciser`() = runBlocking {
        dao.insert(ItemEntity(quantity = 2, euroSeriesKey = "DE:2002", cents = 200, createdAt = 0, updatedAt = 0))

        assertTrue(repo.place(coin2002, "DE:2002", 200, "J"))
        assertTrue(repo.place(coin2003, "DE:2002", 200, null))
        assertFalse(repo.place(coin2003, "DE:2002", 200, null)) // lot vide

        assertEquals(1, dao.coinItem(coin2002, "J")!!.quantity)
        assertEquals(1, dao.coinItem(coin2003, null)!!.quantity)
        assertNull(dao.toPlaceItem("DE:2002", 200))
        assertEquals(0, dao.toPlaceFor("DE:2002", 200).first())
    }

    @Test
    fun `avancement par pays, variantes comptees ou non`() = runBlocking {
        dao.insert(ItemEntity(quantity = 3, euroSeriesKey = "DE:2002", cents = 200, createdAt = 0, updatedAt = 0))
        repo.adjust(coin2002, "A", 1)
        repo.adjust(db.catalogDao().coin("R:DE:2002:erreurs:2002:200")!!.id, null, 1)

        val normal = dao.countryProgress("regular", variants = false).first().single { it.code == "DE" }
        assertEquals(2, normal.existing)
        assertEquals(1, normal.owned)
        assertEquals(3, normal.toPlace)
        val all = dao.countryProgress("regular", variants = true).first().single { it.code == "DE" }
        assertEquals(3, all.existing)
        assertEquals(2, all.owned)
        assertEquals(0, dao.countryProgress("regular", variants = false).first().single { it.code == "BE" }.existing)
    }

    @Test
    fun `etat et notes a part des exemplaires, effaces quand vides`() = runBlocking {
        repo.setCondition(coin2003, "SUP")
        repo.setNotes(coin2003, "  vue chez un ami ")
        val note = dao.coinNoteNow(coin2003)!!
        assertEquals("SUP", note.condition)
        assertEquals("vue chez un ami", note.notes)
        assertTrue(dao.all().isEmpty()) // aucun objet fantôme à 0 exemplaire

        repo.setCondition(coin2003, null)
        assertEquals("vue chez un ami", dao.coinNoteNow(coin2003)!!.notes) // l'autre champ est gardé
        repo.setNotes(coin2003, " ")
        assertNull(dao.coinNoteNow(coin2003))
    }

    @Test
    fun `avancement par le depot selon le reglage des variantes`() = runBlocking {
        repo.adjust(db.catalogDao().coin("R:DE:2002:erreurs:2002:200")!!.id, null, 1)
        val withVariants = CollectionRepository(db, includeVariants = kotlinx.coroutines.flow.flowOf(true))
        assertEquals(2, repo.countryProgress("regular").first().single { it.code == "DE" }.existing)
        assertEquals(3, withVariants.countryProgress("regular").first().single { it.code == "DE" }.existing)
    }
}
