package fr.obole.app.data.eurik

import fr.obole.app.data.EURO_DENOMINATIONS
import java.text.Normalizer

/** « Saint-Marin », « SAINT MARIN » -> « saint marin » : minuscules, sans accents ni tirets (comme euro.py). */
fun normalize(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "")
        .lowercase().replace('-', ' ').split(SPACES).filter { it.isNotEmpty() }.joinToString(" ")

private val MARKS = Regex("\\p{M}+")
private val SPACES = Regex("\\s+")

/** Ligne de RegCoins : une série d'un pays sur une période ; quantités possédées par valeur (centimes). */
data class RegularRow(
    val line: Int,
    val country: String,
    val yearFrom: Int,
    val yearTo: Int,
    val label: String,
    /** Valeur absente = pas de pièce de cette valeur dans la série. */
    val quantities: Map<Int, Int>,
)

/** Ligne de CommCoins : une 2 € commémorative (ou une variété). */
data class CommemorativeRow(
    val line: Int,
    val year: Int,
    val country: String,
    val series: String,
    val title: String,
    val quantity: Int,
)

data class SkippedRow(val file: String, val line: Int, val reason: String)

/** Contenu d'un export Eurik : l'un des deux fichiers, reconnu à ses colonnes. */
sealed interface EurikFile {
    val name: String
    val skipped: List<SkippedRow>

    data class Regular(override val name: String, val rows: List<RegularRow>, override val skipped: List<SkippedRow>) :
        EurikFile

    data class Commemorative(
        override val name: String,
        val rows: List<CommemorativeRow>,
        override val skipped: List<SkippedRow>,
    ) : EurikFile
}

class EurikException(message: String) : Exception(message)

/**
 * Lecture des exports Excel d'Eurik (même logique que backend/app/eurik.py) : colonnes retrouvées par leur
 * en-tête, lignes inexploitables mises à part avec leur raison. `countryCode` : nom Eurik -> code ISO, ou null.
 */
class EurikParser(private val countryCode: (String) -> String?) {

    fun parse(name: String, bytes: ByteArray): EurikFile {
        val sheet = try {
            XlsReader.readFirstSheet(bytes)
        } catch (e: XlsException) {
            throw EurikException("$name : ${e.message}")
        }
        val headers = sheet.firstOrNull().orEmpty().mapIndexed { index, cell -> normalize(text(cell)) to index }.toMap()
        return when {
            REGULAR_COLUMNS.all { normalize(it) in headers } -> regular(name, sheet, headers)
            COMMEMORATIVE_COLUMNS.all { normalize(it) in headers } -> commemorative(name, sheet, headers)
            else -> throw EurikException("$name : ni monnaie courante ni commémoratives ; est-ce bien un export Eurik ?")
        }
    }

    private fun regular(name: String, sheet: List<List<Any?>>, headers: Map<String, Int>): EurikFile.Regular {
        val col = { header: String -> headers.getValue(normalize(header)) }
        val rows = mutableListOf<RegularRow>()
        val skipped = mutableListOf<SkippedRow>()
        sheet.drop(1).forEachIndexed { index, cells ->
            val line = index + 2
            val cell = { header: String -> cells.getOrNull(col(header)) }
            val countryName = text(cell("Pays"))
            if (countryName.isEmpty() && cells.all { text(it).isEmpty() }) return@forEachIndexed
            val country = countryCode(countryName)
            val years = years(cell("Années"))
            when {
                country == null -> skipped += SkippedRow(name, line, "pays inconnu « $countryName »")
                years == null -> skipped += SkippedRow(name, line, "années illisibles « ${text(cell("Années"))} »")
                else -> rows += RegularRow(
                    line, country, years.first, years.second, text(cell("Série")),
                    DENOMINATIONS.mapNotNull { (cents, header) -> int(cell(header))?.let { cents to it } }.toMap(),
                )
            }
        }
        return EurikFile.Regular(name, rows, skipped)
    }

    private fun commemorative(name: String, sheet: List<List<Any?>>, headers: Map<String, Int>): EurikFile.Commemorative {
        val col = { header: String -> headers.getValue(normalize(header)) }
        val rows = mutableListOf<CommemorativeRow>()
        val skipped = mutableListOf<SkippedRow>()
        sheet.drop(1).forEachIndexed { index, cells ->
            val line = index + 2
            val cell = { header: String -> cells.getOrNull(col(header)) }
            val countryName = text(cell("Pays"))
            val country = countryCode(countryName)
            val year = int(cell("Année"))
            val title = text(cell("Titre"))
            when {
                country == null -> skipped += SkippedRow(name, line, "pays inconnu « $countryName »")
                year == null || title.isEmpty() || title == "?" ->
                    skipped += SkippedRow(name, line, "ligne sans année ou sans titre")
                else -> rows += CommemorativeRow(line, year, country, text(cell("Série")), title, int(cell("Quantité")) ?: 0)
            }
        }
        return EurikFile.Commemorative(name, rows, skipped)
    }

    companion object {
        /** En-têtes des colonnes de valeurs de RegCoins, avec leur valeur en centimes. */
        val DENOMINATIONS = EURO_DENOMINATIONS.zip(
            listOf("2 euro", "1 euro", "50 cent", "20 cent", "10 cent", "5 cent", "2 cent", "1 cent"),
        )
        val REGULAR_COLUMNS = listOf("Pays", "Années", "Série") + DENOMINATIONS.map { it.second }
        val COMMEMORATIVE_COLUMNS = listOf("Année", "Pays", "Série", "Titre", "Quantité")

        private fun text(cell: Any?): String = when (cell) {
            null -> ""
            is Double -> if (cell % 1.0 == 0.0) cell.toLong().toString() else cell.toString()
            else -> cell.toString().trim()
        }

        /** Nombre entier d'une cellule (Excel donne des réels : 2008.0) ; null si vide ou non numérique. */
        private fun int(cell: Any?): Int? = when (cell) {
            is Double -> cell.takeIf { it % 1.0 == 0.0 }?.toInt()
            is String -> cell.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toInt()
            else -> null
        }

        private val YEAR_RANGE = Regex("""\s*(\d{4})\s*-\s*(\d{4})\s*""")

        /** « 2002-2026 » -> 2002..2026 ; 2008.0 ou « 2008 » -> 2008..2008. */
        private fun years(cell: Any?): Pair<Int, Int>? {
            int(cell)?.let { return it to it }
            val match = YEAR_RANGE.matchEntire(text(cell)) ?: return null
            val (from, to) = match.destructured
            return (from.toInt() to to.toInt()).takeIf { it.first <= it.second }
        }
    }
}
