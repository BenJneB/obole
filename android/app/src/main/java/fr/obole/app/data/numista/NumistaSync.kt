package fr.obole.app.data.numista

import fr.obole.app.data.centsLabel
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.NumistaIssuesEntity
import fr.obole.app.data.db.NumistaLinkEntity
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.SyncRow

/** Un objet de ma collection vu par la synchro : [OwnedPiece] ou [Unlinked]. */
sealed interface Resolved

/**
 * Exemplaires d'un objet, reliés à une fiche Numista (et à un millésime si on sait lequel). [unknownIssue] : pièce euro
 * dont on ne sait pas choisir le millésime Numista (atelier inconnu).
 */
data class OwnedPiece(
    val typeId: Long,
    val issueId: Long?,
    val quantity: Int,
    val grade: String?,
    val label: String,
    val unknownIssue: Boolean = false,
) : Resolved

/**
 * Objet impossible à envoyer : pas de fiche Numista. [coinKey] : pièce du catalogue euro, qu'on peut relier à une
 * fiche par une recherche ([query] : texte proposé) ; null sinon (objet sans N#, à compléter dans sa fiche ; type
 * couvrant plusieurs fiches).
 */
data class Unlinked(
    val label: String,
    val quantity: Int,
    val coinKey: String?,
    val reason: UnlinkedReason,
    val query: String? = null,
) : Resolved

enum class UnlinkedReason { NO_TYPE, SEVERAL_TYPES, NO_NUMISTA_ID }

/** Un ajout à faire sur Numista : une requête POST. [labels] : objets Obole concernés. */
data class PushLine(
    val typeId: Long,
    val issueId: Long?,
    val grade: String?,
    val quantity: Int,
    val labels: List<String>,
    val unknownIssue: Boolean = false,
) {
    val label: String get() = labels.distinct().joinToString(" · ")
}

/**
 * Exemplaires d'Obole avec millésime comptés comme déjà sur Numista, où ils sont sans millésime (envoyés avant que
 * l'année ou l'atelier soit connu) : millésime à compléter à la main sur numista.com. [issueId] : celui d'Obole.
 */
data class YearToFill(val typeId: Long, val issueId: Long, val quantity: Int, val labels: List<String>) {
    val label: String get() = labels.distinct().joinToString(" · ")
}

/**
 * Ce que la synchro enverrait. [already] : exemplaires déjà sur Numista (dont [yearsToFill]) ; [onlyOnNumista] :
 * exemplaires présents seulement sur Numista (jamais retirés) ; [withoutIssue] : exemplaires à envoyer sans millésime
 * (atelier ou année inconnus).
 */
data class PushPlan(
    val lines: List<PushLine>,
    val already: Int,
    val onlyOnNumista: Int,
    val unlinked: List<Unlinked>,
    val requestsUsed: Int = 0,
    val yearsToFill: List<YearToFill> = emptyList(),
) {
    val pieces: Int get() = lines.sumOf { it.quantity }
    val withoutIssue: Int get() = lines.filter { it.unknownIssue }.sumOf { it.quantity }
}

/** Synchro arrêtée avant tout envoi (liste Numista incomplète ou illisible) : message lisible. */
class SyncBlocked(message: String) : Exception(message)

/** État Numista (g … unc) d'un état Obole (Condition). */
fun gradeOf(condition: String?): String? = when (condition?.trim()?.uppercase()) {
    "FDC" -> "unc"
    "SUP" -> "xf"
    "TTB" -> "vf"
    "TB" -> "f"
    "B" -> "vg"
    else -> null
}

/**
 * Millésime Numista d'une pièce du catalogue : celui de l'atelier de l'exemplaire si le catalogue le porte, sinon
 * celui de la pièce si elle n'a pas d'ateliers ; sinon (commémo, ou lettre absente ou inconnue du catalogue) choisi
 * parmi les millésimes Numista de la fiche ([issues], lus depuis le téléphone) par [pickIssue].
 */
fun issueOf(row: SyncRow, issues: List<NumistaIssue>?): Long? {
    row.mintIssue?.let { return it }
    if (!needsIssues(row)) return row.coinIssue
    return pickIssue(issues.orEmpty(), row.coinYear ?: row.year ?: return null, row.mintMark)
}

/**
 * Objet dont le millésime se choisit dans les millésimes Numista de sa fiche (voir [issueOf]) : pièce du catalogue
 * euro (commémo, ou pièce à ateliers dont la lettre n'est pas au catalogue), ou objet des onglets Pièces et Billets
 * avec un N# et une année.
 */
fun needsIssues(row: SyncRow): Boolean = when {
    row.coinKey != null -> row.mintIssue == null && (row.coinKind == CoinEntity.KIND_COMMEMORATIVE || row.hasMints)
    row.typeKey != null -> false
    else -> row.numistaId != null && row.year != null
}

/** Fiche Numista dont il faut lire les millésimes pour [row] (voir [needsIssues]). */
fun issuesType(row: SyncRow): Long? = if (!needsIssues(row)) null else row.coinType ?: row.linkType ?: row.numistaId.takeIf { row.coinKey == null }

/**
 * Frappe hors circulation d'après son commentaire Numista (BU, BE, coffret ou set, coincard, blister, plaquette) :
 * même règle que le catalogue PC (`SET_COMMENT` et `PART_IN_SETS` de backend/app/catalog.py), à garder alignées.
 */
internal fun isSpecialIssue(comment: String?): Boolean =
    comment != null && SPECIAL_ISSUE.containsMatchIn(comment) && !PART_IN_SETS.containsMatchIn(comment)

private val SPECIAL_ISSUE = Regex(
    """belle .preuve|brillant universel|\bbu\b|\bbe\b|proof|fleur de coin|\bfdc\b|\bsets?\b|coffret|coincard|blister|plaquette""",
    RegexOption.IGNORE_CASE,
)

/** « Dont 10 000 en set FDC », « … séries hors coffrets » : une partie seulement en coffret, le reste circule. */
private val PART_IN_SETS = Regex("""^\s*dont\b|hors coffrets?""", RegexOption.IGNORE_CASE)

/**
 * Millésime de l'année [year] (et de la lettre [mark] si connue). S'il en reste plusieurs : on écarte les frappes
 * hors circulation, puis, sans lettre, on garde celui sans lettre (2 € GR 2002 : Athènes plutôt que « S » dans
 * l'étoile). Null si le choix reste ambigu (DE sans lettre : A, D, F, G, J).
 */
fun pickIssue(issues: List<NumistaIssue>, year: Int, mark: String?): Long? {
    val letter = mark?.trim()?.takeIf { it.isNotEmpty() }
    var candidates = issues.filter { (it.gregorianYear ?: it.year) == year }
    if (letter != null) candidates = candidates.filter { it.mintLetter?.trim().equals(letter, ignoreCase = true) }
    fun narrow(keep: (NumistaIssue) -> Boolean) {
        if (candidates.size > 1) candidates.filter(keep).takeIf { it.isNotEmpty() }?.let { candidates = it }
    }
    narrow { !isSpecialIssue(it.comment) }
    if (letter == null) narrow { it.mintLetter.isNullOrBlank() }
    return candidates.singleOrNull()?.id
}

fun labelOf(row: SyncRow): String = when {
    row.coinKey != null -> listOfNotNull(
        row.coinCountry, row.coinYear?.toString(), row.coinCents?.let(::centsLabel), row.coinTitle, row.mintMark,
    ).joinToString(" ")
    row.typeKey != null -> listOfNotNull(row.typeCountry, row.typeCents?.let(::centsLabel), "(sans année)").joinToString(" ")
    else -> row.numistaTitle?.let { title -> listOfNotNull(title, row.year?.toString()).joinToString(" ") } ?: listOfNotNull(row.country, row.denomination, row.year?.toString()).joinToString(" ").ifEmpty { "Objet ${row.id}" }
}

/** Un objet de ma collection → exemplaires reliés à Numista, ou raison de ne pas pouvoir les envoyer. */
fun resolve(row: SyncRow, issues: Map<Long, List<NumistaIssue>>): Resolved {
    val label = labelOf(row)
    val grade = gradeOf(row.condition ?: row.noteCondition)
    return when {
        row.coinKey != null -> {
            val type = row.coinType ?: row.linkType
            if (type == null) Unlinked(label, row.quantity, row.coinKey, UnlinkedReason.NO_TYPE, row.coinTitle)
            else issueOf(row, issues[type]).let { OwnedPiece(type, it, row.quantity, grade, label, unknownIssue = it == null) }
        }
        row.typeKey != null -> {
            val types = row.typeNumista.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
            types.singleOrNull()?.let { OwnedPiece(it, null, row.quantity, grade, label) }
                ?: Unlinked(label, row.quantity, null, if (types.isEmpty()) UnlinkedReason.NO_TYPE else UnlinkedReason.SEVERAL_TYPES)
        }
        row.numistaId != null -> {
            // Année connue mais millésime introuvable (plusieurs ateliers…) : envoyé sans millésime, signalé
            val issue = if (needsIssues(row)) issueOf(row, issues[row.numistaId]) else null
            OwnedPiece(row.numistaId, issue, row.quantity, grade, label, unknownIssue = row.year != null && issue == null)
        }
        else -> Unlinked(label, row.quantity, null, UnlinkedReason.NO_NUMISTA_ID)
    }
}

/**
 * Ajout seulement : par fiche et millésime, n'envoie que les exemplaires en plus de ceux déjà sur Numista ; ne
 * retire ni ne modifie jamais rien. Relancer après un envoi complet ne donne plus aucune ligne.
 *
 * Rapprochements, sur ce qui reste de la même fiche après les millésimes identiques (pour ne jamais créer de doublon) :
 * - un exemplaire Numista sans millésime couvre un exemplaire Obole qui en a un (année ou atelier ajouté après
 *   l'envoi) : compté comme déjà sur Numista, millésime à compléter là-bas ([PushPlan.yearsToFill]) ;
 * - un exemplaire Numista avec millésime couvre un exemplaire Obole sans année (Numista est plus précis). Pas un
 *   exemplaire dont seul l'atelier est inconnu ([OwnedPiece.unknownIssue]) : son année peut différer.
 */
fun planPush(owned: List<OwnedPiece>, remote: List<CollectedItem>, unlinked: List<Unlinked> = emptyList()): PushPlan {
    // Restes Numista par fiche et millésime, consommés au fil des rapprochements
    val remoteLeft = remote.groupBy { it.typeId to it.issueId }.mapValues { (_, items) -> items.sumOf { it.quantity } }.toMutableMap()
    fun take(key: Pair<Long, Long?>, wanted: Int): Int =
        minOf(wanted, remoteLeft[key] ?: 0).also { if (it > 0) remoteLeft[key] = remoteLeft.getValue(key) - it }

    var already = 0
    val toSend = mutableListOf<OwnedPiece>()
    val toFill = mutableListOf<OwnedPiece>()
    for ((typeId, ofType) in owned.groupBy { it.typeId }) {
        // Un exemplaire par entrée, dans l'ordre des objets : ceux déjà sur Numista sont les premiers
        val left = ofType.groupBy { it.issueId }.flatMap { (issueId, pieces) ->
            pieces.flatMap { piece -> List(piece.quantity) { piece } }.drop(take(typeId to issueId, pieces.sumOf { it.quantity }))
        }
        already += ofType.sumOf { it.quantity } - left.size
        val (withIssue, withoutIssue) = left.partition { it.issueId != null }
        val filled = take(typeId to null, withIssue.size)
        toFill += withIssue.take(filled)
        toSend += withIssue.drop(filled)
        val noYear = withoutIssue.filter { !it.unknownIssue }
        var coveredNoYear = 0
        remoteLeft.keys.filter { it.first == typeId && it.second != null }.sortedBy { it.second }.forEach { key ->
            coveredNoYear += take(key, noYear.size - coveredNoYear)
        }
        already += filled + coveredNoYear
        toSend += withoutIssue.filter { it.unknownIssue } + noYear.drop(coveredNoYear)
    }
    val lines = toSend.groupBy { Triple(it.typeId, it.issueId, it.grade) }.map { (key, rest) ->
        PushLine(key.first, key.second, key.third, rest.size, rest.map { it.label }, rest.any { it.unknownIssue })
    }
    val fills = toFill.groupBy { it.typeId to it.issueId!! }.map { (key, pieces) ->
        YearToFill(key.first, key.second, pieces.size, pieces.map { it.label })
    }
    return PushPlan(
        lines.sortedBy { it.label.lowercase() },
        already,
        remoteLeft.values.sum(),
        unlinked,
        yearsToFill = fills.sortedBy { it.label.lowercase() },
    )
}

/**
 * Synchro Obole → Numista (A7), ajout seulement. [prepare] lit ce qui manque (millésimes des fiches dont il faut
 * choisir le millésime, une seule fois, puis ma collection Numista) et calcule les envois ; [send] fait un ajout. Aucune requête sans
 * action de ma part.
 */
class NumistaSync(
    db: OboleDatabase,
    private val client: NumistaClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.numistaDao()

    /** Requêtes que coûtera [prepare], au plus : millésimes pas encore lus, jeton, ma collection. */
    suspend fun prepareCost(): Int = missingIssues(issueTypes(dao.syncRows())).size + COLLECTION_REQUESTS

    private fun issueTypes(rows: List<SyncRow>): List<Long> = rows.mapNotNull(::issuesType).distinct()

    private suspend fun missingIssues(types: List<Long>): List<Long> = types - dao.issuesRead(types).toSet()

    /** [onProgress] (fait, total) pendant la lecture des millésimes. */
    suspend fun prepare(onProgress: (Int, Int) -> Unit = { _, _ -> }): PushPlan {
        var requests = 0
        val rows = dao.syncRows()
        val issueTypes = issueTypes(rows)
        val missing = missingIssues(issueTypes)
        missing.forEachIndexed { index, typeId ->
            onProgress(index, missing.size)
            val json = try {
                client.issuesJson(typeId)
            } catch (e: NumistaException.Http) {
                // Fiche disparue (404) : envoyée sans millésime. Autre erreur (5xx…) : rien en cache, on réessaiera
                if (e.code != 404) throw e
                "[]"
            }
            requests++
            dao.putIssues(NumistaIssuesEntity(typeId, json, now()))
        }
        val issues = dao.issues(issueTypes).associate { it.typeId to NumistaClient.parseIssues(it.json) }

        val resolved = rows.map { resolve(it, issues) }
        val remote = client.collectedItems()
        requests += COLLECTION_REQUESTS
        if (remote.unreadable > 0) {
            throw SyncBlocked("${remote.unreadable} objet(s) de ta collection Numista illisible(s) : envoi bloqué pour ne pas créer de doublons.")
        }
        val received = remote.items.size
        val receivedPieces = remote.items.sumOf { it.quantity }
        if (remote.declaredCount != null && remote.declaredCount != received && remote.declaredCount != receivedPieces) {
            throw SyncBlocked("Numista annonce ${remote.declaredCount} objets mais en a renvoyé $received : envoi bloqué pour ne pas créer de doublons.")
        }
        return planPush(resolved.filterIsInstance<OwnedPiece>(), remote.items, resolved.filterIsInstance<Unlinked>())
            .copy(requestsUsed = requests)
    }

    suspend fun send(line: PushLine) = client.addCollectedItem(NewCollectedItem(line.typeId, line.issueId, line.quantity, line.grade))

    /** Relie une pièce du catalogue sans fiche à la fiche Numista choisie. */
    suspend fun link(coinKey: String, typeId: Long, title: String?) = dao.upsertLink(NumistaLinkEntity(coinKey, typeId, title, now()))

    private companion object {
        const val COLLECTION_REQUESTS = 2 // jeton (au plus) + lecture de ma collection
    }
}
