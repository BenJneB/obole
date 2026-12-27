package fr.obole.app.data.stats

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer

/**
 * Carte du monde de l'écran Stats (asset [ASSET], construit sur le PC par scripts/build_world_map.py) : pays projetés
 * (Miller) sur une grille de [width] × [height] unités, et ce qu'il faut pour placer un objet sur un pays.
 */
class WorldMap(
    val width: Float,
    val height: Float,
    val countries: List<MapCountry>,
    /** Code émetteur Numista → code pays (RFA → DE, URSS → RU…). */
    private val issuers: Map<String, String>,
    /** Nom de pays normalisé ([normalizeName]) → code pays. */
    private val names: Map<String, String>,
) {
    private val byCode = countries.associateBy { it.code }

    fun country(code: String): MapCountry? = byCode[code]

    /**
     * Pays d'un objet : code pays du catalogue euro, sinon émetteur Numista, sinon nom de pays saisi. Null si
     * aucun ne correspond à un pays de la carte.
     */
    fun countryOf(euroCountry: String?, issuerCode: String?, countryName: String?): String? =
        euroCountry?.takeIf { it in byCode }
            ?: issuerCode?.let { issuers[it] }
            ?: countryName?.let { names[normalizeName(it)] }

    /**
     * Pays au point (x, y) de la grille : d'abord un pays dessiné en point (micro-État, parmi [dots], ceux affichés)
     * à moins de [dotRadius] unités, car il est posé sur son voisin (Vatican dans l'Italie) ; sinon le pays dont
     * le contour contient le point.
     */
    fun countryAt(x: Float, y: Float, dots: Collection<String> = emptyList(), dotRadius: Float = 0f): MapCountry? =
        dots.mapNotNull { code -> byCode[code]?.let { c -> c.dot?.let { c to distance(it, x, y) } } }
            .filter { it.second <= dotRadius }
            .minByOrNull { it.second }?.first
            ?: countries.firstOrNull { it.contains(x, y) }

    /** Emprise (minX, minY, maxX, maxY) des pays [codes] ; null si aucun n'est sur la carte. */
    fun bounds(codes: List<String>): FloatArray? {
        val boxes = codes.mapNotNull { byCode[it]?.bounds?.takeIf { b -> b[0] <= b[2] } }
        if (boxes.isEmpty()) return null
        return floatArrayOf(boxes.minOf { it[0] }, boxes.minOf { it[1] }, boxes.maxOf { it[2] }, boxes.maxOf { it[3] })
    }

    companion object {
        const val ASSET = "world_map.json"
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): WorldMap {
            val raw = json.decodeFromString(WorldMapJson.serializer(), text)
            val countries = raw.countries.map { c ->
                MapCountry(
                    code = c.code,
                    name = c.name,
                    rings = c.rings.map { ring -> FloatArray(ring.size) { ring[it].toFloat() } },
                    dot = c.dot?.takeIf { it.size == 2 }?.let { Point(it[0].toFloat(), it[1].toFloat()) },
                )
            }
            return WorldMap(raw.width.toFloat(), raw.height.toFloat(), countries, raw.issuers, raw.names)
        }

        private fun distance(p: Point, x: Float, y: Float) = kotlin.math.hypot(p.x - x, p.y - y)
    }
}

data class Point(val x: Float, val y: Float)

/**
 * Un pays : contours (anneaux x, y à plat ; trous compris, règle pair-impair) et, s'il est trop petit pour être
 * vu (Vatican, Monaco…), [dot] : son centre, dessiné en point.
 */
class MapCountry(val code: String, val name: String, val rings: List<FloatArray>, val dot: Point?) {
    /** Emprise (minX, minY, maxX, maxY) des contours. */
    val bounds: FloatArray = run {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        rings.forEach { ring ->
            for (i in ring.indices step 2) {
                minX = minOf(minX, ring[i]); maxX = maxOf(maxX, ring[i])
                minY = minOf(minY, ring[i + 1]); maxY = maxOf(maxY, ring[i + 1])
            }
        }
        floatArrayOf(minX, minY, maxX, maxY)
    }

    /** Point dans le pays (règle pair-impair sur tous les anneaux). */
    fun contains(x: Float, y: Float): Boolean {
        if (rings.isEmpty() || x < bounds[0] || x > bounds[2] || y < bounds[1] || y > bounds[3]) return false
        var inside = false
        rings.forEach { ring ->
            val n = ring.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = ring[2 * i]; val yi = ring[2 * i + 1]
                val xj = ring[2 * j]; val yj = ring[2 * j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
        }
        return inside
    }
}

private val MARKS = Regex("\\p{M}+")

/** Même normalisation que le script PC : minuscules, sans accents, apostrophe droite. */
fun normalizeName(name: String): String =
    Normalizer.normalize(name.lowercase(), Normalizer.Form.NFKD)
        .replace(MARKS, "")
        .replace('’', '\'')
        .trim()

@Serializable
private class WorldMapJson(
    val width: Int,
    val height: Int,
    val countries: List<CountryJson>,
    val issuers: Map<String, String> = emptyMap(),
    val names: Map<String, String> = emptyMap(),
)

@Serializable
private class CountryJson(val code: String, val name: String, val rings: List<IntArray>, val dot: IntArray? = null)
