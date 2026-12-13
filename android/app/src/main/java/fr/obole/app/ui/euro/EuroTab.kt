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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.CountryProgress
import fr.obole.app.ui.theme.Complete

/** Onglet Euro : liste des pays, puis grille du pays choisi (retour : de la grille à la liste). */
@Composable
fun EuroTab() {
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = code != null) { code = null }
    val selected = code
    if (selected == null) {
        CountryList(onOpen = { code = it.code; name = it.name })
    } else {
        CountryGrid(selected, name, onBack = { code = null })
    }
}

@Composable
private fun CountryList(onOpen: (CountryProgress) -> Unit) {
    val collection = LocalContext.current.appContainer.collection
    val progress by remember { collection.countryProgress(CoinEntity.KIND_REGULAR) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var byPercent by rememberSaveable { mutableStateOf(false) }

    val existing = progress.sumOf { it.existing }
    val owned = progress.sumOf { it.owned }
    val toPlace = progress.sumOf { it.toPlace }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.euro_total, owned, existing, percent(owned, existing)), style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(progress = { fraction(owned, existing) }, modifier = Modifier.fillMaxWidth())
        if (toPlace > 0) {
            Text(pluralStringResource(R.plurals.to_place, toPlace, toPlace), color = MaterialTheme.colorScheme.primary)
        }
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
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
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
            if (country.toPlace > 0) {
                Text(
                    pluralStringResource(R.plurals.to_place_short, country.toPlace, country.toPlace),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text("$pct %", style = MaterialTheme.typography.titleSmall)
    }
}
