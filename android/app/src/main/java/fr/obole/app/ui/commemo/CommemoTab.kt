package fr.obole.app.ui.commemo

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.collection.Completion
import fr.obole.app.data.collection.Commemoratives
import fr.obole.app.data.db.CommemorativeRow
import fr.obole.app.ui.euro.CoinSheet
import fr.obole.app.ui.euro.flag
import fr.obole.app.ui.euro.fraction
import fr.obole.app.ui.euro.percent
import fr.obole.app.ui.theme.Gold
import fr.obole.app.ui.theme.GoldText

/** Filtres de la liste ; sauvegardés (rotation, mort du processus) par [FiltersSaver]. */
private data class Filters(
    val byCountry: Boolean = false,
    val country: String? = null,
    val year: Int? = null,
    val missingOnly: Boolean = false,
    val commonOnly: Boolean = false,
    val variants: Boolean = false,
    val announced: Boolean = true,
) {
    /** Clé de regroupement d'une ligne : son pays ou son année. */
    fun groupKey(row: CommemorativeRow): String = if (byCountry) row.country else row.year.toString()

    fun shows(row: CommemorativeRow): Boolean =
        (country == null || row.country == country) &&
            (year == null || row.year == year) &&
            (!missingOnly || row.quantity == 0) &&
            (!commonOnly || row.common) &&
            (variants || !row.variant) &&
            (announced || !row.announced)
}

private val FiltersSaver = listSaver<Filters, Any?>(
    save = { listOf(it.byCountry, it.country, it.year, it.missingOnly, it.commonOnly, it.variants, it.announced) },
    restore = {
        Filters(it[0] as Boolean, it[1] as String?, it[2] as Int?, it[3] as Boolean, it[4] as Boolean, it[5] as Boolean, it[6] as Boolean)
    },
)

/** Un groupe de la liste (une année ou un pays) avec son avancement. */
@Immutable
private data class Section(val key: String, val title: String, val completion: Completion, val rows: List<CommemorativeRow>)

private fun sections(data: Commemoratives, filters: Filters): List<Section> {
    // Avancement d'un groupe : sur toutes ses pièces, indépendamment des filtres d'affichage
    val groups = data.rows.groupBy(filters::groupKey)
    return data.rows.filter(filters::shows).groupBy(filters::groupKey).map { (key, groupRows) ->
        val title = if (filters.byCountry) "${flag(key)} ${groupRows.first().countryName}" else key
        Section(key, title, data.completion(groups.getValue(key)), groupRows)
    }.let { list -> if (filters.byCountry) list.sortedBy { it.rows.first().countryName } else list }
}

/** Onglet Commémo : toutes les 2 € commémoratives, groupées par année ou par pays, avec ma collection. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CommemoTab() {
    val container = LocalContext.current.appContainer
    val data by remember { container.collection.commemoratives() }.collectAsStateWithLifecycle(initialValue = null)
    var filters by rememberSaveable(stateSaver = FiltersSaver) { mutableStateOf(Filters()) }
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }

    // Erreur de chargement du catalogue : affichée même si une version précédente est déjà en base
    val error by container.catalogError.collectAsStateWithLifecycle()
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val current = data
    if (current == null || current.rows.isEmpty()) {
        // Catalogue pas encore chargé (premier lancement)
        if (error == null) Text(stringResource(R.string.catalog_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val total = remember(current) { current.completion() }
    val sections = remember(current, filters) { sections(current, filters) }
    val countries = remember(current.rows) {
        current.rows.associate { it.country to it.countryName }.toList().sortedBy { it.second }.map { (code, name) -> "${flag(code)} $name" to code }
    }
    val years = remember(current.rows) { current.rows.map { it.year }.distinct().sortedDescending().map { it.toString() to it } }

    // Nouveau regroupement ou filtre : la liste repart du haut (sinon elle garde la position de l'ancienne)
    val listState = rememberSaveable(filters, saver = LazyListState.Saver) { LazyListState() }
    LazyColumn(state = listState) {
        // Total et filtres défilent avec la liste : tout l'écran sert aux pièces
        item(key = "top") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.commemo_total, total.owned, total.existing, percent(total.owned, total.existing)),
                    style = MaterialTheme.typography.titleSmall,
                )
                LinearProgressIndicator(progress = { fraction(total.owned, total.existing) }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = !filters.byCountry, onClick = { filters = filters.copy(byCountry = false) }, label = { Text(stringResource(R.string.by_year)) })
                    FilterChip(selected = filters.byCountry, onClick = { filters = filters.copy(byCountry = true) }, label = { Text(stringResource(R.string.by_country)) })
                    Choice(filters.country, countries, stringResource(R.string.all_countries)) { filters = filters.copy(country = it) }
                    Choice(filters.year, years, stringResource(R.string.all_years)) { filters = filters.copy(year = it) }
                    Toggle(filters.missingOnly, R.string.missing_only) { filters = filters.copy(missingOnly = it) }
                    Toggle(filters.commonOnly, R.string.common_only) { filters = filters.copy(commonOnly = it) }
                    Toggle(filters.variants, R.string.show_variants) { filters = filters.copy(variants = it) }
                    Toggle(filters.announced, R.string.show_announced) { filters = filters.copy(announced = it) }
                }
            }
        }
        for (section in sections) {
            stickyHeader(key = "h:${section.key}") { SectionHeader(section) }
            items(section.rows, key = { it.coinId }) { row ->
                CommemoRow(row, showYear = filters.byCountry, onClick = { opened = row.coinId })
            }
        }
    }
    opened?.let { CoinSheet(coinId = it, onDismiss = { opened = null }) }
}

@Composable
private fun SectionHeader(section: Section) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(section.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        val c = section.completion
        Text(
            stringResource(R.string.group_progress, c.owned, c.existing, percent(c.owned, c.existing)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CommemoRow(row: CommemorativeRow, showYear: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = row.thumb,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(THUMB).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val tags = listOfNotNull(
                stringResource(R.string.variant).takeIf { row.variant },
                stringResource(R.string.common).takeIf { row.common },
                stringResource(R.string.announced).takeIf { row.announced },
            )
            Text(
                (if (showYear) "${row.year}" else "${flag(row.country)} ${row.countryName}") +
                    tags.joinToString("") { " · $it" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            // Une ligne : le titre complet est dans le panneau
            Text(row.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Badge(row.quantity)
    }
}

/** Possédée : pastille or (avec la quantité au-delà de 1) ; manquante : cercle vide. */
@Composable
private fun Badge(quantity: Int) {
    val modifier = Modifier.size(24.dp)
    if (quantity > 0) {
        Box(modifier.background(Gold, CircleShape), contentAlignment = Alignment.Center) {
            Text(if (quantity > 1) quantity.toString() else "✓", color = GoldText, style = MaterialTheme.typography.labelMedium)
        }
    } else {
        Box(modifier.border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
    }
}

@Composable
private fun Toggle(selected: Boolean, @StringRes label: Int, onChange: (Boolean) -> Unit) {
    FilterChip(selected = selected, onClick = { onChange(!selected) }, label = { Text(stringResource(label)) })
}

/** Puce à menu déroulant : « Tous » ([allLabel]) ou une des [options] (libellé, valeur). */
@Composable
private fun <T> Choice(current: T?, options: List<Pair<String, T>>, allLabel: String, onSelect: (T?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.second == current }?.first ?: allLabel
    Box {
        FilterChip(selected = current != null, onClick = { expanded = true }, label = { Text("$label ▾") })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(allLabel) }, onClick = { onSelect(null); expanded = false })
            options.forEach { (text, value) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(value); expanded = false })
            }
        }
    }
}

private val THUMB = 40.dp
