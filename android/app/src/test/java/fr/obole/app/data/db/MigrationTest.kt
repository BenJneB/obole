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
        val db = Room.databaseBuilder(context, OboleDatabase::class.java, DB).build().also { room = it }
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
        val db = Room.databaseBuilder(context, OboleDatabase::class.java, DB).build().also { room = it }
        val item = db.collectionDao().all().single()
        assertEquals(5, item.quantity)
        assertEquals(null, db.collectionDao().coinNoteNow(1))
        assertEquals(5, db.collectionDao().importedQuantities().single().quantity)
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
