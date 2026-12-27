package fr.obole.app.ui.euro

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.collection.CountryProgress
import fr.obole.app.ui.theme.Complete

/**
 * Onglet Euro : liste des pays, puis les types du pays choisi (série × valeur), puis les années d'une série.
 * Retour : années → types → pays.
 */
@Composable
fun EuroTab() {
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var series by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = code != null) { if (series != null) series = null else code = null }
    val country = code
    val years = series
    // Défilement de chaque niveau gardé au retour (pays, types d'un pays, années d'une série)
    val screens = rememberSaveableStateHolder()
    when {
        country == null -> screens.SaveableStateProvider("countries") {
            CountryList(onOpen = { code = it.code; name = it.name; series = null })
        }
        years == null -> screens.SaveableStateProvider("types:$country") {
            TypeGrid(country, name, onOpenYears = { series = it }, onBack = { code = null })
        }
        else -> screens.SaveableStateProvider("years:$country:$years") {
            SeriesYears(country, name, years, onBack = { series = null })
        }
    }
}

@Composable
private fun CountryList(onOpen: (CountryProgress) -> Unit) {
    val collection = LocalContext.current.appContainer.collection
    val types by remember { collection.regularTypes() }.collectAsStateWithLifecycle(initialValue = null)
    val progress = remember(types) { types?.byCountry().orEmpty() }
    var byPercent by rememberSaveable { mutableStateOf(false) }

    val existing = progress.sumOf { it.existing }
    val owned = progress.sumOf { it.owned }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.euro_total, owned, existing, percent(owned, existing)), style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(progress = { fraction(owned, existing) }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !byPercent, onClick = { byPercent = false }, label = { Text(stringResource(R.string.sort_name)) })
            FilterChip(selected = byPercent, onClick = { byPercent = true }, label = { Text(stringResource(R.string.sort_percent)) })
        }
    }
    val sorted = if (byPercent) progress.sortedWith(compareByDescending<CountryProgress> { percent(it.owned, it.existing) }.thenBy { it.sortOrder }) else progress
    LazyColumn {
        items(sorted, key = { it.code }) { country ->
            CountryRow(country, onClick = { onOpen(country) })
            HorizontalDivider()
        }
    }
}

@Composable
private fun CountryRow(country: CountryProgress, onClick: () -> Unit) {
    val pct = percent(country.owned, country.existing)
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(flag(country.code), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(country.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    "${country.owned}/${country.existing}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(
                progress = { fraction(country.owned, country.existing) },
                modifier = Modifier.fillMaxWidth(),
                color = if (pct == 100) Complete else MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text("$pct %", style = MaterialTheme.typography.titleSmall)
    }
}
