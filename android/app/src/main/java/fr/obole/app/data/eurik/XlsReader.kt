package fr.obole.app.data.eurik

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Fichier Excel illisible ou d'un format non pris en charge. */
class XlsException(message: String) : Exception(message)

/**
 * Lecteur minimal des fichiers Excel 97-2003 (.xls), écrit pour les exports Eurik : première feuille, valeurs
 * des cellules seulement (texte ou nombre). Évite Apache POI (plusieurs Mo dans l'APK).
 *
 * Deux couches :
 * - le conteneur OLE2 (« Compound File Binary ») : un mini système de fichiers, dont on extrait le flux
 *   « Workbook » ;
 * - le classeur BIFF8 : une suite d'enregistrements ; on lit la table des textes partagés (SST, prolongée par des
 *   CONTINUE), puis les cellules de la première feuille (LABELSST, LABEL, NUMBER, RK, MULRK).
 * Non pris en charge (absents des exports Eurik) : formules, dates typées, fichiers chiffrés, BIFF5 et antérieurs.
 */
object XlsReader {

    /** Cellules de la première feuille : lignes × colonnes, chaque valeur étant un String, un Double ou null. */
    fun readFirstSheet(bytes: ByteArray): List<List<Any?>> = Biff8(Cfb(bytes).stream("Workbook")).firstSheet()

    // --- conteneur OLE2 -------------------------------------------------------------------------------------

    private class Cfb(private val data: ByteArray) {
        private val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        private val sectorSize: Int
        private val miniSectorSize: Int
        private val miniCutoff: Int
        private val fat: IntArray
        private val entries: List<Entry>

        private class Entry(val name: String, val type: Int, val start: Int, val size: Long)

        init {
            if (data.size < 512 || !SIGNATURE.indices.all { data[it] == SIGNATURE[it] }) {
                throw XlsException("pas un fichier Excel 97-2003 (.xls)")
            }
            sectorSize = 1 shl buf.getShort(0x1E).toInt()
            miniSectorSize = 1 shl buf.getShort(0x20).toInt()
            miniCutoff = buf.getInt(0x38)
            fat = readFat()
            entries = readDirectory(buf.getInt(0x30))
        }

        fun stream(name: String): ByteArray {
            val entry = entries.firstOrNull { it.type == STREAM && it.name.equals(name, ignoreCase = true) }
                ?: throw XlsException(
                    if (entries.any { it.name.equals("Book", ignoreCase = true) }) "format Excel 5/95 non pris en charge"
                    else "classeur introuvable dans le fichier",
                )
            if (entry.size < miniCutoff) return miniStream(entry)
            return concat(chain(entry.start, fat).map { sector(it) }, entry.size)
        }

        private fun sector(id: Int): ByteArray {
            val offset = (id + 1).toLong() * sectorSize
            if (id < 0 || offset + sectorSize > data.size) throw XlsException("fichier tronqué ou abîmé")
            return data.copyOfRange(offset.toInt(), offset.toInt() + sectorSize)
        }

        private fun ints(bytes: ByteArray): IntArray {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return IntArray(bytes.size / 4) { b.getInt(it * 4) }
        }

        /** Table d'allocation : liste des secteurs FAT donnée par le DIFAT (109 dans l'en-tête, puis chaîné). */
        private fun readFat(): IntArray {
            val count = buf.getInt(0x2C)
            val fatSectors = ArrayList<Int>(count)
            for (i in 0 until minOf(count, HEADER_DIFAT)) fatSectors += buf.getInt(0x4C + 4 * i)
            var difat = buf.getInt(0x44)
            var guard = 0
            while (fatSectors.size < count && difat >= 0) {
                val entries = ints(sector(difat))
                for (i in 0 until entries.size - 1) if (fatSectors.size < count) fatSectors += entries[i]
                difat = entries.last()
                if (++guard > data.size / sectorSize) throw XlsException("table d'allocation en boucle")
            }
            return fatSectors.flatMap { ints(sector(it)).asList() }.toIntArray()
        }

        private fun chain(start: Int, table: IntArray): List<Int> {
            val ids = ArrayList<Int>()
            var id = start
            while (id >= 0) {
                if (id >= table.size || ids.size > table.size) throw XlsException("chaîne de secteurs abîmée")
                ids += id
                id = table[id]
            }
            return ids
        }

        private fun readDirectory(start: Int): List<Entry> {
            val dir = concat(chain(start, fat).map { sector(it) }, null)
            val b = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN)
            return (0 until dir.size / DIR_ENTRY).map { i ->
                val base = i * DIR_ENTRY
                val nameBytes = (b.getShort(base + 0x40).toInt() - 2).coerceIn(0, 64)
                Entry(
                    name = String(dir, base, nameBytes, Charsets.UTF_16LE),
                    type = dir[base + 0x42].toInt(),
                    start = b.getInt(base + 0x74),
                    size = b.getInt(base + 0x78).toLong() and 0xFFFFFFFFL,
                )
            }
        }

        /** Petit flux (< 4 Ko) : rangé dans le « mini-flux » de l'entrée racine, par mini-secteurs de 64 octets. */
        private fun miniStream(entry: Entry): ByteArray {
            val root = entries.firstOrNull { it.type == ROOT } ?: throw XlsException("répertoire sans racine")
            val mini = concat(chain(root.start, fat).map { sector(it) }, root.size)
            val miniFatStart = buf.getInt(0x3C)
            val miniFat = if (miniFatStart < 0) IntArray(0) else ints(concat(chain(miniFatStart, fat).map { sector(it) }, null))
            val parts = chain(entry.start, miniFat).map { id ->
                val offset = id * miniSectorSize
                if (offset + miniSectorSize > mini.size) throw XlsException("mini-flux abîmé")
                mini.copyOfRange(offset, offset + miniSectorSize)
            }
            return concat(parts, entry.size)
        }

        private fun concat(parts: List<ByteArray>, size: Long?): ByteArray {
            val all = ByteArray(parts.sumOf { it.size })
            var pos = 0
            parts.forEach { it.copyInto(all, pos); pos += it.size }
            if (size == null) return all
            if (size > all.size) throw XlsException("flux plus court que annoncé")
            return all.copyOf(size.toInt())
        }

        companion object {
            val SIGNATURE = intArrayOf(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1).map { it.toByte() }
            const val HEADER_DIFAT = 109
            const val DIR_ENTRY = 128
            const val STREAM = 2
            const val ROOT = 5
        }
    }

    // --- classeur BIFF8 ---------------------------------------------------------------------------------------

    private class Record(val opcode: Int, val offset: Int, val data: ByteArray)

    private class Biff8(stream: ByteArray) {
        private val records: List<Record> = buildList {
            val b = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 0
            while (pos + 4 <= stream.size) {
                val opcode = b.getShort(pos).toInt() and 0xFFFF
                val length = b.getShort(pos + 2).toInt() and 0xFFFF
                if (pos + 4 + length > stream.size) break
                add(Record(opcode, pos, stream.copyOfRange(pos + 4, pos + 4 + length)))
                pos += 4 + length
            }
        }

        fun firstSheet(): List<List<Any?>> {
            val bof = records.firstOrNull() ?: throw XlsException("classeur vide")
            if (bof.opcode != BOF || le(bof.data).getShort(0).toInt() and 0xFFFF != BIFF8) {
                throw XlsException("format Excel antérieur à 97 non pris en charge")
            }
            val strings = sharedStrings()
            val sheetOffset = records.firstOrNull { it.opcode == BOUNDSHEET }?.let { le(it.data).getInt(0) }
                ?: throw XlsException("aucune feuille dans le classeur")
            val start = records.indexOfFirst { it.offset == sheetOffset && it.opcode == BOF }
            if (start < 0) throw XlsException("feuille introuvable")

            val cells = HashMap<Int, HashMap<Int, Any>>()
            fun put(row: Int, col: Int, value: Any) {
                cells.getOrPut(row) { HashMap() }[col] = value
            }
            for (record in records.subList(start + 1, records.size)) {
                val d = le(record.data)
                when (record.opcode) {
                    EOF -> break
                    LABELSST -> put(d.u16(0), d.u16(2), strings.getOrElse(d.getInt(6)) { throw XlsException("texte partagé manquant") })
                    LABEL -> put(d.u16(0), d.u16(2), StringCursor(listOf(record.data), 6).readXlString())
                    NUMBER -> put(d.u16(0), d.u16(2), d.getDouble(6))
                    RK -> put(d.u16(0), d.u16(2), rk(d.getInt(6)))
                    MULRK -> {
                        val row = d.u16(0)
                        val first = d.u16(2)
                        val count = (record.data.size - 6) / 6
                        for (i in 0 until count) put(row, first + i, rk(d.getInt(4 + 6 * i + 2)))
                    }
                }
            }
            val rows = (cells.keys.maxOrNull() ?: -1) + 1
            val cols = (cells.values.flatMap { it.keys }.maxOrNull() ?: -1) + 1
            return List(rows) { r -> List(cols) { c -> cells[r]?.get(c) } }
        }

        /** Table SST : un enregistrement suivi de CONTINUE, un texte pouvant être coupé entre deux. */
        private fun sharedStrings(): List<String> {
            val index = records.indexOfFirst { it.opcode == SST }
            if (index < 0) return emptyList()
            val parts = mutableListOf(records[index].data)
            var next = index + 1
            while (next < records.size && records[next].opcode == CONTINUE) parts += records[next++].data
            val cursor = StringCursor(parts, 0)
            cursor.skip(4)
            val unique = cursor.int()
            return List(unique) { cursor.readXlString() }
        }

        private fun rk(value: Int): Double {
            val number = if (value and 2 != 0) {
                (value shr 2).toDouble()
            } else {
                java.lang.Double.longBitsToDouble((value.toLong() and 0xFFFFFFFCL) shl 32)
            }
            return if (value and 1 != 0) number / 100 else number
        }

        companion object {
            const val BOF = 0x0809
            const val EOF = 0x000A
            const val BIFF8 = 0x0600
            const val BOUNDSHEET = 0x0085
            const val SST = 0x00FC
            const val CONTINUE = 0x003C
            const val LABELSST = 0x00FD
            const val LABEL = 0x0204
            const val NUMBER = 0x0203
            const val RK = 0x027E
            const val MULRK = 0x00BD

            fun le(bytes: ByteArray): ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun ByteBuffer.u16(index: Int) = getShort(index).toInt() and 0xFFFF
        }
    }

    /**
     * Lecture d'une suite de blocs (SST + CONTINUE) comme un seul flux. Exception du format : quand les caractères
     * d'un texte passent au bloc suivant, celui-ci commence par un octet d'options (1 ou 2 octets par caractère).
     */
    private class StringCursor(private val parts: List<ByteArray>, offset: Int) {
        private var part = 0
        private var pos = offset

        private fun available(): Int {
            while (part < parts.size && pos >= parts[part].size) {
                part++
                pos = 0
            }
            if (part >= parts.size) throw XlsException("table des textes tronquée")
            return parts[part].size - pos
        }

        fun byte(): Int {
            available()
            return parts[part][pos++].toInt() and 0xFF
        }

        fun u16(): Int = byte() or (byte() shl 8)
        fun int(): Int = u16() or (u16() shl 16)
        fun skip(count: Int) = repeat(count) { byte() }

        /** XLUnicodeRichExtendedString : longueur, options, [runs], [ext], caractères, [runs], [ext]. */
        fun readXlString(): String {
            val length = u16()
            val options = byte()
            val runs = if (options and 0x08 != 0) u16() else 0
            val ext = if (options and 0x04 != 0) int() else 0
            var wide = options and 0x01 != 0
            val text = StringBuilder(length)
            while (text.length < length) {
                if (pos >= parts[part].size) {
                    available()
                    wide = byte() and 0x01 != 0 // caractères poursuivis dans le bloc suivant
                }
                val room = available() / (if (wide) 2 else 1)
                val take = minOf(room, length - text.length)
                if (take == 0) throw XlsException("texte coupé de façon inattendue")
                repeat(take) { text.append((if (wide) u16() else byte()).toChar()) }
            }
            skip(4 * runs + ext)
            return text.toString()
        }
    }
}
