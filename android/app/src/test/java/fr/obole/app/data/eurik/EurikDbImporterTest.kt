package fr.obole.app.data.eurik

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Import d'une sauvegarde Eurik (.db) : codes, rattachement au catalogue, placement, réimport. */
@RunWith(RobolectricTestRunner::class)
class EurikDbImporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
    private val collection = CollectionRepository(db) { 1_000L }
    private val importer = EurikDbImporter(db, collection) { 1_000L }

    private val catalog = """
        {"format":1,"version":"t1",
         "countries":[
          {"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0},
          {"code":"GR","name":"Grèce","numista_issuer":"grece","order":1},
          {"code":"FR","name":"France","numista_issuer":"france","order":2}],
         "series":[
          {"key":"DE:2002","country":"DE","label":"","year_from":2002,"year_to":2026,"variant":false},
          {"key":"GR:2002","country":"GR","label":"","year_from":2002,"year_to":2026,"variant":false}],
         "coins":[
          {"key":"R:DE:2002:2002:200","kind":"regular","country":"DE","year":2002,"cents":200,"series":"DE:2002"},
          {"key":"R:DE:2002:2003:200","kind":"regular","country":"DE","year":2003,"cents":200,"series":"DE:2002"},
          {"key":"R:GR:2002:2002:100","kind":"regular","country":"GR","year":2002,"cents":100,"series":"GR:2002"},
          {"key":"C:DE:2007:normales:schwerin","kind":"commemorative","country":"DE","year":2007,"cents":200,
           "title":"Schwerin","eurik_series":"Normales"},
          {"key":"C:DE:2007:serie-commune:rome","kind":"commemorative","country":"DE","year":2007,"cents":200,
           "title":"Traité de Rome","eurik_series":"Série commune","common":true},
          {"key":"C:DE:2018:normales:schmidt","kind":"commemorative","country":"DE","year":2018,"cents":200,
           "title":"Helmut Schmidt","eurik_series":"Normales"},
          {"key":"C:DE:2018:normales:berlin","kind":"commemorative","country":"DE","year":2018,"cents":200,
           "title":"Berlin","eurik_series":"Normales"},
          {"key":"C:DE:2020:normales:brandt","kind":"commemorative","country":"DE","year":2020,"cents":200,
           "title":"Génuflexion","eurik_series":"Normales"},
          {"key":"C:DE:2020:normales:sanssouci","kind":"commemorative","country":"DE","year":2020,"cents":200,
           "title":"Sanssouci","eurik_series":"Normales"},
          {"key":"C:FR:2014:normales:sida","kind":"commemorative","country":"FR","year":2014,"cents":200,
           "title":"Sida","eurik_series":"Normales"},
          {"key":"C:FR:2014:normales:debarquement","kind":"commemorative","country":"FR","year":2014,"cents":200,
           "title":"Débarquement","eurik_series":"Normales"}]}
    """.trimIndent()

    @Before
    fun setUp() = runBlocking {
        CatalogLoader(db) { catalog.reader() }.load()
        Unit
    }

    @After
    fun tearDown() = db.close()

    private suspend fun coinId(key: String) = db.catalogDao().coin(key)!!.id

    private suspend fun quantity(key: String, mark: String?) = db.collectionDao().coinItem(coinId(key), mark)?.quantity ?: 0

    private suspend fun withoutYear(typeKey: String) = db.collectionDao().withoutYearItem(typeKey)?.quantity ?: 0

    @Test
    fun `codes Eurik`() {
        assertEquals(EurikCode("DE", 2002, 100, 'R', null, "A"), EurikCode.parse("DE2002100RA"))
        assertEquals(EurikCode("GR", 2002, 200, 'R', null, null), EurikCode.parse("GR2002200R-"))
        assertEquals(EurikCode("FR", 2014, 200, 'C', 2, null), EurikCode.parse("FR2014200C2"))
        assertEquals(EurikCode("NL", 2014, 200, 'C', 1, null), EurikCode.parse("NL2014200C1-"))
        assertEquals(EurikCode("DE", 2007, 200, 'S', null, "D"), EurikCode.parse("DE2007200SD"))
        assertEquals(EurikCode("BE", 1999, 5, 'R', null, null), EurikCode.parse("BE1999005R"))
        assertNull(EurikCode.parse("XX"))
        assertNull(EurikCode.parse("DE2002100X"))
    }

    @Test
    fun `courantes rangées depuis à placer, lettres, ajouts, puis réimport sans effet`() = runBlocking {
        collection.adjustWithoutYear("DE:2002:200", 3)
        collection.adjust(coinId("R:DE:2002:2003:200"), null, 1) // placée à la main, sans lettre
        val rows = listOf(
            EurikDbRow("DE2002200RA", 2), // 2 prises dans « à placer »
            EurikDbRow("DE2003200RJ", 1), // la lettre J donnée à l'exemplaire sans lettre
            EurikDbRow("DE2003200RD", 2), // 1 dernière « à placer », 1 ajoutée
            EurikDbRow("GR2002100R-", 1), // sans lettre, ajoutée
            EurikDbRow("AT2002100R", 1), // pays absent du catalogue
            EurikDbRow("DE2002050RA", 0), // quantité nulle : ignorée
        )
        val plan = importer.plan("backup.db", rows)
        assertEquals(DetailCounts(alreadyThere = 0, marked = 1, placed = 3, added = 2), plan.counts)
        assertEquals(listOf("AT2002100R ×1 : absente du catalogue"), plan.unknown)

        assertEquals(plan.counts, importer.apply(plan))
        assertEquals(2, quantity("R:DE:2002:2002:200", "A"))
        assertEquals(1, quantity("R:DE:2002:2003:200", "J"))
        assertEquals(2, quantity("R:DE:2002:2003:200", "D"))
        assertEquals(0, quantity("R:DE:2002:2003:200", null))
        assertEquals(1, quantity("R:GR:2002:2002:100", null))
        assertEquals(0, withoutYear("DE:2002:200"))
        // Un import Excel ultérieur ne rajoutera pas ces pièces
        val imported = db.collectionDao().importedQuantities().associate { it.key to it.quantity }
        assertEquals(5, imported["R:DE:2002:200"])

        val again = importer.plan("backup.db", rows)
        assertEquals(DetailCounts(alreadyThere = 6), again.counts)
        assertEquals(DetailCounts(alreadyThere = 6), importer.apply(again))
    }

    @Test
    fun `commémoratives - C seule, série commune, numéros rattachés par les quantités possédées`() = runBlocking {
        // Déjà importées depuis l'export Excel, sans lettre
        collection.adjust(coinId("C:DE:2007:normales:schwerin"), null, 2)
        collection.adjust(coinId("C:DE:2018:normales:schmidt"), null, 1)
        collection.adjust(coinId("C:DE:2018:normales:berlin"), null, 2)
        collection.adjust(coinId("C:DE:2020:normales:brandt"), null, 1)
        collection.adjust(coinId("C:DE:2020:normales:sanssouci"), null, 1)
        collection.adjust(coinId("C:FR:2014:normales:sida"), null, 1)
        collection.adjust(coinId("C:FR:2014:normales:debarquement"), null, 1)
        val plan = importer.plan(
            "backup.db",
            listOf(
                EurikDbRow("DE2007200CA", 1),
                EurikDbRow("DE2007200CD", 1),
                EurikDbRow("DE2007200SF", 1), // série commune : ajoutée
                EurikDbRow("DE2018200C1A", 1), // C1 = 2 pièces -> Berlin (seule possédée 2 fois)
                EurikDbRow("DE2018200C1J", 1),
                EurikDbRow("DE2018200C2D", 1), // C2 = 1 pièce -> Schmidt
                EurikDbRow("DE2020200C1F", 1), // 1 et 1 avec lettres : ambigu, non repris
                EurikDbRow("DE2020200C2D", 1),
                EurikDbRow("FR2014200C1", 1), // 1 et 1 sans lettre : rien à changer, déjà en place
                EurikDbRow("FR2014200C2-", 1),
            ),
        )
        assertEquals(DetailCounts(alreadyThere = 2, marked = 5, added = 1), plan.counts)
        assertEquals(2, plan.unknown.size)
        assertTrue(plan.unknown.all { "ordre Eurik inconnu" in it })

        importer.apply(plan)
        assertEquals(1, quantity("C:DE:2007:normales:schwerin", "A"))
        assertEquals(1, quantity("C:DE:2007:normales:schwerin", "D"))
        assertEquals(0, quantity("C:DE:2007:normales:schwerin", null))
        assertEquals(1, quantity("C:DE:2007:serie-commune:rome", "F"))
        assertEquals(1, quantity("C:DE:2018:normales:berlin", "A"))
        assertEquals(1, quantity("C:DE:2018:normales:berlin", "J"))
        assertEquals(1, quantity("C:DE:2018:normales:schmidt", "D"))
        assertEquals(1, quantity("C:DE:2020:normales:brandt", null))
    }

    @Test
    fun `commémoratives - jamais deux numéros sur une pièce, S jamais sur une pièce du pays, lettres existantes`() = runBlocking {
        collection.adjust(coinId("C:DE:2007:normales:schwerin"), null, 1)
        collection.adjust(coinId("C:FR:2014:normales:sida"), "A", 1) // lettre mise à la main
        collection.adjust(coinId("C:FR:2014:normales:debarquement"), null, 1)
        val plan = importer.plan(
            "backup.db",
            listOf(
                EurikDbRow("DE2007200C1", 1), // une seule commémorative du pays en 2007 : C1 et C2 ne peuvent
                EurikDbRow("DE2007200C2", 1), // pas aller tous deux sur Schwerin
                EurikDbRow("DE2007200S2", 1), // S2 : jamais rattachée à Schwerin (pièce du pays)
                EurikDbRow("FR2014200C1", 1), // deux répartitions et un exemplaire avec lettre : non repris
                EurikDbRow("FR2014200C2-", 1),
            ),
        )
        assertEquals(DetailCounts(), plan.counts)
        assertEquals(5, plan.unknown.size)
        assertTrue(plan.targets.isEmpty())
    }

    @Test
    fun `répartitions des numéros`() {
        assertEquals(listOf(mapOf(1 to 2L, 2 to 1L)), EurikDbImporter.assignments(mapOf(1 to 2, 2 to 1), listOf(1L to 1, 2L to 2)))
        assertEquals(2, EurikDbImporter.assignments(mapOf(1 to 1, 2 to 1), listOf(1L to 1, 2L to 1)).size)
        assertTrue(EurikDbImporter.assignments(mapOf(1 to 1), listOf(1L to 0, 2L to 0)).isEmpty())
        assertEquals(listOf(mapOf(1 to 2L)), EurikDbImporter.assignments(mapOf(1 to 3), listOf(1L to 0, 2L to 3)))
    }

    @Test
    fun `lecture du fichier et reconnaissance SQLite`() {
        val file = File.createTempFile("source", ".db", context.cacheDir)
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL("CREATE TABLE MyCollection (idCoin CHAR, idQuality INT, Quantity INT, Price DOUBLE, BuyingDate Date)")
            it.execSQL("INSERT INTO MyCollection VALUES ('DE2002200RA', 0, 2, 2.0, '2026-12-13')")
        }
        assertTrue(EurikDbImporter.isSqlite(file.readBytes()))
        assertFalse(EurikDbImporter.isSqlite("PK".toByteArray()))
        assertEquals(listOf(EurikDbRow("DE2002200RA", 2)), EurikDbImporter.readRows("backup.db", file.readBytes(), context.cacheDir))

        val other = File.createTempFile("other", ".db", context.cacheDir)
        other.delete()
        SQLiteDatabase.openOrCreateDatabase(other, null).use { it.execSQL("CREATE TABLE t (x INT)") }
        assertThrows(EurikException::class.java) { EurikDbImporter.readRows("autre.db", other.readBytes(), context.cacheDir) }
        assertEquals(emptyList<String>(), context.cacheDir.list()!!.filter { it.startsWith("eurik") }) // copies effacées
    }
}
