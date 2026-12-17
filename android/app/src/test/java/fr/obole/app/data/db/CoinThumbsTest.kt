package fr.obole.app.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Vignettes des pièces courantes : panneau d'un type et vignette de chaque série dans la page d'un pays. */
@RunWith(RobolectricTestRunner::class)
class CoinThumbsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.catalogDao()

    private val catalog = """
        {"format":1,"version":"t1",
         "countries":[{"code":"BE","name":"Belgique","numista_issuer":"belgique","order":0}],
         "series":[{"key":"BE:1999","country":"BE","label":"Albert II","year_from":1999,"year_to":2008,"variant":false},
                   {"key":"BE:2014","country":"BE","label":"Philippe","year_from":2014,"year_to":2014,"variant":false}],
         "coins":[
          {"key":"R:BE:1999:1999:200","kind":"regular","country":"BE","year":1999,"cents":200,"series":"BE:1999",
           "obverse_thumb":"https://x/a-1999-200-180.jpg","reverse_thumb":"https://x/r-1999-200-180.jpg"},
          {"key":"R:BE:1999:2008:200","kind":"regular","country":"BE","year":2008,"cents":200,"series":"BE:1999",
           "obverse_thumb":"https://x/a-2008-200-180.jpg","reverse_thumb":"https://x/r-2008-200-180.jpg"},
          {"key":"R:BE:1999:2008:1","kind":"regular","country":"BE","year":2008,"cents":1,"series":"BE:1999",
           "obverse_thumb":"https://x/a-2008-1-180.jpg","reverse_thumb":"https://x/r-2008-1-180.jpg"},
          {"key":"R:BE:2014:2014:200","kind":"regular","country":"BE","year":2014,"cents":200,"series":"BE:2014"}]}
    """.trimIndent()

    @Before
    fun setUp() {
        runBlocking { CatalogLoader(db) { catalog.reader() }.load() }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `type, vignettes de la piece la plus recente`() = runBlocking {
        assertEquals(
            CoinThumbs("https://x/a-2008-200-180.jpg", "https://x/r-2008-200-180.jpg"),
            dao.typeThumbs("BE:1999", 200),
        )
        assertEquals("https://x/a-2008-1-180.jpg", dao.typeThumbs("BE:1999", 1)?.obverse)
    }

    @Test
    fun `type sans vignette chez Numista`() = runBlocking {
        assertNull(dao.typeThumbs("BE:2014", 200))
    }

    @Test
    fun `serie, cote national de la plus haute valeur, annee la plus recente`() = runBlocking {
        val thumbs = dao.seriesThumbs("BE").first().associate { it.seriesKey to it.thumb }
        assertEquals(mapOf("BE:1999" to "https://x/a-2008-200-180.jpg", "BE:2014" to null), thumbs)
    }
}
