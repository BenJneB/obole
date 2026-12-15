package fr.obole.app.data.export

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.PhotoEntity
import fr.obole.app.data.objects.ObjectDraft
import fr.obole.app.data.objects.ObjectRepository
import fr.obole.app.data.objects.PhotoStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneOffset

/** Export CSV / JSON : colonnes et format d'Obole v1, pièces euro décrites par le catalogue. */
@RunWith(RobolectricTestRunner::class)
class CollectionExportTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
    private val export = CollectionExport(db, zone = ZoneOffset.UTC)

    @After
    fun tearDown() = db.close()

    private fun fill() = runBlocking {
        CatalogLoader(db) {
            """
            {"format":1,"version":"t","countries":[{"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0}],
             "series":[{"key":"DE:2002","country":"DE","label":"Aigle","year_from":2002,"year_to":2002,"variant":false}],
             "coins":[{"key":"C:DE:2006:sh","kind":"commemorative","country":"DE","year":2006,"cents":200,"title":"Schleswig","numista_type_id":7},
                      {"key":"R:DE:2002:2002:50","kind":"regular","country":"DE","year":2002,"cents":50,"series":"DE:2002","numista_type_id":9}]}
            """.trimIndent().reader()
        }.load()
        val euro = CollectionRepository(db, now = { 0L })
        val sh = db.catalogDao().coin("C:DE:2006:sh")!!.id
        euro.adjust(sh, "A", 2)
        euro.setCondition(sh, "SUP")
        euro.adjustWithoutYear("DE:2002:50", 1)
        val dir = File(context.filesDir, "export-test")
        val objects = ObjectRepository(db, PhotoStore(dir, dir), now = { 1_765_000_000_000L })
        val id = objects.save(
            ObjectDraft(
                objectType = ObjectType.BANKNOTE, country = "France", denomination = "100", currency = "Francs",
                notes = "pli, \"Delacroix\"\nligne 2", estimatedValue = "3", acquiredPrice = "12,5", tags = "b, a",
            ),
        )
        db.objectDao().upsertPhoto(PhotoEntity(itemId = id, side = "obverse", path = "photos/x.jpg", createdAt = 0))
    }

    @Test
    fun `CSV - BOM, colonnes v1 puis euro, champs echappes, pieces euro decrites`() = runBlocking {
        fill()
        val out = StringWriter().also { export.writeCsv(it) }.toString()
        assertTrue(out.startsWith("﻿"))
        val lines = out.removePrefix("﻿").split("\r\n")
        assertEquals(CollectionExport.COLUMNS.joinToString(","), lines[0])
        assertEquals(
            "object_type,country,issuer_code,denomination,currency,year,mint_mark,numista_id,numista_title,numista_url," +
                "condition,quantity,acquired_date,acquired_price,estimated_value,storage_location,notes,tags," +
                "identification_source,id,created_at,updated_at,photos,euro_kind,euro_key",
            lines[0],
        )
        assertEquals(
            "coin,Allemagne,allemagne,2 €,euro,2006,A,7,Schleswig,,SUP,2,,,,,,,numista,1,1970-01-01T00:00,1970-01-01T00:00,," +
                "commemorative,C:DE:2006:sh",
            lines[1],
        )
        assertEquals("coin,Allemagne,allemagne,50 c,euro,,,9,Aigle,,,1,,,,,,,numista,2,1970-01-01T00:00,1970-01-01T00:00,,regular_without_year,DE:2002:50", lines[2])
        assertTrue(lines[3], lines[3].startsWith("banknote,France,,100,Francs,,,,,,,1,,12.5,3.0,,\"pli, \"\"Delacroix\"\"\nligne 2\",\"b, a\",manual,3,"))
        assertTrue(lines[3].endsWith(",photos/x.jpg,,"))
    }

    @Test
    fun `JSON - forme v1, nombres types, photos en liste`() = runBlocking {
        fill()
        val text = StringWriter().also { export.writeJson(it, Instant.parse("2026-12-14T10:00:00Z")) }.toString()
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals("2026-12-14T10:00", root["exported_at"]!!.jsonPrimitive.content)
        val items = root["items"]!!.jsonArray
        assertEquals(3, items.size)
        val note = items[2].jsonObject
        assertEquals(3.0, note["estimated_value"]!!.jsonPrimitive.content.toDouble(), 0.0)
        assertEquals("photos/x.jpg", note["photos"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("null", note["year"].toString())
        assertEquals(CollectionExport.COLUMNS, note.keys.toList())
    }

    @Test
    fun `nombres comme Python`() {
        assertEquals("3.0", formatNumber(3.0))
        assertEquals("12.5", formatNumber(12.5))
        assertEquals("42", formatNumber(42L))
        assertEquals("a", csvField("a"))
        assertEquals("\"a,b\"", csvField("a,b"))
    }
}
