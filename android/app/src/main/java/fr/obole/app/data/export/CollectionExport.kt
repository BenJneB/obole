package fr.obole.app.data.export

import fr.obole.app.data.centsLabel
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.ExportItem
import fr.obole.app.data.db.OboleDatabase
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.Writer
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Valeur d'une colonne : texte, nombre ou rien (case vide en CSV, null en JSON). */
private sealed interface Cell {
    data class Text(val value: String) : Cell
    data class Number(val value: kotlin.Number) : Cell
    data object Empty : Cell
}

private fun text(value: String?) = value?.takeIf { it.isNotEmpty() }?.let(Cell::Text) ?: Cell.Empty
private fun number(value: kotlin.Number?) = value?.let(Cell::Number) ?: Cell.Empty

/** Ligne d'export : colonnes d'Obole v1, dans le même ordre ([V1_COLUMNS]), puis [EXTRA_COLUMNS]. */
private class Row(val cells: Map<String, Cell>, val photos: List<String>)

/**
 * Export de toute la collection (Réglages, phase A6), lisible hors de l'appli : CSV pour Excel et JSON.
 * Mêmes colonnes et même forme qu'Obole v1 (backend/app/routes/export.py). Une pièce euro est décrite par le
 * catalogue (pays, valeur, année, titre, N# Numista) ; deux colonnes en fin de ligne disent ce qu'elle y est.
 */
class CollectionExport(private val db: OboleDatabase, private val zone: ZoneId = ZoneId.systemDefault()) {

    /** CSV : BOM UTF-8 (accents corrects dans Excel), séparateur virgule, fins de ligne CRLF, comme la v1. */
    suspend fun writeCsv(out: Writer) {
        val rows = rows()
        out.write("\uFEFF")
        out.write(COLUMNS.joinToString(",") + "\r\n")
        for (row in rows) {
            val values = COLUMNS.map { column ->
                if (column == "photos") row.photos.joinToString(" ") else when (val cell = row.cells[column] ?: Cell.Empty) {
                    is Cell.Text -> cell.value
                    is Cell.Number -> formatNumber(cell.value)
                    Cell.Empty -> ""
                }
            }
            out.write(values.joinToString(",", transform = ::csvField) + "\r\n")
        }
        out.flush()
    }

    /** JSON : { "exported_at", "items": [...] }, une entrée par objet avec la liste de ses photos. */
    suspend fun writeJson(out: Writer, now: Instant = Instant.now()) {
        val items = rows().map { row ->
            JsonObject(
                COLUMNS.associateWith { column ->
                    if (column == "photos") JsonArray(row.photos.map(::JsonPrimitive)) else row.cells[column].toJson()
                },
            )
        }
        val payload = buildJsonObject {
            put("exported_at", LocalDateTime.ofInstant(now, zone).truncatedTo(ChronoUnit.SECONDS).toString())
            put("items", JsonArray(items))
        }
        out.write(prettyJson.encodeToString(JsonElement.serializer(), payload))
        out.flush()
    }

    private suspend fun rows(): List<Row> {
        val dao = db.exportDao()
        val countries = db.catalogDao().countries().associateBy { it.code }
        val series = dao.allSeries().associateBy { it.key }
        val photos = dao.photos().groupBy({ it.itemId }, { it.path })
        return dao.items().map { export ->
            val item = export.item
            val countryCode = export.coinCountry ?: export.typeCountry
            val cents = export.coinCents ?: export.typeCents
            val seriesKey = export.coinSeries ?: export.typeSeries
            val euro = countryCode != null
            val numistaId = item.numistaId ?: export.coinNumista ?: export.typeNumista?.split(',')?.singleOrNull()?.toLongOrNull()
            val title = item.numistaTitle ?: export.coinTitle ?: seriesKey?.let { series[it]?.label?.ifEmpty { null } }
            val cells = mapOf(
                "object_type" to text(item.objectType),
                "country" to text(item.country ?: countryCode?.let { countries[it]?.name ?: it }),
                "issuer_code" to text(item.issuerCode ?: countryCode?.let { countries[it]?.numistaIssuer }),
                "denomination" to text(item.denomination ?: cents?.let(::centsLabel)),
                "currency" to text(item.currency ?: if (euro) "euro" else null),
                "year" to number(item.year ?: export.coinYear),
                "mint_mark" to text(item.mintMark),
                "numista_id" to number(numistaId),
                "numista_title" to text(title),
                "numista_url" to text(item.numistaUrl),
                "condition" to text(item.condition ?: export.noteCondition),
                "quantity" to number(item.quantity),
                "acquired_date" to text(item.acquiredDate),
                "acquired_price" to number(item.acquiredPrice),
                "estimated_value" to number(item.estimatedValue),
                "storage_location" to text(item.storageLocation),
                "notes" to text(item.notes ?: export.noteNotes),
                "tags" to text(item.tags),
                "identification_source" to text(if (numistaId != null) "numista" else "manual"),
                "id" to number(item.id),
                "created_at" to text(isoTime(item.createdAt)),
                "updated_at" to text(isoTime(item.updatedAt)),
                "euro_kind" to text(
                    when {
                        export.coinKind == CoinEntity.KIND_COMMEMORATIVE -> "commemorative"
                        export.coinKind != null -> "regular"
                        export.typeSeries != null -> "regular_without_year"
                        else -> null
                    },
                ),
                "euro_key" to text(export.coinKey ?: item.euroTypeKey),
            )
            Row(cells, photos[item.id].orEmpty())
        }
    }

    private fun isoTime(millis: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).truncatedTo(ChronoUnit.SECONDS).toString()

    companion object {
        /** Colonnes d'Obole v1 (champs de models.Item hors ai_raw_json, puis photos). */
        val V1_COLUMNS = listOf(
            "object_type", "country", "issuer_code", "denomination", "currency", "year", "mint_mark",
            "numista_id", "numista_title", "numista_url", "condition", "quantity", "acquired_date",
            "acquired_price", "estimated_value", "storage_location", "notes", "tags", "identification_source",
            "id", "created_at", "updated_at", "photos",
        )

        /** Ajoutées après celles de la v1 : nature de la pièce euro et sa clé dans le catalogue. */
        val EXTRA_COLUMNS = listOf("euro_kind", "euro_key")

        val COLUMNS = V1_COLUMNS + EXTRA_COLUMNS

        private val prettyJson = kotlinx.serialization.json.Json { prettyPrint = true }
    }
}

private fun Cell?.toJson(): JsonElement = when (this) {
    is Cell.Text -> JsonPrimitive(value)
    is Cell.Number -> JsonPrimitive(value)
    else -> JsonNull
}

/** Comme Python : 3.0 → « 3.0 », 12.5 → « 12.5 », entiers tels quels. */
internal fun formatNumber(value: Number): String = when (value) {
    is Double -> if (value == Math.floor(value) && kotlin.math.abs(value) < 1e15) "${value.toLong()}.0" else value.toBigDecimal().toPlainString()
    else -> value.toString()
}

/** Champ CSV (RFC 4180) : entre guillemets s'il contient une virgule, un guillemet ou un retour à la ligne. */
internal fun csvField(value: String): String =
    if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

/** Nom de fichier proposé : obole-2026-12-14.csv. */
fun exportFileName(extension: String, today: java.time.LocalDate = java.time.LocalDate.now()) = "obole-$today.$extension"

