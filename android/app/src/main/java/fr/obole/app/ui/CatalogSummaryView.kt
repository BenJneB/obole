package fr.obole.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.CoinEntity

/**
 * Phase A1 : ce que contient le catalogue chargé (vérification sur le téléphone). Les grilles (A3) et la liste des
 * commémoratives (A4) remplaceront cette carte.
 */
@Composable
fun CatalogSummaryView(kind: String) {
    val container = LocalContext.current.appContainer
    val dao = container.database.catalogDao()
    val summary by remember(kind) { dao.summary(kind) }.collectAsStateWithLifecycle(initialValue = null)
    val error by container.catalogError.collectAsStateWithLifecycle()

    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val current = summary
    if (current?.version == null) {
        Text(stringResource(R.string.catalog_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            val label = if (kind == CoinEntity.KIND_REGULAR) R.plurals.catalog_regular else R.plurals.catalog_commemorative
            Text(
                pluralStringResource(label, current.coins, current.coins) + " " +
                    pluralStringResource(R.plurals.catalog_countries, current.countries, current.countries),
                style = MaterialTheme.typography.titleMedium,
            )
            if (kind == CoinEntity.KIND_REGULAR) {
                Text(pluralStringResource(R.plurals.catalog_with_mints, current.withMints, current.withMints))
            }
            Text(pluralStringResource(R.plurals.catalog_variants, current.variants, current.variants))
            Text(
                stringResource(R.string.catalog_version, current.version),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
