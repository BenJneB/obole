package fr.obole.app.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.obole.app.R
import fr.obole.app.data.stats.WorldMap
import fr.obole.app.data.stats.colorLevel
import fr.obole.app.data.stats.levelRanges

/** Rampe dorée de la carte, du moins au plus fourni (validée : un seul ton, clarté croissante, lisible sur le fond). */
private val MapRamp = listOf(Color(0xFF6E5A1C), Color(0xFF9A7D25), Color(0xFFC9A332), Color(0xFFF0D27A))

/** Pays sans exemplaire : gris neutre, distinct de la rampe. */
private val NoData = Color(0xFF333333)

private const val MAX_ZOOM = 10f

/** Cadrages proposés : la carte entière, ou l'Europe (cadrée sur des pays de ses extrémités). */
private enum class MapRegion(val label: Int, val codes: List<String>) {
    World(R.string.stats_map_world, emptyList()),
    // Sans Islande ni Norvège (Svalbard) : avec Miller, le Grand Nord étiré décentrait l'Europe
    Europe(R.string.stats_map_europe, listOf("PT", "IE", "FI", "CY", "GR", "EE")),
}

/**
 * Carte du monde : pays teintés selon le nombre d'exemplaires ([counts], par code pays ; échelle logarithmique),
 * micro-États en points. Deux doigts : zoom ; un doigt une fois zoomé : déplacement (sinon la page défile) ;
 * double toucher : zoom ou retour à la carte entière ; toucher un pays : son nombre d'exemplaires.
 */
@Composable
fun WorldMapView(
    map: WorldMap,
    counts: Map<String, Int>,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    onFullscreen: () -> Unit = {},
) {
    val paths = remember(map) {
        map.countries.associate { country ->
            country.code to Path().apply {
                fillType = PathFillType.EvenOdd
                country.rings.forEach { ring ->
                    moveTo(ring[0], ring[1])
                    for (i in 2 until ring.size step 2) lineTo(ring[i], ring[i + 1])
                    close()
                }
            }
        }
    }
    val max = counts.values.maxOrNull() ?: 0
    // Couleur de chaque pays : calculée une fois par jeu de données, pas à chaque image d'un zoom
    val fills = remember(map, counts) {
        map.countries.associate { country -> country.code to colorLevel(counts[country.code] ?: 0, max, MapRamp.size).let { if (it < 0) NoData else MapRamp[it] } }
    }
    val dots = remember(map, counts) { counts.keys.filter { map.country(it)?.dot != null } }
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val surface = MaterialTheme.colorScheme.background
    val density = LocalDensity.current
    val dotRadius = with(density) { 3.dp.toPx() }
    var canvasWidth by remember { mutableFloatStateOf(0f) }
    var region by rememberSaveable { mutableStateOf(MapRegion.World) }

    /** Cadre la carte sur [target] (pays de référence de la région), ou la carte entière. */
    fun show(target: MapRegion) {
        region = target
        val box = map.bounds(target.codes)
        if (box == null || canvasWidth <= 0f) {
            zoom = 1f
            offset = Offset.Zero
            return
        }
        val base = canvasWidth / map.width
        val canvasHeight = canvasWidth * map.height / map.width
        // 6 % de marge autour de la région
        val newZoom = (minOf(map.width / (box[2] - box[0]), map.height / (box[3] - box[1])) * 0.94f).coerceIn(1f, MAX_ZOOM)
        val scale = base * newZoom
        val center = Offset((box[0] + box[2]) / 2 * scale, (box[1] + box[3]) / 2 * scale)
        zoom = newZoom
        offset = clampOffset(Offset(canvasWidth / 2, canvasHeight / 2) - center, newZoom, canvasWidth, canvasHeight)
    }

    val ring = with(density) { 2.dp.toPx() }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val country = selected?.let { map.country(it) }
        val info = if (country != null) {
            val count = counts[country.code] ?: 0
            pluralStringResource(R.plurals.stats_map_country, count, country.name, count)
        } else {
            stringResource(R.string.stats_map_hint)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MapRegion.entries.forEach { target ->
                FilterChip(
                    selected = region == target,
                    onClick = { show(target) },
                    label = { Text(stringResource(target.label)) },
                )
            }
            AssistChip(
                onClick = onFullscreen,
                label = { Text(stringResource(if (fullscreen) R.string.stats_map_close else R.string.stats_map_fullscreen)) },
            )
            // Plein écran (paysage) : la ligne d'info rejoint les boutons pour laisser la hauteur à la carte
            if (fullscreen) Text(info, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        // Normal (portrait) : toute la largeur. Plein écran (paysage) : toute la hauteur restante.
        val frame = if (fullscreen) {
            Modifier.weight(1f).aspectRatio(map.width / map.height, matchHeightConstraintsFirst = true)
        } else {
            Modifier.fillMaxWidth().aspectRatio(map.width / map.height)
        }
        Box(
            frame.align(Alignment.CenterHorizontally).clipToBounds()
                .background(surface, RoundedCornerShape(8.dp)),
        ) {
            Canvas(
                Modifier.fillMaxSize()
                    .onSizeChanged { canvasWidth = it.width.toFloat() }
                    .pointerInput(map) {
                        // Zoom à deux doigts, déplacement à un doigt seulement une fois zoomé : la page reste défilable
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val fingers = event.changes.count { it.pressed }
                                // Doigt levé : plus de centre (Offset.Unspecified), rien à déplacer
                                val centroid = event.calculateCentroid()
                                if ((fingers >= 2 || zoom > 1f) && fingers > 0 && centroid.isSpecified) {
                                    val newZoom = (zoom * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                                    val pan = event.calculatePan()
                                    offset = clampOffset(
                                        (offset - centroid) * (newZoom / zoom) + centroid + pan,
                                        newZoom, size.width.toFloat(), size.height.toFloat(),
                                    )
                                    zoom = newZoom
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .pointerInput(map, dots) {
                        detectTapGestures(
                            onDoubleTap = { at ->
                                if (zoom > 1f) {
                                    zoom = 1f
                                    offset = Offset.Zero
                                    region = MapRegion.World
                                } else {
                                    zoom = 3f
                                    offset = clampOffset(at - at * 3f, 3f, size.width.toFloat(), size.height.toFloat())
                                }
                            },
                            onTap = { at ->
                                val scale = size.width / map.width * zoom
                                val x = (at.x - offset.x) / scale
                                val y = (at.y - offset.y) / scale
                                selected = map.countryAt(x, y, dots, dotRadius * 3 / scale)?.code
                            },
                        )
                    },
            ) {
                val scale = size.width / map.width * zoom
                withTransform({
                    translate(offset.x, offset.y)
                    scale(scale, scale, pivot = Offset.Zero)
                }) {
                    // Écart couleur du fond entre pays voisins (pas de trait de contour)
                    val gap = Stroke(width = 1f / scale)
                    map.countries.forEach { country ->
                        val path = paths.getValue(country.code)
                        drawPath(path, fills.getValue(country.code))
                        drawPath(path, surface, style = gap)
                        if (country.code == selected) {
                            drawPath(path, Color.White, style = Stroke(width = 2.5f / scale))
                        }
                    }
                }
                dots.forEach { code ->
                    val dot = map.country(code)?.dot ?: return@forEach
                    val center = Offset(dot.x * scale + offset.x, dot.y * scale + offset.y)
                    val level = colorLevel(counts[code] ?: 0, max, MapRamp.size)
                    drawCircle(surface, dotRadius + ring, center)
                    drawCircle(if (code == selected) Color.White else MapRamp[level.coerceAtLeast(0)], dotRadius, center)
                }
            }
        }
        if (!fullscreen) Text(info, style = MaterialTheme.typography.bodyMedium)
        MapLegend(max)
    }
}

/** Décalage gardant la carte zoomée dans le cadre. */
private fun clampOffset(offset: Offset, zoom: Float, width: Float, height: Float) =
    Offset(offset.x.coerceIn(width * (1 - zoom), 0f), offset.y.coerceIn(height * (1 - zoom), 0f))

@Composable
private fun MapLegend(max: Int) {
    if (max <= 0) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        levelRanges(max, MapRamp.size).forEachIndexed { level, range ->
            if (range.isEmpty()) return@forEachIndexed
            Swatch(MapRamp[level], if (range.first == range.last) "${range.first}" else "${range.first}–${range.last}")
        }
        Swatch(NoData, "0")
    }
}

@Composable
internal fun Swatch(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
