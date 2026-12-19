package fr.obole.app.ui.euro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.EURO_DENOMINATIONS
import fr.obole.app.data.db.GridCell
import fr.obole.app.ui.Ownership
import fr.obole.app.ui.OwnershipChips

/** Une ligne de la grille : une année, une case par valeur (null = pas de pièce cette année-là). */
@Immutable
private data class GridRow(val year: Int, val cells: List<GridCell?>)

/**
 * Années d'une série (lignes = années, colonnes = 2 € … 1 c), filtres « manquantes » et « possédées ». Bord or : un exemplaire
 * sans année de cette valeur peut y être placé. Toucher une case ouvre son panneau (CoinSheet).
 */
@Composable
fun SeriesYears(country: String, name: String, seriesKey: String, onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val series by remember(seriesKey) { container.database.catalogDao().countrySeries(country) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val cells by remember(seriesKey) { container.database.collectionDao().gridCells(seriesKey) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val types by remember { container.collection.regularTypes() }.collectAsStateWithLifecycle(initialValue = null)
    var ownership by rememberSaveable { mutableStateOf(Ownership.All) }
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    // Valeurs qui ont des exemplaires sans année à placer dans cette série
    val placeable = remember(types, seriesKey) {
        types?.rows.orEmpty().filter { it.seriesKey == seriesKey && it.withoutYear > 0 }.mapTo(HashSet()) { it.cents }
    }
    val rows = remember(cells, ownership) {
        cells.groupBy { it.year }.toSortedMap().map { (year, yearCells) ->
            val byCents = yearCells.associateBy { it.cents }
            GridRow(year, EURO_DENOMINATIONS.map { byCents[it] })
        }.filter { row -> ownership == Ownership.All || row.cells.any { it != null && ownership.keeps(it.quantity) } }
    }

    CountryTitleBar(country, name, stringResource(R.string.back_types), onBack)
    // Filtres sur la ligne de la série : dans la barre de titre, ils coupaient le nom du pays
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) {
            series.firstOrNull { it.key == seriesKey }?.let {
                Text(seriesTitle(it), style = MaterialTheme.typography.titleSmall, color = seriesColor(it))
            }
        }
        // Années avec au moins une pièce manquante / possédée
        OwnershipChips(ownership) { ownership = it }
    }
    DenominationHeader(leading = YEAR_WIDTH)
    LazyColumn {
        items(rows, key = { it.year }) { row ->
            CellRow(
                row.cells,
                leading = { Text(row.year.toString(), modifier = Modifier.width(YEAR_WIDTH), style = MaterialTheme.typography.bodySmall) },
            ) { cell ->
                CoinCell(
                    cell.quantity,
                    onClick = { opened = cell.coinId },
                    highlight = cell.cents in placeable,
                    hint = stringResource(R.string.sets_only_short).takeIf { cell.setsOnly },
                )
            }
        }
    }
    opened?.let { coinId -> CoinSheet(coinId = coinId, onDismiss = { opened = null }) }
}

private val YEAR_WIDTH = 40.dp
