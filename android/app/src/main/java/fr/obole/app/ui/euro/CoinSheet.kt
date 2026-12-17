package fr.obole.app.ui.euro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.Condition
import fr.obole.app.data.db.typeKey
import fr.obole.app.data.centsLabel
import fr.obole.app.ui.CoinFaces
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** Ce que le panneau affiche d'une pièce : la pièce, son pays, sa série, ses lettres d'atelier connues. */
private data class CoinInfo(val coin: CoinEntity, val countryName: String, val seriesLabel: String, val marks: List<String>)

/**
 * Panneau d'une case : exemplaires sans lettre et par lettre d'atelier (− / +), placement d'un exemplaire « à
 * préciser » de la série, état et notes.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CoinSheet(coinId: Long, onDismiss: () -> Unit) {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    val repo = container.collection
    val info by produceState<CoinInfo?>(null, coinId) {
        val catalog = container.database.catalogDao()
        val coin = catalog.coinById(coinId) ?: return@produceState
        value = CoinInfo(
            coin,
            catalog.country(coin.country)?.name.orEmpty(),
            coin.seriesKey?.let { catalog.series(it)?.label }.orEmpty(),
            catalog.mints(coinId).map { it.mark },
        )
    }
    val dao = container.database.collectionDao()
    val items by remember(coinId) { dao.coinItems(coinId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val note by remember(coinId) { dao.coinNote(coinId) }.collectAsStateWithLifecycle(initialValue = null)
    // Exemplaires sans année du type de la pièce (pièces courantes importées d'Eurik)
    val type = info?.coin?.let { coin -> coin.seriesKey?.let { typeKey(it, coin.cents) } }
    val pool by remember(type) { type?.let { dao.withoutYearCount(it) } ?: flowOf(0) }
        .collectAsStateWithLifecycle(initialValue = 0)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        val current = info ?: return@ModalBottomSheet
        val coin = current.coin
        val quantities = items.associate { it.mintMark to it.quantity }
        // Lettres connues du catalogue, plus celles que j'aurais saisies hors catalogue
        val marks = (current.marks + items.mapNotNull { it.mintMark }).distinct().sorted()

        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${flag(coin.country)} ${current.countryName} ${coin.year} · ${centsLabel(coin.cents)}",
                style = MaterialTheme.typography.titleLarge,
            )
            coin.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
            CoinFaces(coin.obverseThumb, coin.reverseThumb)
            val details = listOfNotNull(
                current.seriesLabel.ifEmpty { null },
                stringResource(R.string.sets_only).takeIf { coin.setsOnly },
                coin.numistaTypeId?.let { "Numista N# $it" },
            )
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.total_owned, quantities.values.sum()), style = MaterialTheme.typography.titleSmall)

            QuantityRow(stringResource(R.string.no_mint_mark), quantities[null] ?: 0) { delta ->
                scope.launch { repo.adjust(coinId, null, delta) }
            }
            marks.forEach { mark ->
                QuantityRow(stringResource(R.string.mint_mark, mark), quantities[mark] ?: 0) { delta ->
                    scope.launch { repo.adjust(coinId, mark, delta) }
                }
            }

            if (pool > 0 && type != null) {
                HorizontalDivider()
                Text(stringResource(R.string.place_here, pool), color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf<String?>(null) + marks).forEach { mark ->
                        AssistChip(
                            onClick = { scope.launch { repo.place(coinId, type, mark) } },
                            label = { Text(mark ?: stringResource(R.string.no_mint_mark)) },
                        )
                    }
                }
            }

            HorizontalDivider()
            Text(stringResource(R.string.condition), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Condition.entries.forEach { condition ->
                    val selected = note?.condition == condition.name
                    FilterChip(
                        selected = selected,
                        onClick = { scope.launch { repo.setCondition(coinId, if (selected) null else condition.name) } },
                        label = { Text(condition.name) },
                    )
                }
            }
            var notes by rememberSaveable(coinId, note?.notes) { mutableStateOf(note?.notes.orEmpty()) }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text(stringResource(R.string.notes)) },
                modifier = Modifier.fillMaxWidth(),
            )
            // Comparé après trim, comme setNotes() enregistre : sinon le bouton resterait affiché pour un espace final
            if (notes.trim() != note?.notes.orEmpty()) {
                TextButton(onClick = { scope.launch { repo.setNotes(coinId, notes) } }) {
                    Text(stringResource(R.string.save_notes))
                }
            }
        }
    }
}

@Composable
internal fun QuantityRow(label: String, quantity: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        FilledTonalButton(onClick = { onChange(-1) }, enabled = quantity > 0) { Text("−") }
        Text(quantity.toString(), modifier = Modifier.width(48.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        FilledTonalButton(onClick = { onChange(1) }) { Text("+") }
    }
}
