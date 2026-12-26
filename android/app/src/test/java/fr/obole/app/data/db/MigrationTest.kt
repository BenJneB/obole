package fr.obole.app.data.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Migrations : une base d'une version précédente, créée d'après son schéma exporté (app/schemas), est ouverte par
 * l'appli. Room applique les migrations et vérifie le schéma obtenu ; les données doivent être gardées.
 * (Même méthode que FreeDrop : MigrationTestHelper ne trouve pas les schémas sous Robolectric.)
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var room: OboleDatabase? = null

    @After
    fun tearDown() {
        room?.close()
        context.deleteDatabase(DB)
    }

    private fun createDatabase(version: Int, fill: (SupportSQLiteDatabase) -> Unit) {
        val schema = Json.parseToJsonElement(File("schemas/${OboleDatabase::class.qualifiedName}/$version.json").readText())
        // Tables puis index de cette version (Room vérifie aussi les index après migration)
        val createSql = schema.jsonObject.getValue("database").jsonObject.getValue("entities").jsonArray.flatMap {
            val entity = it.jsonObject
            val table = entity.getValue("tableName").jsonPrimitive.content
            val indices = entity["indices"]?.jsonArray.orEmpty().map { index -> index.jsonObject.getValue("createSql").jsonPrimitive.content }
            (listOf(entity.getValue("createSql").jsonPrimitive.content) + indices).map { sql -> sql.replace("\${TABLE_NAME}", table) }
        }
        val callback = object : SupportSQLiteOpenHelper.Callback(version) {
            override fun onCreate(db: SupportSQLiteDatabase) = createSql.forEach(db::execSQL)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context).name(DB).callback(callback).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { fill(it.writableDatabase) }
    }

    /** Ouverture comme dans l'appli (OboleDatabase.create) : migrations manuelles comprises. */
    private fun open(): OboleDatabase =
        Room.databaseBuilder(context, OboleDatabase::class.java, DB).addMigrations(*MIGRATIONS).build().also { room = it }

    @Test
    fun `version 1 - catalogue garde, collection vide, alias vides`() = runBlocking {
        createDatabase(1) {
            it.execSQL("INSERT INTO catalog_info (id, version) VALUES (1, 'v1')")
            it.execSQL("INSERT INTO euro_countries (code, name, numistaIssuer, sortOrder) VALUES ('DE', 'Allemagne', 'allemagne', 0)")
            it.execSQL(
                "INSERT INTO euro_coins (key, kind, country, year, cents, variant, common, announced, setsOnly, retired) " +
                    "VALUES ('R:DE:2002:2002:200', 'regular', 'DE', 2002, 200, 0, 0, 0, 0, 0)",
            )
        }
        val db = open()
        assertEquals("v1", db.catalogDao().version())
        assertEquals(2002, db.catalogDao().coin("R:DE:2002:2002:200")!!.year)
        assertEquals("", db.catalogDao().countries().single().aliases)
        assertEquals(0, db.collectionDao().all().size)
    }

    @Test
    fun `version 2 - collection gardee, notes vides`() = runBlocking {
        createDatabase(2) {
            it.execSQL(
                "INSERT INTO items (quantity, euroSeriesKey, cents, createdAt, updatedAt) VALUES (5, 'DE:2002', 200, 1, 1)",
            )
            it.execSQL("INSERT INTO eurik_import (key, quantity, importedAt) VALUES ('R:DE:2002:200', 5, 1)")
        }
        val db = open()
        val item = db.collectionDao().all().single()
        assertEquals(5, item.quantity)
        assertEquals("DE:2002:200", item.euroTypeKey) // v4 : série + valeur -> type
        assertEquals(null, db.collectionDao().coinNoteNow(1))
        assertEquals(5, db.collectionDao().importedQuantities().single().quantity)
    }

    @Test
    fun `version 3 - types deduits des pieces, exemplaires sans annee relies au type, autres champs vides`() = runBlocking {
        createDatabase(3) {
            it.execSQL("INSERT INTO euro_countries (code, name, numistaIssuer, sortOrder, aliases) VALUES ('DE', 'Allemagne', 'allemagne', 0, '')")
            val coin = "INSERT INTO euro_coins (key, kind, country, year, cents, seriesKey, variant, common, announced, setsOnly, numistaTypeId, retired) VALUES "
            it.execSQL(coin + "('R:DE:2002:2002:200', 'regular', 'DE', 2002, 200, 'DE:2002', 0, 0, 0, 0, 90, 0)")
            it.execSQL(coin + "('R:DE:2002:2003:200', 'regular', 'DE', 2003, 200, 'DE:2002', 0, 0, 0, 0, 12, 0)")
            it.execSQL(coin + "('R:DE:2002:2002:100', 'regular', 'DE', 2002, 100, 'DE:2002', 0, 0, 0, 0, NULL, 1)")
            it.execSQL(coin + "('C:DE:2006:sh', 'commemorative', 'DE', 2006, 200, NULL, 0, 0, 0, 0, 7, 0)")
            it.execSQL("INSERT INTO items (quantity, euroSeriesKey, cents, createdAt, updatedAt) VALUES (3, 'DE:2002', 200, 1, 1)")
            it.execSQL("INSERT INTO items (quantity, euroCoinId, mintMark, notes, createdAt, updatedAt) VALUES (2, 1, 'A', 'ok', 1, 2)")
        }
        val db = open()
        val type = db.catalogDao().type("DE:2002:200")!!
        assertEquals("12,90", type.numistaTypeIds)
        assertEquals(false, type.retired)
        assertEquals(true, db.catalogDao().type("DE:2002:100")!!.retired) // toutes ses pièces sont retirées
        assertEquals(null, db.catalogDao().type("DE:2006:200")) // pas de type pour une commémorative

        val (withoutYear, placed) = db.collectionDao().all()
        assertEquals("DE:2002:200", withoutYear.euroTypeKey)
        assertEquals(null, placed.euroTypeKey)
        assertEquals(ItemEntity(id = 2, quantity = 2, euroCoinId = 1, mintMark = "A", notes = "ok", createdAt = 1, updatedAt = 2), placed)
        val types = db.collectionDao().regularTypes().first().single()
        assertEquals(3, types.withoutYear)
        assertEquals(2, types.byYear)
    }

    @Test
    fun `version 4 - collection gardee, tables de synchro Numista vides`() = runBlocking {
        createDatabase(4) {
            it.execSQL("INSERT INTO items (quantity, objectType, numistaId, createdAt, updatedAt) VALUES (2, 'banknote', 42, 1, 1)")
        }
        val db = open()
        assertEquals(42L, db.collectionDao().all().single().numistaId)
        assertEquals(emptyList<NumistaLinkEntity>(), db.numistaDao().links())
        assertEquals(emptyList<NumistaIssuesEntity>(), db.numistaDao().issues(listOf(1L)))
        assertEquals(2, db.numistaDao().syncRows().single().quantity)
    }

    @Test
    fun `version 5 - collection gardee, caracteristiques vides, a lire sur Numista`() = runBlocking {
        createDatabase(5) {
            it.execSQL("INSERT INTO items (quantity, objectType, numistaId, year, createdAt, updatedAt) VALUES (1, 'coin', 929, 1985, 1, 1)")
        }
        val db = open()
        assertEquals(1985, db.collectionDao().all().single().year)
        assertEquals(listOf(929L), db.objectDao().specsMissing().first())
        db.numistaDao().putSpecs(listOf(NumistaSpecsEntity(929, 3.75, 22.0, "Laiton", 5)))
        assertEquals(emptyList<Long>(), db.objectDao().specsMissing().first())
    }

    @Test
    fun `version 6 - caracteristiques deplacees par fiche Numista, objets et photos gardes`() = runBlocking {
        createDatabase(6) {
            val insert = "INSERT INTO items (quantity, objectType, numistaId, weight, diameter, composition, specsAt, createdAt, updatedAt) VALUES "
            it.execSQL(insert + "(1, 'coin', 929, 3.75, 22.0, 'Laiton', 5, 1, 1)")
            it.execSQL(insert + "(2, 'coin', 929, 3.75, 22.0, 'Laiton', 5, 1, 1)")
            it.execSQL(insert + "(1, 'banknote', 42, NULL, NULL, NULL, 7, 1, 1)")
            it.execSQL(insert + "(1, 'coin', 77, NULL, NULL, NULL, NULL, 1, 1)")
            it.execSQL("INSERT INTO photos (itemId, side, path, createdAt) VALUES (1, 'obverse', 'photos/a.jpg', 1)")
        }
        val db = open()
        assertEquals(listOf(1, 2, 1, 1), db.collectionDao().all().map { it.quantity })
        assertEquals(
            listOf(NumistaSpecsEntity(42, null, null, null, 7), NumistaSpecsEntity(929, 3.75, 22.0, "Laiton", 5)),
            db.numistaDao().allSpecs(),
        )
        assertEquals(listOf(77L), db.objectDao().specsMissing().first())
        assertEquals(listOf("photos/a.jpg"), db.objectDao().photoPaths())
    }

    @Test
    fun `version 7 - caracteristiques gardees, cache Numista vide et utilisable`() = runBlocking {
        createDatabase(7) {
            it.execSQL("INSERT INTO items (quantity, objectType, numistaId, createdAt, updatedAt) VALUES (2, 'coin', 929, 1, 1)")
            it.execSQL("INSERT INTO numista_specs (typeId, weight, fetchedAt) VALUES (929, 3.75, 5)")
        }
        val db = open()
        assertEquals(2, db.collectionDao().all().single().quantity)
        assertEquals(3.75, db.numistaDao().specs(929)!!.weight!!, 0.0)
        assertEquals(null, db.numistaDao().cached("k"))
        db.numistaDao().putCached(NumistaCacheEntity("k", "{}", 1))
        assertEquals("{}", db.numistaDao().cached("k")!!.json)
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
