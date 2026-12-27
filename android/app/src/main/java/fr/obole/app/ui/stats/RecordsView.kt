package fr.obole.app.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.numista.NumistaException
import fr.obole.app.ui.rememberQuotaGuard
import fr.obole.app.data.objects.formatAmount
import fr.obole.app.data.objects.formatMeasure
import fr.obole.app.data.stats.CollectionRecord
import fr.obole.app.data.stats.RecordKind
import fr.obole.app.ui.CoinThumb
import fr.obole.app.ui.roundImage
import fr.obole.app.ui.euro.CoinSheet
import kotlinx.coroutines.launch

/**
 * Records de la collection, deux par ligne. Toucher un record ouvre sa pièce : fiche du catalogue euro (panneau),
 * ou fiche de l'onglet Pièces / Billets ([onOpenObject] : id, nature). [missingSpecs] : fiches Numista dont le
 * poids et le diamètre restent à lire, complétées par un bouton (une requête par fiche).
 */
@Composable
fun RecordsView(records: List<CollectionRecord>, missingSpecs: List<Long>, onOpenObject: (Long, String) -> Unit) {
    var sheet by remember { mutableStateOf<Long?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        records.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { record ->
                    RecordCard(record, Modifier.weight(1f)) {
                        val row = record.row ?: return@RecordCard
                        when {
                            row.coinId != null -> sheet = row.coinId
                            !row.euro -> onOpenObject(row.id, row.objectType)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (missingSpecs.isNotEmpty()) FillSpecs(missingSpecs)
    }
    sheet?.let { CoinSheet(coinId = it, onDismiss = { sheet = null }) }
}

@Composable
private fun RecordCard(record: CollectionRecord, modifier: Modifier, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val files = LocalContext.current.appContainer.photos
    val row = record.row
    Column(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
            .clickable(enabled = row != null && (row.coinId != null || !row.euro), onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(label(record.kind)), style = MaterialTheme.typography.labelMedium, color = muted)
        Text(if (row == null) "—" else value(record), style = MaterialTheme.typography.titleMedium)
        if (row != null) Row(verticalAlignment = Alignment.CenterVertically) {
            CoinThumb(row.photo?.let(files::file) ?: row.thumb, 36.dp, description = null, round = roundImage(row.objectType) && row.photo == null)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(row.title ?: stringResource(R.string.untitled), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(row.place, row.mintYear?.toString()).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (record.ties > 0) {
            Text(pluralStringResource(R.plurals.record_ties, record.ties, record.ties), style = MaterialTheme.typography.labelSmall, color = muted)
        }
        if (record.missing > 0) {
            Text(pluralStringResource(missingLabel(record.kind), record.missing, record.missing), style = MaterialTheme.typography.labelSmall, color = muted)
        }
    }
}

private fun label(kind: RecordKind) = when (kind) {
    RecordKind.Oldest -> R.string.record_oldest
    RecordKind.Newest -> R.string.record_newest
    RecordKind.Lightest -> R.string.record_lightest
    RecordKind.Heaviest -> R.string.record_heaviest
    RecordKind.Smallest -> R.string.record_smallest
    RecordKind.Largest -> R.string.record_largest
    RecordKind.MostCopies -> R.string.record_most_copies
    RecordKind.MostValuable -> R.string.record_most_valuable
}

/** Exemplaires sans la donnée du record. */
private fun missingLabel(kind: RecordKind) = when (kind) {
    RecordKind.Oldest, RecordKind.Newest -> R.plurals.missing_year
    RecordKind.Lightest, RecordKind.Heaviest -> R.plurals.missing_weight
    RecordKind.Smallest, RecordKind.Largest -> R.plurals.missing_size
    RecordKind.MostCopies, RecordKind.MostValuable -> R.plurals.missing_value
}

private fun value(record: CollectionRecord): String = when (record.kind) {
    RecordKind.Oldest, RecordKind.Newest -> record.value.toInt().toString()
    RecordKind.Lightest, RecordKind.Heaviest -> "${formatMeasure(record.value)} g"
    RecordKind.Smallest, RecordKind.Largest -> "${formatMeasure(record.value)} mm"
    RecordKind.MostCopies -> "× ${record.value.toInt()}"
    RecordKind.MostValuable -> "${formatAmount(record.value)} €"
}

/** Bouton « Compléter depuis Numista » : une requête par fiche ; s'arrête sur la première erreur (quota…). */
@Composable
private fun FillSpecs(missing: List<Long>) {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val guard = rememberQuotaGuard()

    fun fill() {
        if (progress != null) return
        error = null
        progress = 0 to missing.size
        scope.launch {
            try {
                container.objects.fillSpecs(missing, container.numista) { done, total -> progress = done to total }
            } catch (e: NumistaException) {
                error = e.message
            } finally {
                progress = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            pluralStringResource(R.plurals.specs_missing, missing.size, missing.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            enabled = progress == null,
            onClick = { guard(missing.size, ::fill) },
        ) { Text(pluralStringResource(R.plurals.specs_fill, missing.size, missing.size)) }
        progress?.let { (done, total) ->
            LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}
