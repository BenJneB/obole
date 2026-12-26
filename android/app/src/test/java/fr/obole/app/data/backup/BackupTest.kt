package fr.obole.app.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.NumistaLinkEntity
import fr.obole.app.data.db.NumistaSpecsEntity
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.PhotoSide
import fr.obole.app.data.objects.ObjectDraft
import fr.obole.app.data.objects.ObjectRepository
import fr.obole.app.data.objects.PhotoStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Sauvegarde complète : sauvegarder sur un « téléphone », restaurer sur un autre dont le catalogue a d'autres id
 * (désinstallation / réinstallation), tout retrouver, photos comprises ; ZIP piégés refusés.
 */
@RunWith(RobolectricTestRunner::class)
class BackupTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val opened = mutableListOf<OboleDatabase>()

    @After
    fun tearDown() = opened.forEach { it.close() }

    private val coins = listOf(
        """{"key":"C:DE:2006:sh","kind":"commemorative","country":"DE","year":2006,"cents":200,"title":"Schleswig","numista_type_id":7}""",
        """{"key":"R:DE:2002:2002:200","kind":"regular","country":"DE","year":2002,"cents":200,"series":"DE:2002"}""",
    )

    /** Un téléphone : base, dossier des photos, catalogue chargé avec les pièces dans l'ordre donné. */
    private inner class Phone(coinOrder: List<String>) {
        val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build().also { opened += it }
        val files: File = folder.newFolder()
        val store = PhotoStore(files, folder.newFolder())
        val backup = Backup(db, store, now = { 42_000L })
        val objects = ObjectRepository(db, store)
        val euro = CollectionRepository(db)

        init {
            runBlocking {
                CatalogLoader(db) {
                    """
                    {"format":1,"version":"t","countries":[{"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0}],
                     "series":[{"key":"DE:2002","country":"DE","label":"","year_from":2002,"year_to":2002,"variant":false}],
                     "coins":[${coinOrder.joinToString(",")}]}
                    """.trimIndent().reader()
                }.load()
            }
        }

        fun coinId(key: String) = runBlocking { db.catalogDao().coin(key)!!.id }

        fun photo(name: String) = "photos/$name.jpg".also { File(files, it).apply { parentFile!!.mkdirs() }.writeText("jpeg $name") }
    }

    private fun zipOf(phone: Phone): ByteArray = ByteArrayOutputStream().also { out ->
        runBlocking { phone.backup.write(out, BackupSettings(includeVariants = true), "2.0.9") }
    }.toByteArray()

    @Test
    fun `sauvegarde puis restauration sur un autre telephone - tout est retrouve`() = runBlocking {
        val old = Phone(coins)
        val sh = old.coinId("C:DE:2006:sh")
        old.euro.adjust(sh, null, 2)
        old.euro.setNotes(sh, "cadeau")
        old.euro.adjustWithoutYear("DE:2002:200", 3)
        val note = old.photo("billet")
        old.objects.save(ObjectDraft(objectType = ObjectType.BANKNOTE, country = "France", tags = "album", photos = mapOf(PhotoSide.OBVERSE to note)))
        old.db.collectionDao().upsertImported(listOf(fr.obole.app.data.db.EurikImportEntity("R:DE:2002:200", 3, 5)))
        old.db.numistaDao().upsertLink(NumistaLinkEntity("R:DE:2002:2002:200", 112, "2 Euro", 6))
        old.db.numistaDao().putSpecs(listOf(NumistaSpecsEntity(929, 3.75, 22.0, "Laiton", 7)))
        val zip = zipOf(old)

        // Nouveau téléphone : catalogue chargé dans un autre ordre, donc d'autres id ; une ancienne collection à remplacer
        val new = Phone(coins.reversed())
        assertNotEquals(sh, new.coinId("C:DE:2006:sh"))
        val stale = new.photo("ancienne")
        new.objects.save(ObjectDraft(objectType = ObjectType.COIN, photos = mapOf(PhotoSide.OBVERSE to stale)))

        val plan = new.backup.plan { zip.inputStream() }
        assertEquals(3, plan.backup.items.size)
        assertEquals(6, plan.pieces)
        assertEquals(1, plan.photoFiles)
        assertEquals(0, plan.unknownCoins)

        val restored = new.backup.restore { zip.inputStream() }
        assertTrue(restored.settings.includeVariants)
        assertEquals(42_000L, restored.createdAt)
        val newSh = new.coinId("C:DE:2006:sh")
        assertEquals(2, new.db.collectionDao().coinItem(newSh, null)!!.quantity)
        assertEquals("cadeau", new.db.collectionDao().coinNoteNow(newSh)!!.notes)
        assertEquals(3, new.db.collectionDao().withoutYearCount("DE:2002:200").first())
        val banknote = new.objects.objects(ObjectType.BANKNOTE).first().single()
        assertEquals(note, banknote.photo)
        assertEquals("jpeg billet", File(new.files, note).readText())
        assertTrue(new.objects.objects(ObjectType.COIN).first().isEmpty())
        assertFalse(File(new.files, stale).exists()) // photo de la collection remplacée
        assertEquals(3, new.db.collectionDao().importedQuantities().single().quantity)
        assertEquals(listOf(NumistaLinkEntity("R:DE:2002:2002:200", 112, "2 Euro", 6)), new.db.numistaDao().links())
        assertEquals(listOf(NumistaSpecsEntity(929, 3.75, 22.0, "Laiton", 7)), new.db.numistaDao().allSpecs())
    }

    @Test
    fun `pieces absentes du catalogue signalees et sautees`() = runBlocking {
        val old = Phone(coins)
        old.euro.adjust(old.coinId("C:DE:2006:sh"), null, 1)
        old.euro.setCondition(old.coinId("C:DE:2006:sh"), "SUP")
        val zip = zipOf(old)

        val older = Phone(coins.drop(1)) // version de l'appli dont le catalogue n'a pas cette commémo
        assertEquals(2, older.backup.plan { zip.inputStream() }.unknownCoins)
        older.backup.restore { zip.inputStream() }
        assertTrue(older.db.collectionDao().all().isEmpty())
    }

    @Test
    fun `zip pieges ou etrangers refuses`() = runBlocking {
        val phone = Phone(coins)
        fun zip(vararg entries: Pair<String, String>) = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z -> entries.forEach { (name, body) -> z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry() } }
        }.toByteArray()

        suspend fun refused(bytes: ByteArray) =
            try { phone.backup.plan { bytes.inputStream() }; fail("refus attendu") } catch (_: BackupException) { }

        refused("pas un zip".toByteArray())
        refused(zip("autre.txt" to "x"))
        refused(zip("backup.json" to """{"format":99,"created_at":1}"""))
        refused(zip("backup.json" to "{"))

        // Chemin qui sortirait du dossier des photos : ignoré, rien n'est écrit hors de photos/
        val evil = zip("backup.json" to """{"format":1,"created_at":1}""", "photos/../../evil.jpg" to "x", "../evil.jpg" to "x")
        phone.backup.restore { evil.inputStream() }
        assertFalse(File(phone.files, "../evil.jpg").exists())
        assertFalse(File(phone.files.parentFile, "evil.jpg").exists())
        assertTrue(Backup.safePhotoPath("photos/a-1_b.jpg"))
        assertFalse(Backup.safePhotoPath("photos/../a.jpg"))
        assertFalse(Backup.safePhotoPath("photos/sub/a.jpg"))
    }

    @Test
    fun `rappel de sauvegarde`() {
        val day = 24L * 3600 * 1000
        assertFalse(backupDue(null, items = 0, now = 100 * day)) // collection vide
        assertTrue(backupDue(null, items = 1, now = 100 * day))
        assertFalse(backupDue(70 * day, items = 1, now = 100 * day))
        assertTrue(backupDue(69 * day, items = 1, now = 100 * day))
        assertEquals(30L, daysSince(70 * day, 100 * day))
    }
}
