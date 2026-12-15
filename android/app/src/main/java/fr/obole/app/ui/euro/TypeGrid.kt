package fr.obole.app.ui.euro

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import fr.obole.app.data.centsLabel
import fr.obole.app.data.db.RegularType
import fr.obole.app.data.db.CoinThumbs
import fr.obole.app.data.db.SeriesEntity
import fr.obole.app.ui.CoinFaces
import fr.obole.app.ui.CoinThumb
import kotlinx.coroutines.launch

/**
 * Une ligne de la page d'un pays : une série, sa vignette (côté national, null si Numista n'en a pas) et une case
 * par valeur (null = valeur non frappée dans la série).
 */
@Immutable
private data class TypeRow(val series: SeriesEntity, val thumb: String?, val cells: List<RegularType?>)

/**
 * Page d'un pays, par type : une ligne par série (vignette, titre), une case par valeur (2 € … 1 c), or si j'en ai
 * au moins un exemplaire (sans année ou placé). Toucher une case ouvre son panneau ; « années › » ouvre la grille de
 * la série.
 */
@Composable
fun TypeGrid(country: String, name: String, onOpenYears: (String) -> Unit, onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val series by remember(country) { container.database.catalogDao().countrySeries(country) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val types by remember { container.collection.regularTypes() }.collectAsStateWithLifecycle(initialValue = null)
    val thumbs by remember(country) { container.database.catalogDao().seriesThumbs(country) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var openedSeries by rememberSaveable { mutableStateOf<String?>(null) }
    var openedCents by rememberSaveable { mutableStateOf(0) }
    val rows = remember(series, types, thumbs) {
        val bySeries = types?.rows.orEmpty().filter { it.country == country }.groupBy { it.seriesKey }
        val thumbBySeries = thumbs.associate { it.seriesKey to it.thumb }
        series.mapNotNull { serie ->
            val byCents = bySeries[serie.key]?.associateBy { it.cents } ?: return@mapNotNull null
            TypeRow(serie, thumbBySeries[serie.key], EURO_DENOMINATIONS.map { byCents[it] })
        }
    }

    CountryTitleBar(country, name, stringResource(R.string.back), onBack)
    DenominationHeader()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(rows, key = { it.series.key }) { row ->
            Column {
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenYears(row.series.key) }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoinThumb(row.thumb, SERIES_THUMB, description = null)
                    Spacer(Modifier.width(10.dp))
                    Text(seriesTitle(row.series), style = MaterialTheme.typography.titleSmall, color = seriesColor(row.series), modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.years_link), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                CellRow(row.cells) { type ->
                    CoinCell(type.quantity, onClick = { openedSeries = type.seriesKey; openedCents = type.cents })
                }
            }
        }
    }

    val row = rows.firstOrNull { it.series.key == openedSeries }
    val type = row?.cells?.firstOrNull { it?.cents == openedCents }
    if (row != null && type != null) {
        TypeSheet(
            country, name, row.series, type,
            onOpenYears = { openedSeries = null; onOpenYears(row.series.key) },
            onDismiss = { openedSeries = null },
        )
    }
}

/** Panneau d'un type : exemplaires sans année (− / +), exemplaires placés sur une année, accès aux années. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypeSheet(country: String, name: String, series: SeriesEntity, type: RegularType, onOpenYears: () -> Unit, onDismiss: () -> Unit) {
    val container = LocalContext.current.appContainer
    val repo = container.collection
    val scope = rememberCoroutineScope()
    val faces by produceState<CoinThumbs?>(null, type.seriesKey, type.cents) {
        value = container.database.catalogDao().typeThumbs(type.seriesKey, type.cents)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${flag(country)} $name · ${centsLabel(type.cents)}", style = MaterialTheme.typography.titleLarge)
            Text(seriesTitle(series), color = MaterialTheme.colorScheme.onSurfaceVariant)
            CoinFaces(faces?.obverse, faces?.reverse)
            QuantityRow(stringResource(R.string.without_year), type.withoutYear) { delta ->
                scope.launch { repo.adjustWithoutYear(type.typeKey, delta) }
            }
            Text(stringResource(R.string.by_year_count, type.byYear))
            TextButton(onClick = onOpenYears) { Text(stringResource(R.string.see_years)) }
        }
    }
}

private val SERIES_THUMB = 32.dp
