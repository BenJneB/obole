package fr.obole.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.annotation.PluralsRes
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.eurik.DetailCounts
import fr.obole.app.data.eurik.DetailPlan
import fr.obole.app.data.eurik.EurikDbImporter
import fr.obole.app.data.eurik.EurikException
import fr.obole.app.data.eurik.ImportPlan
import fr.obole.app.data.eurik.ImportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** État de l'écran d'import : rien, lecture en cours, aperçu à confirmer, résultat, ou erreur. */
private sealed interface ImportState {
    data object Idle : ImportState
    data object Working : ImportState
    data class Preview(val plan: ImportPlan) : ImportState
    data class Done(val result: ImportResult) : ImportState
    /** Sauvegarde Eurik (.db) : années et ateliers. */
    data class DetailPreview(val plan: DetailPlan) : ImportState
    data class DetailDone(val counts: DetailCounts) : ImportState
    /** `readError` : fichier illisible par Android (message système) plutôt que refusé par le lecteur Eurik. */
    data class Failed(val message: String, val readError: Boolean = false) : ImportState
}

/**
 * Réglages → « Importer depuis Eurik » (phase A2) : je choisis RegCoins_*.xls et/ou CommCoins_*.xls (exportés
 * par l'appli Eurik), je vois l'aperçu, puis j'applique. Réimporter n'ajoute que les hausses.
 */
@Composable
fun EurikImportView() {
    val context = LocalContext.current
    val importer = context.appContainer.eurikImporter
    val detailImporter = context.appContainer.eurikDbImporter
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ImportState>(ImportState.Idle) }
    /** Lance une étape (lecture, import) hors du thread principal, « Lecture… » affiché en attendant. */
    fun run(step: suspend () -> ImportState) {
        state = ImportState.Working
        scope.launch { state = failSafe(step) }
    }
    val again = { state = ImportState.Idle }
    val oneBackupOnly = stringResource(R.string.detail_one_file)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        run {
            val contents = uris.map { uri -> displayName(context, uri) to read(context, uri) }
            val backups = contents.filter { (_, bytes) -> EurikDbImporter.isSqlite(bytes) }
            when {
                backups.isEmpty() -> {
                    val parser = importer.parser()
                    ImportState.Preview(importer.plan(contents.map { (name, bytes) -> parser.parse(name, bytes) }))
                }
                contents.size > 1 -> ImportState.Failed(oneBackupOnly)
                else -> {
                    val (name, bytes) = backups.single()
                    ImportState.DetailPreview(detailImporter.plan(name, EurikDbImporter.readRows(name, bytes, context.cacheDir)))
                }
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.import_title), style = MaterialTheme.typography.titleMedium)
            when (val current = state) {
                ImportState.Idle -> {
                    Text(stringResource(R.string.import_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.import_choose)) }
                }
                ImportState.Working -> Text(stringResource(R.string.import_working))
                is ImportState.Preview -> PlanPreview(
                    plan = current.plan,
                    onApply = { run { ImportState.Done(importer.apply(current.plan)) } },
                    onCancel = again,
                )
                is ImportState.DetailPreview -> DetailPreview(
                    plan = current.plan,
                    onApply = { run { ImportState.DetailDone(detailImporter.apply(current.plan)) } },
                    onCancel = again,
                )
                is ImportState.DetailDone -> {
                    Text(pluralStringResource(R.plurals.detail_done, current.counts.changed, current.counts.changed))
                    ImportAgain(again)
                }
                is ImportState.Done -> {
                    Text(
                        pluralStringResource(R.plurals.import_done, current.result.pieces, current.result.pieces, current.result.lines),
                    )
                    ImportAgain(again)
                }
                is ImportState.Failed -> {
                    val message = if (current.readError) stringResource(R.string.import_read_error, current.message) else current.message
                    Text(message, color = MaterialTheme.colorScheme.error)
                    ImportAgain(again)
                }
            }
        }
    }
}

@Composable
private fun PlanPreview(plan: ImportPlan, onApply: () -> Unit, onCancel: () -> Unit) {
    Text(plan.files.joinToString(", "), style = MaterialTheme.typography.bodySmall)
    Text(pluralStringResource(R.plurals.import_new, plan.new.size, plan.new.size))
    if (plan.increased.isNotEmpty()) Text(pluralStringResource(R.plurals.import_increased, plan.increased.size, plan.increased.size))
    Text(pluralStringResource(R.plurals.import_pieces, plan.piecesToAdd, plan.piecesToAdd), style = MaterialTheme.typography.titleSmall)
    if (plan.decreased.isNotEmpty()) {
        Text(
            pluralStringResource(R.plurals.import_decreased, plan.decreased.size, plan.decreased.size),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (plan.skipped.isNotEmpty()) {
        Text(
            pluralStringResource(R.plurals.import_skipped, plan.skipped.size, plan.skipped.size),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    UnknownLines(R.plurals.import_unknown, plan.unknown)
    ApplyOrCancel(enabled = plan.piecesToAdd > 0, onApply, onCancel)
}

@Composable
private fun DetailPreview(plan: DetailPlan, onApply: () -> Unit, onCancel: () -> Unit) {
    val counts = plan.counts
    Text(stringResource(R.string.detail_title), style = MaterialTheme.typography.titleSmall)
    Text(plan.file, style = MaterialTheme.typography.bodySmall)
    if (counts.placed > 0) Text(pluralStringResource(R.plurals.detail_placed, counts.placed, counts.placed))
    if (counts.marked > 0) Text(pluralStringResource(R.plurals.detail_marked, counts.marked, counts.marked))
    if (counts.added > 0) Text(pluralStringResource(R.plurals.detail_added, counts.added, counts.added))
    Text(
        pluralStringResource(R.plurals.detail_already, counts.alreadyThere, counts.alreadyThere),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    UnknownLines(R.plurals.detail_unknown, plan.unknown)
    ApplyOrCancel(enabled = counts.changed > 0, onApply, onCancel)
}

/** Lignes non reprises : leur nombre, et la liste à la demande. */
@Composable
private fun UnknownLines(@PluralsRes label: Int, lines: List<String>) {
    if (lines.isEmpty()) return
    var shown by remember { mutableStateOf(false) }
    Text(pluralStringResource(label, lines.size, lines.size), color = MaterialTheme.colorScheme.error)
    TextButton(onClick = { shown = !shown }) {
        Text(stringResource(if (shown) R.string.import_hide else R.string.import_show))
    }
    if (shown) {
        lines.take(MAX_LISTED).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        if (lines.size > MAX_LISTED) Text("…", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ApplyOrCancel(enabled: Boolean, onApply: () -> Unit, onCancel: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onApply, enabled = enabled) { Text(stringResource(R.string.import_apply)) }
        OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.import_cancel)) }
    }
}

@Composable
private fun ImportAgain(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.import_again)) }
}

private const val MAX_LISTED = 50

/** Exécute une étape d'import hors du thread principal ; une erreur devient un message au lieu d'un plantage. */
private suspend fun failSafe(step: suspend () -> ImportState): ImportState = try {
    withContext(Dispatchers.IO) { step() }
} catch (e: CancellationException) {
    throw e
} catch (e: EurikException) {
    ImportState.Failed(e.message.orEmpty())
} catch (e: java.io.IOException) {
    ImportState.Failed(e.message.orEmpty(), readError = true)
} catch (e: Exception) {
    ImportState.Failed(e.message ?: e.javaClass.simpleName)
}

private fun read(context: Context, uri: Uri): ByteArray =
    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw java.io.IOException(uri.toString())

private fun displayName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: uri.lastPathSegment.orEmpty()
