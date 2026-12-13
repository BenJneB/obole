package fr.obole.app.ui.euro

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.EURO_DENOMINATIONS
import fr.obole.app.data.centsLabel
import fr.obole.app.data.db.GridCell
import fr.obole.app.data.db.SeriesEntity
import fr.obole.app.data.db.ToPlace
import fr.obole.app.ui.theme.Gold
import fr.obole.app.ui.theme.GoldText

/** Une ligne de la grille : une année, une case par valeur (null = pas de pièce cette année-là). */
@Immutable
private data class GridRow(val year: Int, val cells: List<GridCell?>)

/** Une série prête à afficher : ses lignes, son lot « à placer » et les valeurs (centimes) qui en ont un. */
@Immutable
private data class GridSection(val series: SeriesEntity, val pool: List<ToPlace>, val placeable: Set<Int>, val rows: List<GridRow>)

private fun sections(series: List<SeriesEntity>, cells: List<GridCell>, toPlace: List<ToPlace>, missingOnly: Boolean): List<GridSection> {
    val bySeries = cells.groupBy { it.seriesKey }
    return series.mapNotNull { serie ->
        val serieCells = bySeries[serie.key] ?: return@mapNotNull null
        val rows = serieCells.groupBy { it.year }.toSortedMap().map { (year, yearCells) ->
            val byCents = yearCells.associateBy { it.cents }
            GridRow(year, EURO_DENOMINATIONS.map { byCents[it] })
        }.filter { row -> !missingOnly || row.cells.any { it != null && it.quantity == 0 } }
        val pool = toPlace.filter { it.seriesKey == serie.key }.sortedByDescending { it.cents }
        GridSection(serie, pool, pool.mapTo(HashSet()) { it.cents }, rows)
    }
}

/**
 * Page d'un pays : une grille par série (lignes = années, colonnes = 2 € … 1 c), le lot « à placer » de chaque
 * série, filtre « manquantes ». Toucher une case ouvre son panneau (CoinSheet).
 */
@Composable
fun CountryGrid(country: String, name: String, onBack: () -> Unit) {
    val database = LocalContext.current.appContainer.database
    val series by remember(country) { database.catalogDao().countrySeries(country) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val cells by remember(country) { database.collectionDao().gridCells(country) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val toPlace by remember(country) { database.collectionDao().toPlace(country) }.collectAsStateWithLifecycle(initialValue = emptyList())
    var missingOnly by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    // Recalculée seulement quand les données ou le filtre changent (pas à l'ouverture du panneau)
    val sections = remember(series, cells, toPlace, missingOnly) { sections(series, cells, toPlace, missingOnly) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
        Text("${flag(country)} $name", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        FilterChip(selected = missingOnly, onClick = { missingOnly = !missingOnly }, label = { Text(stringResource(R.string.missing_only)) })
    }
    LazyColumn {
        for (section in sections) {
            item(key = "h:${section.series.key}") { SeriesHeader(section.series, section.pool) }
            items(section.rows, key = { "r:${section.series.key}:${it.year}" }) { row ->
                YearRow(row, section.placeable, onOpen = { opened = it })
            }
        }
    }
    opened?.let { coinId -> CoinSheet(coinId = coinId, onDismiss = { opened = null }) }
}

@Composable
private fun SeriesHeader(series: SeriesEntity, pool: List<ToPlace>) {
    val label = series.label.ifEmpty { stringResource(R.string.series_unique) }
    Column(Modifier.padding(top = 16.dp, bottom = 6.dp)) {
        Text(
            "$label · ${series.yearFrom}–${series.yearTo}" + if (series.variant) " · " + stringResource(R.string.variant) else "",
            style = MaterialTheme.typography.titleSmall,
            color = if (series.variant) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        if (pool.isNotEmpty()) {
            Text(
                stringResource(R.string.to_place_series, pool.joinToString(" · ") { "${centsLabel(it.cents)} ×${it.quantity}" }),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Row(Modifier.padding(top = 4.dp)) {
            Spacer(Modifier.width(YEAR_WIDTH))
            EURO_DENOMINATIONS.forEach {
                Text(
                    centsLabel(it), modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun YearRow(row: GridRow, placeable: Set<Int>, onOpen: (Long) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(row.year.toString(), modifier = Modifier.width(YEAR_WIDTH), style = MaterialTheme.typography.bodySmall)
        row.cells.forEach { cell ->
            Box(Modifier.weight(1f).padding(2.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
                if (cell != null) Cell(cell, placeable = cell.cents in placeable, onClick = { onOpen(cell.coinId) })
            }
        }
    }
}

/** Possédée : or, avec la quantité au-delà de 1. Manquante : grise ; bord or si un exemplaire est à placer. */
@Composable
private fun Cell(cell: GridCell, placeable: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    val owned = cell.quantity > 0
    val base = Modifier.fillMaxWidth().aspectRatio(1f).clickable(onClick = onClick)
    val modifier = when {
        owned -> base.background(Gold, shape)
        placeable -> base.background(MaterialTheme.colorScheme.surfaceVariant, shape).border(1.dp, Gold.copy(alpha = 0.5f), shape)
        else -> base.background(MaterialTheme.colorScheme.surfaceVariant, shape)
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            owned && cell.quantity > 1 -> Text(cell.quantity.toString(), color = GoldText, fontSize = 12.sp)
            !owned && cell.setsOnly -> Text(stringResource(R.string.sets_only_short), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val YEAR_WIDTH = 40.dp
