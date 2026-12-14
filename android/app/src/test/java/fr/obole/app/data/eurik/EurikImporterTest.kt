package fr.obole.app.data.eurik

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Import Eurik de bout en bout : fichiers synthétiques, petit catalogue, vraie base SQLite en mémoire. */
@RunWith(RobolectricTestRunner::class)
class EurikImporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
    private val importer = EurikImporter(db, CollectionRepository(db) { 1_000L }) { 1_000L }

    private val catalog = """
        {"format":1,"version":"t1",
         "countries":[
          {"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0},
          {"code":"BE","name":"Belgique","numista_issuer":"belgique","order":1},
          {"code":"NL","name":"Pays-Bas","numista_issuer":"pays-bas","order":2},
          {"code":"SM","name":"Saint-Marin","numista_issuer":"saint-marin","order":3,"aliases":["Saint Marin"]},
          {"code":"FR","name":"France","numista_issuer":"france","order":4},
          {"code":"FI","name":"Finlande","numista_issuer":"finlande","order":5}],
         "series":[
          {"key":"DE:2002","country":"DE","label":"","year_from":2002,"year_to":2026,"variant":false},
          {"key":"BE:2008","country":"BE","label":"Albert II","year_from":2008,"year_to":2008,"variant":false},
          {"key":"BE:2008:les-erreurs","country":"BE","label":"Les erreurs","year_from":2008,"year_to":2008,"variant":true},
          {"key":"SM:2002","country":"SM","label":"Séries 1","year_from":2002,"year_to":2017,"variant":false}],
         "coins":[
          {"key":"C:DE:2012:normales:baviere","kind":"commemorative","country":"DE","year":2012,"cents":200,
           "title":"Château de Neuschwanstein (Bavière)","eurik_series":"Normales"},
          {"key":"C:DE:2012:serie-commune:10-ans","kind":"commemorative","country":"DE","year":2012,"cents":200,
           "title":"10e Anniversaire de l'euro","eurik_series":"Série commune","common":true},
          {"key":"C:NL:2015:col:drapeau","kind":"commemorative","country":"NL","year":2015,"cents":200,
           "title":"30e anniversaire du drapeau de l'UE - variété colorée","eurik_series":"Série com. (col.)","variant":true},
          {"key":"C:NL:2015:col:drapeau#2","kind":"commemorative","country":"NL","year":2015,"cents":200,
           "title":"30e anniversaire du drapeau de l'UE - variété colorée","eurik_series":"Série com. (col.)","variant":true},
          {"key":"R:DE:2002:2002:200","kind":"regular","country":"DE","year":2002,"cents":200,"series":"DE:2002"}]}
    """.trimIndent()

    @Before
    fun setUp() = runBlocking {
        CatalogLoader(db) { catalog.reader() }.load()
        Unit
    }

    @After
    fun tearDown() = db.close()

    private suspend fun withoutYearTotal() = db.collectionDao().all().filter { it.euroCoinId == null }.sumOf { it.quantity }

    private suspend fun files(): List<EurikFile> {
        val parser = importer.parser()
        return listOf("RegCoins_2026-12-13_10-00.xls", "CommCoins_2026-12-13_10-00.xls").map {
            parser.parse(it, javaClass.getResourceAsStream("/eurik/$it")!!.readBytes())
        }
    }

    @Test
    fun `aperçu, import, puis reimport sans effet`() = runBlocking {
        val plan = importer.plan(files())

        assertEquals(20, plan.new.size) // 4 commémos + 6 + 8 + 1 + 1 séries × valeurs
        assertEquals(40, plan.piecesToAdd)
        assertTrue(plan.decreased.isEmpty())
        assertEquals(400, plan.unknown.size) // remplissage finlandais possédé, absent du catalogue
        assertEquals(
            listOf("pays inconnu « Atlantide »", "années illisibles « vers 2002 »", "pays inconnu « Bulgarie »", "pays inconnu « Atlantide »"),
            plan.skipped.map { it.reason },
        )
        // Lignes identiques (variétés colorées) : dans l'ordre, aux deux pièces de même titre
        assertEquals(1, plan.changes.single { it.key == "C:C:NL:2015:col:drapeau" }.wanted)
        assertEquals(2, plan.changes.single { it.key == "C:C:NL:2015:col:drapeau#2" }.wanted)

        assertEquals(ImportResult(lines = 20, pieces = 40), importer.apply(plan))
        val rows = db.collectionDao().commemorativeRows().first()
        assertEquals(2, rows.count { !it.variant && it.quantity > 0 })
        assertEquals(2, rows.count { it.variant && it.quantity > 0 })
        assertEquals(9, rows.sumOf { it.quantity })
        assertEquals(31, withoutYearTotal())

        val again = importer.plan(files())
        assertEquals(0, again.piecesToAdd)
        assertTrue(again.new.isEmpty())
        assertEquals(ImportResult(0, 0), importer.apply(again))
        assertEquals(31, withoutYearTotal())
    }

    @Test
    fun `hausse ajoutee, baisse ignoree`() = runBlocking {
        importer.apply(importer.plan(files()))
        val newer = EurikFile.Commemorative(
            "CommCoins_2027.xls",
            listOf(
                CommemorativeRow(2, 2012, "DE", "Normales", "Château de Neuschwanstein (Bavière)", 7),
                CommemorativeRow(3, 2015, "NL", "Série com. (col.)", "30e anniversaire du drapeau de l'UE - variété colorée", 0),
            ),
            emptyList(),
        )
        val plan = importer.plan(listOf(newer))
        assertEquals(1, plan.increased.size)
        assertEquals(1, plan.decreased.size)
        assertEquals(ImportResult(lines = 1, pieces = 2), importer.apply(plan))
        assertEquals(11, db.collectionDao().commemorativeRows().first().sumOf { it.quantity }) // 9 + 2 ; la baisse ne retire rien
        assertEquals(1, db.collectionDao().all().count { it.euroCoinId != null && it.quantity == 7 })
    }
}
