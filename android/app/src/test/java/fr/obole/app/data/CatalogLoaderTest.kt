package fr.obole.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.catalog.LoadResult
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Chargement et fusion du catalogue, sur une vraie base SQLite en mémoire. */
@RunWith(RobolectricTestRunner::class)
class CatalogLoaderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.catalogDao()

    @After
    fun tearDown() = db.close()

    private fun catalog(version: String, vararg coins: String) = """
        {"format":1,"version":"$version",
         "countries":[{"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0}],
         "series":[{"key":"DE:2002-2026:-","country":"DE","label":"","year_from":2002,"year_to":2026,"variant":false}],
         "coins":[${coins.joinToString(",")}],
         "champ_futur":"ignoré"}
    """.trimIndent()

    private fun regular(year: Int, mints: String = "") =
        """{"key":"R:DE:2002-2026:-:$year:200","kind":"regular","country":"DE","year":$year,"cents":200,""" +
            """"series":"DE:2002-2026:-","numista_type_id":112,"mints":[$mints]}"""

    private val commemo =
        """{"key":"C:DE:2012:normales:baviere","kind":"commemorative","country":"DE","year":2012,"cents":200,""" +
            """"title":"Bavière","variant":false,"common":false,"mints":[]}"""

    private fun loader(text: String) = CatalogLoader(db) { text.reader() }

    @Test
    fun `premier chargement puis meme version sans rien refaire`() = runBlocking {
        val text = catalog("v1", regular(2002, """{"mark":"A","numista_issue_id":775},{"mark":"J"}"""), commemo)
        assertEquals(LoadResult.Merged("v1", added = 2, updated = 0, retired = 0), loader(text).load())
        assertEquals(LoadResult.UpToDate, loader(text).load())

        val coin = dao.coin("R:DE:2002-2026:-:2002:200")!!
        assertEquals(listOf("A", "J"), dao.mints(coin.id).map { it.mark })
        assertEquals(775L, dao.mints(coin.id).first().numistaIssueId)
        val regular = dao.summary(CoinEntity.KIND_REGULAR).first()
        assertEquals(1, regular.coins)
        assertEquals(1, regular.withMints)
        assertEquals(1, dao.summary(CoinEntity.KIND_COMMEMORATIVE).first().coins)
    }

    @Test
    fun `nouvelle version garde les ids, ajoute et retire sans supprimer`() = runBlocking {
        loader(catalog("v1", regular(2002, """{"mark":"A"}"""), commemo)).load()
        val id2002 = dao.coin("R:DE:2002-2026:-:2002:200")!!.id
        val idCommemo = dao.coin("C:DE:2012:normales:baviere")!!.id

        val result = loader(catalog("v2", regular(2002, """{"mark":"A"},{"mark":"D"}"""), regular(2003))).load()

        assertEquals(LoadResult.Merged("v2", added = 1, updated = 1, retired = 1), result)
        assertEquals(id2002, dao.coin("R:DE:2002-2026:-:2002:200")!!.id) // même id : la collection reste reliée
        assertEquals(listOf("A", "D"), dao.mints(id2002).map { it.mark })
        assertTrue(dao.series("DE:2002-2026:-")!!.retired.not())
        val retired = dao.coin("C:DE:2012:normales:baviere")!!
        assertEquals(idCommemo, retired.id)
        assertTrue(retired.retired)
        assertEquals(0, dao.summary(CoinEntity.KIND_COMMEMORATIVE).first().coins) // retirée : plus comptée
    }

    @Test
    fun `une serie absente du nouveau catalogue est retiree`() = runBlocking {
        loader(catalog("v1", regular(2002))).load()
        val v2 = catalog("v2", regular(2002)).replace("DE:2002-2026:-\",\"country", "DE:2002:-\",\"country")
        loader(v2).load()
        assertTrue(dao.series("DE:2002-2026:-")!!.retired)
        assertTrue(!dao.series("DE:2002:-")!!.retired)
    }

    @Test
    fun `types de pieces courantes deduits des pieces, retires sans etre supprimes`() = runBlocking {
        val coin1c = """{"key":"R:DE:2002-2026:-:2002:1","kind":"regular","country":"DE","year":2002,"cents":1,""" +
            """"series":"DE:2002-2026:-","numista_type_id":5,"variant":true}"""
        loader(catalog("v1", regular(2002), regular(2003).replace("112", "90"), coin1c)).load()
        val euro2 = dao.type("DE:2002-2026:-:200")!!
        assertEquals("90,112", euro2.numistaTypeIds)
        assertEquals(false, euro2.variant)
        assertEquals(true, dao.type("DE:2002-2026:-:1")!!.variant)

        loader(catalog("v2", regular(2002))).load()
        assertTrue(dao.type("DE:2002-2026:-:1")!!.retired)
        assertEquals("112", dao.type("DE:2002-2026:-:200")!!.numistaTypeIds)
    }

    @Test
    fun `une piece retiree garde ses ateliers`() = runBlocking {
        loader(catalog("v1", regular(2002, """{"mark":"A"},{"mark":"J"}"""))).load()
        val id = dao.coin("R:DE:2002-2026:-:2002:200")!!.id

        loader(catalog("v2", regular(2003, """{"mark":"D"}"""))).load()

        assertTrue(dao.coin("R:DE:2002-2026:-:2002:200")!!.retired)
        assertEquals(listOf("A", "J"), dao.mints(id).map { it.mark })
        assertEquals(listOf("D"), dao.mints(dao.coin("R:DE:2002-2026:-:2003:200")!!.id).map { it.mark })
    }

    @Test
    fun `le catalogue livre dans l'APK se charge`() = runBlocking {
        val asset = CatalogLoader(db) { context.assets.open(CatalogLoader.ASSET).reader() }
        val result = asset.load() as LoadResult.Merged
        assertEquals(LoadResult.UpToDate, asset.load()) // 2e démarrage : version lue en tête de fichier
        val regular = dao.summary(CoinEntity.KIND_REGULAR).first()
        val commemorative = dao.summary(CoinEntity.KIND_COMMEMORATIVE).first()
        assertTrue("pièces courantes : ${regular.coins}", regular.coins > 3000)
        assertTrue("commémoratives : ${commemorative.coins}", commemorative.coins > 700)
        assertEquals(25, regular.countries)
        assertTrue(regular.withMints > 1000)
        assertEquals(regular.coins + commemorative.coins, result.added)
    }
}
