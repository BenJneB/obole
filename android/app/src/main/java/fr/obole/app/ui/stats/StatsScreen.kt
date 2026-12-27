package fr.obole.app.ui.stats

import fr.obole.app.data.stats.SpreadCategory
import android.annotation.SuppressLint
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import android.content.pm.ActivityInfo
import android.content.ContextWrapper
import android.content.Context
import android.app.Activity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.collection.Completion
import fr.obole.app.data.objects.ObjectStats
import fr.obole.app.data.objects.ObjectTotals
import fr.obole.app.data.objects.formatAmount
import fr.obole.app.data.stats.Records
import fr.obole.app.data.stats.Spread
import fr.obole.app.data.stats.WorldMap
import fr.obole.app.ui.euro.fraction
import fr.obole.app.ui.euro.percent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Sous-onglets de l'écran Stats, dans l'ordre. */
private enum class StatsPage(@StringRes val label: Int) {
    Numbers(R.string.stats_page_numbers),
    Records(R.string.stats_page_records),
    Map(R.string.stats_page_map),
    Timeline(R.string.stats_page_timeline),
}

/**
 * Statistiques de toute la collection, en sous-onglets : chiffres (euro, autres pièces, billets, pays), records,
 * carte du monde, frise des années. Chaque sous-onglet garde son défilement.
 */
@Composable
fun StatsScreen(onOpenObject: (Long, String) -> Unit = { _, _ -> }) {
    var page by rememberSaveable { mutableStateOf(StatsPage.Numbers) }
    val pages = rememberSaveableStateHolder()
    // Filtre de catégories de la carte et de la frise (commun aux deux ; vide = tout), gardé par nom pour la
    // sauvegarde d'état
    var shown by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val categories = shown.map(SpreadCategory::valueOf).toSet()
    val setCategories: (Set<SpreadCategory>) -> Unit = { set -> shown = SpreadCategory.entries.filter { it in set }.map { it.name } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PrimaryTabRow(selectedTabIndex = page.ordinal, containerColor = MaterialTheme.colorScheme.background) {
            StatsPage.entries.forEach { entry ->
                Tab(selected = page == entry, onClick = { page = entry }, text = { Text(stringResource(entry.label), maxLines = 1) })
            }
        }
        pages.SaveableStateProvider(page.name) {
            when (page) {
                StatsPage.Numbers -> NumbersPage()
                StatsPage.Records -> RecordsPage(onOpenObject)
                StatsPage.Map -> MapPage(categories, setCategories)
                StatsPage.Timeline -> TimelinePage(categories, setCategories)
            }
        }
    }
}

@Composable
private fun NumbersPage() {
    val container = LocalContext.current.appContainer
    val regular by remember { container.collection.regularTypes().map { it.completion() } }.collectAsStateWithLifecycle(initialValue = null)
    val commemo by remember { container.collection.commemoratives().map { it.completion() } }.collectAsStateWithLifecycle(initialValue = null)
    val pieces by remember { container.database.objectDao().euroPieces() }.collectAsStateWithLifecycle(initialValue = null)
    val objects by remember { container.database.objectDao().stats().map { ObjectStats.of(it) } }.collectAsStateWithLifecycle(initialValue = null)

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        regular?.let { CompletionBlock(R.string.stats_regular, it, pieces?.regular) }
        commemo?.let { CompletionBlock(R.string.stats_commemo, it, pieces?.commemorative) }
        objects?.let { stats ->
            HorizontalDivider()
            TotalsBlock(R.string.stats_coins, stats.coins)
            TotalsBlock(R.string.stats_banknotes, stats.banknotes)
            val value = stats.coins.value + stats.banknotes.value
            if (value > 0) Text(stringResource(R.string.stats_value_total, formatAmount(value)), style = MaterialTheme.typography.titleSmall)
            if (stats.topCountries.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.stats_countries), style = MaterialTheme.typography.titleSmall)
                stats.topCountries.forEach { (country, count) ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(country, modifier = Modifier.weight(1f))
                        Text(count.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordsPage(onOpenObject: (Long, String) -> Unit) {
    val container = LocalContext.current.appContainer
    val records by remember { container.database.objectDao().recordRows().map { Records.of(it) }.flowOn(Dispatchers.Default) }.collectAsStateWithLifecycle(initialValue = null)
    val missingSpecs by remember { container.objects.specsMissing() }.collectAsStateWithLifecycle(initialValue = emptyList())
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val list = records ?: return@Column
        if (list.isEmpty()) Text(stringResource(R.string.records_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else RecordsView(list, missingSpecs, onOpenObject)
    }
}

/** Répartition par pays et par année, une fois la carte lue (elle sert aussi à placer les objets). */
@Composable
private fun rememberSpread(categories: Set<SpreadCategory>): Pair<WorldMap?, Spread?> {
    val container = LocalContext.current.appContainer
    val worldMap by produceState<WorldMap?>(null) { value = runCatching { container.worldMap.await() }.getOrNull() }
    val spread by remember(worldMap, categories) {
        val map = worldMap
        if (map == null) flowOf(null) else container.database.objectDao().spreadRows().map { Spread.of(it, map, categories.ifEmpty { SpreadCategory.entries.toSet() }) }.flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(initialValue = null)
    return worldMap to spread
}

/** Carte : un doigt déplace la carte seulement une fois zoomée. */
@Composable
private fun MapPage(categories: Set<SpreadCategory>, onCategories: (Set<SpreadCategory>) -> Unit) {
    val (map, spread) = rememberSpread(categories)
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    if (map == null || spread == null) return
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryChips(categories, onCategories)
        Text(
            pluralStringResource(R.plurals.stats_map_summary, spread.byCountry.size, spread.byCountry.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        WorldMapView(map, spread.byCountry, onFullscreen = { fullscreen = true })
        if (spread.unplaced > 0) {
            Text(
                pluralStringResource(R.plurals.stats_unplaced, spread.unplaced, spread.unplaced),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (fullscreen) FullscreenMap(map, spread.byCountry) { fullscreen = false }
}

/** Carte en plein écran, toujours en paysage (le format de la carte) ; retour ou « Fermer » pour sortir. */
@SuppressLint("SourceLockedOrientationActivity") // portrait voulu, comme le manifeste
@Composable
private fun FullscreenMap(map: WorldMap, counts: Map<String, Int>, onClose: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    // L'app est en portrait (manifeste) ; retour au portrait en sortant, pas pendant la rotation elle-même
    DisposableEffect(activity) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (activity != null && !activity.isChangingConfigurations) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            WorldMapView(
                map, counts,
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp),
                fullscreen = true,
                onFullscreen = onClose,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun TimelinePage(categories: Set<SpreadCategory>, onCategories: (Set<SpreadCategory>) -> Unit) {
    val (_, spread) = rememberSpread(categories)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryChips(categories, onCategories)
        spread?.let { TimelineView(it) }
    }
}

@Composable
private fun CompletionBlock(@StringRes title: Int, completion: Completion, pieces: Int?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.stats_completion, completion.owned, completion.existing, percent(completion.owned, completion.existing)))
        LinearProgressIndicator(progress = { fraction(completion.owned, completion.existing) }, modifier = Modifier.fillMaxWidth())
        pieces?.let { Text(stringResource(R.string.stats_pieces, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun TotalsBlock(@StringRes title: Int, totals: ObjectTotals) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.stats_totals, totals.items, totals.pieces, totals.countries))
        if (totals.value > 0) {
            Text(stringResource(R.string.stats_value, formatAmount(totals.value)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
