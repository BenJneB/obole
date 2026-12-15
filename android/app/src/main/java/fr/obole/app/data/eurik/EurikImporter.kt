package fr.obole.app.data.eurik

import androidx.room.withTransaction
import fr.obole.app.data.centsLabel
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.CountryEntity
import fr.obole.app.data.db.EurikImportEntity
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.typeKey

/** Clés de `eurik_import` (quantité déjà importée), communes aux imports Excel et sauvegarde .db. */
internal fun regularImportKey(typeKey: String) = "R:$typeKey"

internal fun commemorativeImportKey(coinKey: String) = "C:$coinKey"

/** Où va une ligne Eurik : une commémorative du catalogue, ou les exemplaires sans année d'un type de pièce courante. */
sealed interface ImportTarget {
    data class Coin(val coinId: Long) : ImportTarget
    data class WithoutYear(val typeKey: String) : ImportTarget
}

/** Une ligne reconnue : quantité déjà importée et quantité du fichier. */
data class ImportChange(val key: String, val label: String, val target: ImportTarget, val previous: Int, val wanted: Int) {
    val added get() = (wanted - previous).coerceAtLeast(0)
}

/** Aperçu d'un import, avant de l'appliquer. */
data class ImportPlan(
    val files: List<String>,
    val changes: List<ImportChange>,
    /** Lignes possédées absentes du catalogue (titre ou série inconnus), non importées. */
    val unknown: List<String>,
    val skipped: List<SkippedRow>,
) {
    /** Lignes jamais importées. */
    val new get() = changes.filter { it.previous == 0 && it.wanted > 0 }
    /** Quantité en hausse depuis le dernier import. */
    val increased get() = changes.filter { it.previous > 0 && it.wanted > it.previous }
    /** Quantité en baisse : ignorée, rien n'est jamais retiré. */
    val decreased get() = changes.filter { it.wanted < it.previous }
    val piecesToAdd get() = changes.sumOf { it.added }
}

data class ImportResult(val lines: Int, val pieces: Int)

/**
 * Import de ma collection depuis les exports Eurik (phase A2).
 * Commémoratives : rapprochées des pièces du catalogue par pays, année, série et titre Eurik (le catalogue est
 * construit à partir de ces mêmes exports) ; deux lignes identiques (variétés colorées) vont, dans l'ordre, aux
 * pièces de même titre. Courantes : quantité par série × valeur, en exemplaires « à placer » (sans année).
 * Réimporter n'ajoute que les hausses ; rien n'est supprimé ni diminué.
 */
class EurikImporter(
    private val db: OboleDatabase,
    private val collection: CollectionRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** Parseur dont les noms de pays viennent du catalogue (nom, code ISO, alias). */
    suspend fun parser(): EurikParser {
        val byName = db.catalogDao().countries().flatMap { country ->
            (listOf(country.name, country.code) + country.aliases.split(CountryEntity.ALIAS_SEPARATOR))
                .filter { it.isNotBlank() }.map { normalize(it) to country.code }
        }.toMap()
        return EurikParser { byName[normalize(it)] }
    }

    suspend fun plan(files: List<EurikFile>): ImportPlan {
        val previous = db.collectionDao().importedQuantities().associate { it.key to it.quantity }
        val changes = mutableListOf<ImportChange>()
        val unknown = mutableListOf<String>()
        for (file in files) {
            when (file) {
                is EurikFile.Commemorative -> planCommemoratives(file, previous, changes, unknown)
                is EurikFile.Regular -> planRegular(file, previous, changes, unknown)
            }
        }
        return ImportPlan(
            files = files.map { it.name },
            changes = changes.filter { it.wanted > 0 || it.previous > 0 },
            unknown = unknown,
            skipped = files.flatMap { it.skipped },
        )
    }

    private suspend fun planCommemoratives(
        file: EurikFile.Commemorative,
        previous: Map<String, Int>,
        changes: MutableList<ImportChange>,
        unknown: MutableList<String>,
    ) {
        val coins = db.collectionDao().commemorativeRefs()
            .groupBy { listOf(it.country, it.year.toString(), normalize(it.eurikSeries.orEmpty()), normalize(it.title.orEmpty())) }
        val used = HashMap<List<String>, Int>()
        for (row in file.rows) {
            val match = listOf(row.country, row.year.toString(), normalize(row.series), normalize(row.title))
            val index = used.merge(match, 1, Int::plus)!! - 1
            val coin = coins[match]?.getOrNull(index)
            val label = "${row.country} ${row.year} « ${row.title} »"
            if (coin == null) {
                if (row.quantity > 0) unknown += label
                continue
            }
            val key = commemorativeImportKey(coin.key)
            changes += ImportChange(key, label, ImportTarget.Coin(coin.id), previous[key] ?: 0, row.quantity)
        }
    }

    private suspend fun planRegular(
        file: EurikFile.Regular,
        previous: Map<String, Int>,
        changes: MutableList<ImportChange>,
        unknown: MutableList<String>,
    ) {
        // Clé de série du catalogue : pays + année de début + libellé (l'année de fin avance à chaque export)
        val series = db.catalogDao().activeSeries().associateBy { Triple(it.country, it.yearFrom, normalize(it.label)) }
        for (row in file.rows) {
            val label = "${row.country} ${row.yearFrom}-${row.yearTo} « ${row.label.ifEmpty { "-" }} »"
            val match = series[Triple(row.country, row.yearFrom, normalize(row.label))]
            if (match == null) {
                if (row.quantities.values.any { it > 0 }) unknown += "$label (série absente du catalogue)"
                continue
            }
            for ((cents, quantity) in row.quantities) {
                val type = typeKey(match.key, cents)
                val key = regularImportKey(type)
                changes += ImportChange(key, "$label ${centsLabel(cents)}", ImportTarget.WithoutYear(type), previous[key] ?: 0, quantity)
            }
        }
    }

    /** Applique les hausses ; relit les quantités importées dans la transaction (aperçu éventuellement ancien). */
    suspend fun apply(plan: ImportPlan): ImportResult = db.withTransaction {
        val dao = db.collectionDao()
        val stored = dao.importedQuantities().associate { it.key to it.quantity }
        val time = now()
        var lines = 0
        var pieces = 0
        val records = mutableListOf<EurikImportEntity>()
        for (change in plan.changes) {
            val before = stored[change.key] ?: 0
            val delta = change.wanted - before
            if (delta <= 0) continue
            when (val target = change.target) {
                is ImportTarget.Coin -> collection.addInTransaction(target.coinId, null, delta)
                is ImportTarget.WithoutYear -> collection.addWithoutYearInTransaction(target.typeKey, delta)
            }
            records += EurikImportEntity(change.key, change.wanted, time)
            lines++
            pieces += delta
        }
        dao.upsertImported(records)
        ImportResult(lines, pieces)
    }
}
