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
import fr.obole.app.data.eurik.EurikException
import fr.obole.app.data.eurik.ImportPlan
import fr.obole.app.data.eurik.ImportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** État de l'écran d'import : rien, lecture en cours, aperçu à confirmer, résultat, ou erreur. */
private sealed interface ImportState {
    data object Idle : ImportState
    data object Working : ImportState
    data class Preview(val plan: ImportPlan) : ImportState
    data class Done(val result: ImportResult) : ImportState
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
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ImportState>(ImportState.Idle) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        state = ImportState.Working
        scope.launch {
            state = try {
                withContext(Dispatchers.IO) {
                    val parser = importer.parser()
                    val files = uris.map { uri -> parser.parse(displayName(context, uri), read(context, uri)) }
                    ImportState.Preview(importer.plan(files))
                }
            } catch (e: EurikException) {
                ImportState.Failed(e.message.orEmpty())
            } catch (e: java.io.IOException) {
                ImportState.Failed(e.message.orEmpty(), readError = true)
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
                    onApply = {
                        state = ImportState.Working
                        scope.launch {
                            state = ImportState.Done(withContext(Dispatchers.IO) { importer.apply(current.plan) })
                        }
                    },
                    onCancel = { state = ImportState.Idle },
                )
                is ImportState.Done -> {
                    Text(
                        pluralStringResource(R.plurals.import_done, current.result.pieces, current.result.pieces, current.result.lines),
                    )
                    TextButton(onClick = { state = ImportState.Idle }) { Text(stringResource(R.string.import_again)) }
                }
                is ImportState.Failed -> {
                    val message = if (current.readError) stringResource(R.string.import_read_error, current.message) else current.message
                    Text(message, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { state = ImportState.Idle }) { Text(stringResource(R.string.import_again)) }
                }
            }
        }
    }
}

@Composable
private fun PlanPreview(plan: ImportPlan, onApply: () -> Unit, onCancel: () -> Unit) {
    var showUnknown by remember { mutableStateOf(false) }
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
    if (plan.unknown.isNotEmpty()) {
        Text(
            pluralStringResource(R.plurals.import_unknown, plan.unknown.size, plan.unknown.size),
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = { showUnknown = !showUnknown }) {
            Text(stringResource(if (showUnknown) R.string.import_hide else R.string.import_show))
        }
        if (showUnknown) {
            plan.unknown.take(MAX_LISTED).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            if (plan.unknown.size > MAX_LISTED) Text("…", style = MaterialTheme.typography.bodySmall)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onApply, enabled = plan.piecesToAdd > 0) { Text(stringResource(R.string.import_apply)) }
        OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.import_cancel)) }
    }
}

private const val MAX_LISTED = 50

private fun read(context: Context, uri: Uri): ByteArray =
    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw java.io.IOException(uri.toString())

private fun displayName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: uri.lastPathSegment.orEmpty()
