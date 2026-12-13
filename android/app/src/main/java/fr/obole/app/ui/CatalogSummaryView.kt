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

/** Commémoratives possédées (import Eurik). */
@Composable
private fun CollectionLine(catalogCoins: Int) {
    val dao = LocalContext.current.appContainer.database.collectionDao()
    val owned by remember { dao.ownedCommemoratives() }.collectAsStateWithLifecycle(initialValue = null)
    val summary = owned ?: return
    if (summary.pieces == 0) return
    var text = pluralStringResource(R.plurals.owned_commemoratives, summary.owned, summary.owned, catalogCoins)
    if (summary.ownedVariants > 0) {
        text += " " + pluralStringResource(R.plurals.owned_variants, summary.ownedVariants, summary.ownedVariants)
    }
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
}

/** Onglet Commémo en attendant sa liste (phase A4) : contenu du catalogue et ma collection. */
@Composable
fun CommemorativeSummaryView() {
    val container = LocalContext.current.appContainer
    val dao = container.database.catalogDao()
    val summary by remember { dao.summary(CoinEntity.KIND_COMMEMORATIVE) }.collectAsStateWithLifecycle(initialValue = null)
    val error by container.catalogError.collectAsStateWithLifecycle()

    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val current = summary
    if (current?.version == null) {
        Text(stringResource(R.string.catalog_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                pluralStringResource(R.plurals.catalog_commemorative, current.coins, current.coins) + " " +
                    pluralStringResource(R.plurals.catalog_countries, current.countries, current.countries),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(pluralStringResource(R.plurals.catalog_variants, current.variants, current.variants))
            CollectionLine(catalogCoins = current.coins - current.variants)
            Text(
                stringResource(R.string.catalog_version, current.version),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
