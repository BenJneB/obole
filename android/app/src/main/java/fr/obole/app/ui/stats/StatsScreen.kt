package fr.obole.app.ui.stats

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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.collection.Completion
import fr.obole.app.data.objects.ObjectStats
import fr.obole.app.data.objects.ObjectTotals
import fr.obole.app.data.objects.formatAmount
import fr.obole.app.ui.euro.fraction
import fr.obole.app.ui.euro.percent
import kotlinx.coroutines.flow.map

/** Statistiques de toute la collection : euro (types, commémoratives), autres pièces, billets, pays. */
@Composable
fun StatsScreen(onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val regular by remember { container.collection.regularTypes().map { it.completion() } }.collectAsStateWithLifecycle(initialValue = null)
    val commemo by remember { container.collection.commemoratives().map { it.completion() } }.collectAsStateWithLifecycle(initialValue = null)
    val pieces by remember { container.database.objectDao().euroPieces() }.collectAsStateWithLifecycle(initialValue = null)
    val objects by remember { container.database.objectDao().stats().map { ObjectStats.of(it) } }.collectAsStateWithLifecycle(initialValue = null)

    TextButton(onClick = onBack) { Text(stringResource(R.string.back_settings)) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.stats_title), style = MaterialTheme.typography.titleLarge)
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
