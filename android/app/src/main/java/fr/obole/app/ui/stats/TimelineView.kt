package fr.obole.app.ui.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import fr.obole.app.R
import fr.obole.app.data.stats.Spread
import fr.obole.app.data.stats.SpreadCategory

/** Couleur d'une catégorie, dans l'ordre d'empilement (validées sur le fond sombre, daltonisme compris). */
private val SpreadCategory.color: Color
    get() = when (this) {
        SpreadCategory.EuroRegular -> Color(0xFF338CED)
        SpreadCategory.EuroCommemorative -> Color(0xFFE76624)
        SpreadCategory.Coins -> Color(0xFF00A888)
        SpreadCategory.Banknotes -> Color(0xFFD28E05)
    }

/** Nom court : celui de la barre du bas. */
private val SpreadCategory.shortLabel: Int
    @StringRes get() = when (this) {
        SpreadCategory.EuroRegular -> R.string.tab_euro
        SpreadCategory.EuroCommemorative -> R.string.tab_commemo
        SpreadCategory.Coins -> R.string.tab_coins
        SpreadCategory.Banknotes -> R.string.tab_banknotes
    }

/** Nom complet : titre de l'onglet. */
private val SpreadCategory.label: Int
    @StringRes get() = when (this) {
        SpreadCategory.EuroRegular -> R.string.title_euro
        SpreadCategory.EuroCommemorative -> R.string.tab_commemo
        SpreadCategory.Coins -> R.string.title_coins
        SpreadCategory.Banknotes -> R.string.title_banknotes
    }

/**
 * Filtre de catégories de la carte et de la frise, cochables ensemble ; rien de coché = tout.
 * La pastille de couleur est celle de la catégorie dans la frise.
 */
@Composable
fun CategoryChips(selected: Set<SpreadCategory>, onChange: (Set<SpreadCategory>) -> Unit, modifier: Modifier = Modifier) {
    // Noms courts de la barre du bas, pour tenir sur une ligne (passe à la ligne si la police est très grande)
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SpreadCategory.entries.forEach { category ->
            val on = category in selected
            FilterChip(
                selected = on,
                onClick = { onChange(if (on) selected - category else selected + category) },
                label = { Text(stringResource(category.shortLabel), maxLines = 1) },
                leadingIcon = { Box(Modifier.size(10.dp).background(category.color, RoundedCornerShape(3.dp))) },
            )
        }
    }
}

/**
 * Frise des années de frappe : exemplaires par décennie, empilés par catégorie ; toucher une décennie montre ses
 * années, toucher une barre son détail.
 */
@Composable
fun TimelineView(spread: Spread, modifier: Modifier = Modifier) {
    var decade by rememberSaveable { mutableStateOf<Int?>(null) }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    // Recalculés seulement quand les données ou la décennie changent, pas à chaque toucher de colonne
    val bars: List<Pair<Int, Map<SpreadCategory, Int>>> = remember(spread, decade) {
        decade?.let { d -> spread.yearsOf(d).toList() } ?: spread.byDecade().let { decades ->
            decades.keys.takeIf { it.isNotEmpty() }?.let { keys -> (keys.min()..keys.max() step 10).map { it to decades[it].orEmpty() } }.orEmpty()
        }
    }
    val present = remember(spread) { SpreadCategory.entries.filter { c -> spread.byYear.values.any { (it[c] ?: 0) > 0 } } }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (decade != null) {
            TextButton(onClick = { decade = null; selected = null }) { Text(stringResource(R.string.stats_timeline_back)) }
        }
        if (bars.isEmpty()) {
            Text(stringResource(R.string.stats_timeline_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Bars(bars, selected, yearly = decade != null, onTap = { key ->
                if (decade == null && selected == key) {
                    decade = key
                    selected = null
                } else {
                    selected = key
                }
            })
            val detail = selected?.let { key -> bars.firstOrNull { it.first == key } }
            if (detail != null) {
                val (key, counts) = detail
                val total = counts.values.sum()
                val label = if (decade == null) stringResource(R.string.stats_decade, key) else key.toString()
                Text(pluralStringResource(R.plurals.stats_bar_total, total, label, total), style = MaterialTheme.typography.bodyMedium)
                counts.entries.filter { it.value > 0 }.sortedBy { it.key.ordinal }.forEach { (category, count) ->
                    Swatch(category.color, "${stringResource(category.label)} : $count")
                }
                if (decade == null) Text(stringResource(R.string.stats_timeline_drill), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.stats_timeline_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (present.size >= 2) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                present.forEach { Swatch(it.color, stringResource(it.label)) }
            }
        }
        if (spread.undated > 0) {
            Text(
                pluralStringResource(R.plurals.stats_undated, spread.undated, spread.undated),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Colonnes empilées : ≤ 24 dp, extrémité arrondie 4 dp, écart de 2 dp entre segments, échelle commune. */
@Composable
private fun Bars(bars: List<Pair<Int, Map<SpreadCategory, Int>>>, selected: Int?, yearly: Boolean, onTap: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val text = MaterialTheme.colorScheme.onSurface
    val labelStyle = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    val gap = with(density) { 2.dp.toPx() }
    val radius = with(density) { 4.dp.toPx() }
    val maxBar = with(density) { 24.dp.toPx() }
    val labelHeight = with(density) { 18.dp.toPx() }
    val topPad = with(density) { 16.dp.toPx() }
    val max = bars.maxOf { it.second.values.sum() }.coerceAtLeast(1)

    Canvas(
        Modifier.fillMaxWidth().height(180.dp).pointerInput(bars) {
            detectTapGestures { at ->
                val slot = size.width.toFloat() / bars.size
                bars.getOrNull((at.x / slot).toInt())?.let { onTap(it.first) }
            }
        },
    ) {
        val slot = size.width / bars.size
        val width = minOf(maxBar, slot * 0.7f)
        val plot = size.height - labelHeight - topPad
        val baseline = topPad + plot
        // Ligne de base discrète et maximum de l'échelle
        drawLine(muted.copy(alpha = 0.4f), Offset(0f, baseline), Offset(size.width, baseline), strokeWidth = 1f)
        drawText(measurer, max.toString(), Offset(0f, 0f), style = labelStyle.copy(color = muted))
        val every = labelEvery(measurer, labelStyle, bars, yearly, slot)
        bars.forEachIndexed { index, (key, counts) ->
            val x = slot * index + (slot - width) / 2
            var top = baseline
            val segments = SpreadCategory.entries.mapNotNull { c -> counts[c]?.takeIf { it > 0 }?.let { c to it } }
            segments.forEachIndexed { i, (category, count) ->
                val h = plot * count / max
                val color = category.color.let { if (selected != null && selected != key) it.copy(alpha = 0.45f) else it }
                val bottom = top - if (i > 0) gap else 0f
                val segTop = bottom - (h - if (i > 0) gap else 0f).coerceAtLeast(1f)
                val path = Path().apply {
                    val last = i == segments.lastIndex
                    addRoundRect(
                        RoundRect(
                            left = x, top = segTop, right = x + width, bottom = bottom,
                            topLeftCornerRadius = CornerRadius(if (last) radius else 0f),
                            topRightCornerRadius = CornerRadius(if (last) radius else 0f),
                        ),
                    )
                }
                drawPath(path, color)
                top = segTop
            }
            if (index % every == 0) {
                val label = if (yearly) (key % 100).toString().padStart(2, '0') else key.toString()
                val measured = measurer.measure(label, labelStyle)
                drawText(
                    measured,
                    color = if (key == selected) text else muted,
                    topLeft = Offset(slot * index + (slot - measured.size.width) / 2, baseline + 2f),
                )
            }
        }
    }
}

/** Une étiquette toutes les [labelEvery] colonnes, pour qu'elles ne se chevauchent pas. */
private fun labelEvery(
    measurer: TextMeasurer,
    style: TextStyle,
    bars: List<Pair<Int, Map<SpreadCategory, Int>>>,
    yearly: Boolean,
    slot: Float,
): Int {
    val widest = measurer.measure(if (yearly) "00" else "0000", style).size.width + 8f
    return generateSequence(1) { it + 1 }.first { it * slot >= widest || it >= bars.size }
}
