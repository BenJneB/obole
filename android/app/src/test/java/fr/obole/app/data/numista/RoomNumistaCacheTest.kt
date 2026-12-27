package fr.obole.app.data.numista

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Cache des réponses Numista : durée de vie, purge. */
@RunWith(RobolectricTestRunner::class)
class RoomNumistaCacheTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), OboleDatabase::class.java).build()
    private var clock = 1_000L
    private val cache = RoomNumistaCache(db.numistaDao(), now = { clock })

    @After
    fun tearDown() = db.close()

    @Test
    fun `reponse gardee jusqu'a son expiration, puis effacee`() = runBlocking {
        cache.put("a", "1")
        clock += 99
        assertEquals("1", cache.get("a", maxAge = 100))
        clock += 1
        assertNull(cache.get("a", maxAge = 100))
        clock = 500 // horloge reculée
        assertNull(cache.get("a", maxAge = 100))

        clock = 1_001 + NumistaClient.TYPE_MAX_AGE
        val restarted = RoomNumistaCache(db.numistaDao(), now = { clock })
        restarted.put("b", "2")
        assertNull(db.numistaDao().cached("a"))
        assertEquals("2", restarted.get("b", maxAge = 100))
    }

    @Test
    fun `erreur de la base - cache ignore, pas d'exception`() = runBlocking {
        db.openHelper.writableDatabase.execSQL("DROP TABLE numista_cache")
        cache.put("a", "1")
        assertNull(cache.get("a", maxAge = 100))
    }
}
