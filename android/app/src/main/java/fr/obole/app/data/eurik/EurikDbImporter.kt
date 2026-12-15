package fr.obole.app.data.eurik

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.EurikImportEntity
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.typeKey
import java.io.File

/**
 * Code de pièce d'une sauvegarde Eurik (.db, table MyCollection) : pays, année, valeur sur 3 chiffres, type,
 * numéro éventuel, puis la lettre d'atelier. « DE2002100RA » = Allemagne 2002 1 € courante, atelier A ;
 * « FR2014200C2 » = 2e commémorative française de 2014 ; « DE2007200SD » = série commune, atelier D.
 * « - » à la fin = sans lettre (Grèce sans lettre, version normale d'une pièce qui a des variétés).
 */
data class EurikCode(
    val country: String,
    val year: Int,
    val cents: Int,
    /** 'R' courante, 'C' commémorative du pays, 'S' commémorative de la série commune. */
    val type: Char,
    /** Rang de la commémorative dans l'année chez Eurik (C1, C2…) ; null si une seule. */
    val index: Int?,
    val mark: String?,
) {
    companion object {
        private val PATTERN = Regex("""([A-Z]{2})(\d{4})(\d{3})([RCS])(\d?)([A-Za-z]*|-)""")

        fun parse(code: String): EurikCode? {
            val (country, year, cents, type, index, mark) = PATTERN.matchEntire(code.trim())?.destructured ?: return null
            return EurikCode(
                country, year.toInt(), cents.toInt(), type[0], index.toIntOrNull(),
                mark.takeIf { it.isNotEmpty() && it != "-" },
            )
        }
    }
}

/** Une ligne de la sauvegarde : code Eurik et quantité. */
data class EurikDbRow(val code: String, val quantity: Int) {
    val label get() = "$code ×$quantity"
}

/** Ce que doit contenir ma collection pour une pièce et une lettre (null = sans lettre). */
data class DetailTarget(
    val coinId: Long,
    /** Type de la pièce courante (lot « à placer » d'où la prendre) ; null pour une commémorative. */
    val typeKey: String?,
    val mark: String?,
    val wanted: Int,
    /** Clé de l'import Excel (eurik_import) qui compte déjà cette pièce. */
    val importKey: String,
)

/** Effet d'un import détaillé : exemplaires déjà là, lettres ajoutées, placés depuis « à placer », ajoutés. */
data class DetailCounts(val alreadyThere: Int = 0, val marked: Int = 0, val placed: Int = 0, val added: Int = 0) {
    val changed get() = marked + placed + added
}

data class DetailPlan(
    val file: String,
    val targets: List<DetailTarget>,
    val counts: DetailCounts,
    /** Lignes non reprises, avec leur raison. */
    val unknown: List<String>,
)

/**
 * Import d'une sauvegarde Eurik (.db) : contrairement aux exports Excel, elle donne l'année et l'atelier de chaque
 * pièce. Pour chaque pièce et lettre, la collection est complétée jusqu'à la quantité Eurik, dans cet ordre :
 * lettre donnée à un exemplaire sans lettre de la même pièce, exemplaire pris dans « à placer » (courantes), puis
 * ajout. Rien n'est retiré ; réimporter ne change rien.
 *
 * Commémoratives : « S » et « C » seul désignent une seule pièce de l'année. « C1 », « C2 »… suivent un ordre
 * propre à Eurik (différent de l'export Excel pour l'Allemagne) : un numéro n'est rattaché à une pièce que si les
 * quantités déjà possédées (import Excel) ne laissent qu'une possibilité, ou si aucune répartition ne changerait
 * rien (pas de lettre) ; sinon la ligne est listée, non reprise.
 */
class EurikDbImporter(
    private val db: OboleDatabase,
    private val collection: CollectionRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {

    suspend fun plan(file: String, rows: List<EurikDbRow>): DetailPlan {
        val dao = db.collectionDao()
        val coins = db.catalogDao().activeCoins()
        val items = dao.all()
        val coinItems = items.filter { it.euroCoinId != null }.groupBy { it.euroCoinId!! }
        val owned = coinItems.mapValues { (_, list) -> list.sumOf { it.quantity } }
        val unmarked = coinItems.mapValues { (_, list) -> list.filter { it.mintMark == null }.sumOf { it.quantity } }
        val unknown = mutableListOf<String>()
        val wanted = LinkedHashMap<Pair<Long, String?>, DetailTarget>()
        fun want(coin: CoinEntity, mark: String?, quantity: Int) {
            val type = coin.seriesKey?.takeIf { coin.kind == CoinEntity.KIND_REGULAR }?.let { typeKey(it, coin.cents) }
            val importKey = if (type != null) regularImportKey(type) else commemorativeImportKey(coin.key)
            wanted.merge(coin.id to mark, DetailTarget(coin.id, type, mark, quantity, importKey)) { a, b -> a.copy(wanted = a.wanted + b.wanted) }
        }

        val regular = coins.filter { it.kind == CoinEntity.KIND_REGULAR && !it.variant }.groupBy { Triple(it.country, it.year, it.cents) }
        val commemoratives = coins.filter { it.kind == CoinEntity.KIND_COMMEMORATIVE && !it.variant }.groupBy { it.country to it.year }
        // Commémoratives par pays, année et type (C du pays, S série commune), rattachées ensuite groupe par groupe
        val commemorativeLines = LinkedHashMap<Triple<String, Int, Char>, MutableList<Pair<EurikCode, EurikDbRow>>>()

        for (row in rows.filter { it.quantity > 0 }) {
            val code = EurikCode.parse(row.code)
            val label = row.label
            when {
                code == null -> unknown += "$label : code illisible"
                code.type == 'R' -> {
                    val match = regular[Triple(code.country, code.year, code.cents)].orEmpty()
                    if (match.size == 1) want(match.single(), code.mark, row.quantity)
                    else unknown += "$label : ${if (match.isEmpty()) "absente du catalogue" else "plusieurs pièces possibles"}"
                }
                else -> commemorativeLines.getOrPut(Triple(code.country, code.year, code.type)) { mutableListOf() } += code to row
            }
        }

        for ((group, lines) in commemorativeLines) {
            val (country, year, type) = group
            val candidates = commemoratives[country to year].orEmpty().filter { it.common == (type == 'S') }
            val byIndex = lines.groupBy { (code, _) -> code.index ?: 1 }
            val assignment = when {
                candidates.isEmpty() -> null
                candidates.size == 1 && byIndex.keys == setOf(1) -> mapOf(1 to candidates.single().id)
                else -> {
                    // Numéros C1, C2… : rattachés si une seule répartition colle aux quantités possédées
                    val found = assignments(
                        byIndex.mapValues { (_, list) -> list.sumOf { it.second.quantity } },
                        candidates.map { it.id to (owned[it.id] ?: 0) },
                    )
                    // Plusieurs répartitions, mais ni lettre dans Eurik ni exemplaire avec lettre : aucune ne change rien
                    found.singleOrNull() ?: found.firstOrNull()?.takeIf {
                        lines.all { (code, _) -> code.mark == null } && candidates.all { (unmarked[it.id] ?: 0) == (owned[it.id] ?: 0) }
                    }
                }
            }
            if (assignment == null) {
                val reason = if (candidates.isEmpty()) "absente du catalogue" else "laquelle des commémoratives $country $year ? (ordre Eurik inconnu)"
                lines.forEach { (_, row) -> unknown += "${row.label} : $reason" }
                continue
            }
            val byId = candidates.associateBy { it.id }
            for ((index, list) in byIndex) list.forEach { (code, row) -> want(byId.getValue(assignment.getValue(index)), code.mark, row.quantity) }
        }

        val targets = wanted.values.toList()
        return DetailPlan(file, targets, simulate(targets, items.snapshot()).counts, unknown)
    }

    /** Applique le plan ; relit la collection dans la transaction (aperçu éventuellement ancien). */
    suspend fun apply(plan: DetailPlan): DetailCounts = db.withTransaction {
        val dao = db.collectionDao()
        val result = simulate(plan.targets, dao.all().snapshot())
        for (op in result.operations) {
            when (op) {
                is Operation.Mark -> collection.markInTransaction(op.coinId, op.mark, op.count)
                is Operation.Place -> collection.placeInTransaction(op.coinId, op.typeKey, op.mark, op.count)
                is Operation.Add -> collection.addInTransaction(op.coinId, op.mark, op.count)
            }
        }
        // Un import Excel ultérieur ne doit pas rajouter ces pièces : elles comptent comme déjà importées
        val stored = dao.importedQuantities().associate { it.key to it.quantity }
        val time = now()
        dao.upsertImported(
            plan.targets.groupBy { it.importKey }
                .map { (key, list) -> key to list.sumOf { it.wanted } }
                .filter { (key, quantity) -> quantity > (stored[key] ?: 0) }
                .map { (key, quantity) -> EurikImportEntity(key, quantity, time) },
        )
        result.counts
    }

    /** Mouvements dans ma collection, appliqués par CollectionRepository. */
    private sealed interface Operation {
        data class Mark(val coinId: Long, val mark: String, val count: Int) : Operation
        data class Place(val coinId: Long, val typeKey: String, val mark: String?, val count: Int) : Operation
        data class Add(val coinId: Long, val mark: String?, val count: Int) : Operation
    }

    private class Snapshot(val coins: MutableMap<Pair<Long, String?>, Int>, val withoutYear: MutableMap<String, Int>)

    private class Simulation(val operations: List<Operation>, val counts: DetailCounts)

    private fun List<ItemEntity>.snapshot() = Snapshot(
        coins = filter { it.euroCoinId != null }.associate { (it.euroCoinId!! to it.mintMark) to it.quantity }.toMutableMap(),
        withoutYear = filter { it.euroTypeKey != null }.associate { it.euroTypeKey!! to it.quantity }.toMutableMap(),
    )

    private fun simulate(targets: List<DetailTarget>, state: Snapshot): Simulation {
        val operations = mutableListOf<Operation>()
        var alreadyThere = 0
        var marked = 0
        var placed = 0
        var added = 0
        fun coin(coinId: Long, mark: String?, delta: Int) = state.coins.merge(coinId to mark, delta, Int::plus)
        for ((coinId, group) in targets.groupBy { it.coinId }) {
            // Les exemplaires sans lettre voulus tels quels ne reçoivent pas de lettre
            val keepUnmarked = group.filter { it.mark == null }.sumOf { it.wanted }
            for (target in group.sortedBy { it.mark != null }) {
                val have = state.coins[coinId to target.mark] ?: 0
                var missing = target.wanted - have
                alreadyThere += minOf(have, target.wanted)
                if (missing <= 0) continue
                if (target.mark != null) {
                    val count = minOf(missing, ((state.coins[coinId to null] ?: 0) - keepUnmarked).coerceAtLeast(0))
                    if (count > 0) {
                        operations += Operation.Mark(coinId, target.mark, count)
                        coin(coinId, null, -count)
                        coin(coinId, target.mark, count)
                        marked += count
                        missing -= count
                    }
                }
                target.typeKey?.let { type ->
                    val count = minOf(missing, state.withoutYear[type] ?: 0)
                    if (count > 0) {
                        operations += Operation.Place(coinId, type, target.mark, count)
                        state.withoutYear.merge(type, -count, Int::plus)
                        coin(coinId, target.mark, count)
                        placed += count
                        missing -= count
                    }
                }
                if (missing > 0) {
                    operations += Operation.Add(coinId, target.mark, missing)
                    coin(coinId, target.mark, missing)
                    added += missing
                }
            }
        }
        return Simulation(operations, DetailCounts(alreadyThere, marked, placed, added))
    }

    companion object {
        /**
         * Répartitions numéro Eurik -> pièce où chaque pièce choisie a exactement la quantité du numéro ; deux au
         * plus (assez pour savoir si elle est unique).
         */
        internal fun assignments(quantities: Map<Int, Int>, candidates: List<Pair<Long, Int>>): List<Map<Int, Long>> {
            val indices = quantities.keys.toList()
            if (indices.size > candidates.size) return emptyList()
            val found = mutableListOf<Map<Int, Long>>()
            fun search(position: Int, chosen: Map<Int, Long>) {
                if (found.size > 1) return
                if (position == indices.size) {
                    found += chosen
                    return
                }
                val index = indices[position]
                for ((id, owned) in candidates) {
                    if (id !in chosen.values && owned == quantities.getValue(index)) search(position + 1, chosen + (index to id))
                }
            }
            search(0, emptyMap())
            return found
        }

        /**
         * Lit la table MyCollection d'une sauvegarde Eurik ; EurikException si ce n'en est pas une. SQLite ne lit
         * qu'un vrai fichier : copie temporaire dans `cacheDir`, effacée ensuite.
         */
        fun readRows(name: String, bytes: ByteArray, cacheDir: File): List<EurikDbRow> {
            val copy = File.createTempFile("eurik", ".db", cacheDir)
            try {
                copy.writeBytes(bytes)
                return SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
                    database.rawQuery("SELECT idCoin, Quantity FROM MyCollection", null).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) add(EurikDbRow(cursor.getString(0).orEmpty(), cursor.getInt(1)))
                        }
                    }
                }
            } catch (e: SQLiteException) {
                throw EurikException("$name : pas une sauvegarde Eurik (${e.message})")
            } finally {
                copy.delete()
            }
        }

        /** En-tête d'un fichier SQLite. */
        fun isSqlite(bytes: ByteArray): Boolean = bytes.copyOf(SQLITE_HEADER.size).contentEquals(SQLITE_HEADER)

        private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    }
}
