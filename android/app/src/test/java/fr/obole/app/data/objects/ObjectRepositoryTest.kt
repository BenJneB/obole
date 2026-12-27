package fr.obole.app.data.objects

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.NumistaSpecsEntity
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.PhotoSide
import fr.obole.app.data.numista.NumistaClient
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Autres pièces et billets : enregistrement, photos (fichiers compris), doublons, séparation d'avec l'euro. */
@RunWith(RobolectricTestRunner::class)
class ObjectRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
    private val files by lazy { folder.newFolder("files") }
    private val store by lazy { PhotoStore(files, folder.newFolder("cache"), now = { clock }) }
    private val repo by lazy { ObjectRepository(db, store, now = { clock }) }
    private var clock = 10_000_000_000L

    @After
    fun tearDown() = db.close()

    /** Faux fichier photo, comme PhotoStore.save en crée. */
    private fun photo(name: String): String = "photos/$name.jpg".also { File(files, it).apply { parentFile!!.mkdirs() }.writeText(name) }

    private fun exists(path: String) = File(files, path).exists()

    private val note = ObjectDraft(objectType = ObjectType.BANKNOTE, country = "France", denomination = "100", currency = "Francs")

    @Test
    fun `creer puis modifier, date de creation gardee, listes par nature`() = runBlocking {
        val id = repo.save(note.copy(tags = "album, Album"))
        clock += 1000
        repo.save(repo.draft(id)!!.copy(year = "1993"))

        val row = repo.objects(ObjectType.BANKNOTE).first().single()
        assertEquals(1993, row.year)
        assertEquals("album", row.tags)
        assertEquals(10_000_000_000L, row.createdAt)
        assertTrue(repo.objects(ObjectType.COIN).first().isEmpty())
        assertEquals(listOf("album"), repo.tags(ObjectType.BANKNOTE).first())
    }

    @Test
    fun `photos - remplacee, retiree, abandonnee, supprimee avec l'objet`() = runBlocking {
        val a = photo("a")
        val id = repo.save(note.copy(photos = mapOf(PhotoSide.OBVERSE to a)))
        assertEquals(a, repo.objects(ObjectType.BANKNOTE).first().single().photo)

        // Remplacement de l'avers et ajout du revers : l'ancien fichier est effacé
        val original = repo.draft(id)!!.photos
        val b = photo("b")
        val c = photo("c")
        repo.save(repo.draft(id)!!.copy(photos = mapOf(PhotoSide.OBVERSE to b, PhotoSide.REVERSE to c)), original)
        assertFalse(exists(a))
        assertEquals(mapOf(PhotoSide.OBVERSE to b, PhotoSide.REVERSE to c), repo.draft(id)!!.photos)

        // Saisie abandonnée : la photo prise pendant la saisie est effacée, les enregistrées restent
        val d = photo("d")
        val saved = repo.draft(id)!!
        repo.discard(saved.copy(photos = saved.photos + (PhotoSide.OBVERSE to d)), saved.photos)
        assertFalse(exists(d))
        assertTrue(exists(b))

        // Revers retiré
        repo.save(saved.copy(photos = mapOf(PhotoSide.OBVERSE to b)), saved.photos)
        assertFalse(exists(c))

        repo.delete(id)
        assertNull(repo.draft(id))
        assertFalse(exists(b))
        assertTrue(db.objectDao().photoPaths().isEmpty())
    }

    @Test
    fun `photos orphelines effacees apres un jour seulement`() = runBlocking {
        val used = photo("used")
        repo.save(note.copy(photos = mapOf(PhotoSide.OBVERSE to used)))
        val orphan = photo("orphan")
        val recent = photo("recent")
        File(files, orphan).setLastModified(clock - 2 * 24 * 3600 * 1000)
        File(files, used).setLastModified(clock - 2 * 24 * 3600 * 1000)
        File(files, recent).setLastModified(clock - 3600 * 1000)

        assertEquals(1, repo.deleteOrphanPhotos())
        assertFalse(exists(orphan))
        assertTrue(exists(used))
        assertTrue(exists(recent))
    }

    @Test
    fun `doublons par N#, pieces du catalogue euro reperees`() = runBlocking {
        CatalogLoader(db) {
            """
            {"format":1,"version":"t","countries":[{"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0}],
             "series":[],"coins":[{"key":"C:DE:2006:sh","kind":"commemorative","country":"DE","year":2006,"cents":200,
             "numista_type_id":77}]}
            """.trimIndent().reader()
        }.load()
        val id = repo.save(note.copy(objectType = ObjectType.COIN, numistaId = 5))
        repo.addCopy(id)

        assertEquals(2, repo.matches(5).existing.single().quantity)
        assertEquals(CoinEntity.KIND_COMMEMORATIVE, repo.matches(77).catalogKind)
        assertTrue(repo.matches(6).existing.isEmpty())
        assertNull(repo.matches(6).catalogKind)
    }

    @Test
    fun `les pieces euro ne sont ni listees ni supprimables ici`() = runBlocking {
        CatalogLoader(db) {
            """
            {"format":1,"version":"t","countries":[{"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0}],
             "series":[{"key":"DE:2002","country":"DE","label":"","year_from":2002,"year_to":2002,"variant":false}],
             "coins":[{"key":"R:DE:2002:2002:200","kind":"regular","country":"DE","year":2002,"cents":200,"series":"DE:2002","numista_type_id":9},
                      {"key":"C:DE:2012:normales:baviere","kind":"commemorative","country":"DE","year":2012,"cents":200,"title":"Bavière","variant":false,"common":false,"mints":[]}]}
            """.trimIndent().reader()
        }.load()
        val euro = CollectionRepository(db)
        euro.adjustWithoutYear("DE:2002:200", 2)
        euro.adjust(db.catalogDao().coin("R:DE:2002:2002:200")!!.id, null, 1)
        euro.adjust(db.catalogDao().coin("C:DE:2012:normales:baviere")!!.id, null, 4)

        assertTrue(repo.objects(ObjectType.COIN).first().isEmpty())
        assertTrue(repo.matches(9).existing.isEmpty())
        db.collectionDao().all().forEach { repo.delete(it.id) }
        assertEquals(3, db.collectionDao().all().size)

        val pieces = db.objectDao().euroPieces().first()
        assertEquals(3, pieces.regular)
        assertEquals(4, pieces.commemorative)
    }

    /** Faux Numista : fiche 404 disparue, les autres avec poids, diamètre et métal. */
    private val numista = NumistaClient(
        http = {
            OkHttpClient.Builder().addInterceptor(
                Interceptor { chain ->
                    val request = chain.request()
                    val gone = request.url.encodedPath.endsWith("/types/404")
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (gone) 404 else 200).message("x")
                        .body((if (gone) "{}" else """{"id":5,"weight":3.75,"size":22,"composition":{"text":"Laiton"}}""").toResponseBody("application/json".toMediaType()))
                        .build()
                },
            ).build()
        },
        apiKey = { "k" },
        pause = {},
    )

    @Test
    fun `completer depuis Numista - enregistre par lots, sans attendre la fin`() = runBlocking {
        val stored = mutableListOf<Int>()
        repo.fillSpecs((1L..12L).toList(), numista) { _, _ -> stored += runBlocking { db.numistaDao().allSpecs().size } }
        assertEquals(List(10) { 0 } + listOf(10, 10, 10), stored)
        assertEquals(12, db.numistaDao().allSpecs().size)
    }

    @Test
    fun `completer depuis Numista, fiche disparue sautee, caracteristiques gardees par une saisie ouverte avant`() = runBlocking {
        val gone = repo.save(note.copy(numistaId = 404))
        val id = repo.save(note.copy(numistaId = 5))
        val opened = repo.draft(id)!!
        assertEquals(listOf(5L, 404L), repo.specsMissing().first())

        repo.fillSpecs(listOf(404L, 5L), numista)
        assertTrue(repo.specsMissing().first().isEmpty())
        assertNull(repo.draft(gone)!!.specs!!.weight)

        // Fiche ouverte avant « Compléter », enregistrée après : poids et diamètre lus restent
        repo.save(opened.copy(year = "1990"))
        val saved = repo.draft(id)!!
        assertEquals(NumistaSpecsEntity(5, 3.75, 22.0, "Laiton", saved.specs!!.fetchedAt), saved.specs)
        assertEquals("1990", saved.year)
    }
}
