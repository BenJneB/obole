package fr.obole.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.backup.BackupSettings
import fr.obole.app.data.backup.RestorePlan
import fr.obole.app.data.backup.backupDue
import fr.obole.app.data.backup.daysSince
import fr.obole.app.data.export.exportFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId

private sealed interface BackupState {
    data object Idle : BackupState
    data object Working : BackupState
    /** Message de réussite : ressource et ses arguments (résolus à l'affichage). */
    data class Done(val message: Int, val args: List<Any> = emptyList(), val plural: Int? = null) : BackupState
    data class Failed(val message: String) : BackupState
    data class Confirm(val plan: RestorePlan, val uri: Uri) : BackupState
}

/**
 * Réglages → « Export et sauvegarde » (phase A6) : export CSV / JSON et sauvegarde ZIP via « Enregistrer sous »
 * (Drive, Téléchargements…), restauration depuis un ZIP après confirmation, rappel au-delà de 30 jours.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupView() {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<BackupState>(BackupState.Idle) }
    val lastBackup by container.settings.lastBackup.collectAsStateWithLifecycle(initialValue = null)
    val items by remember { container.database.exportDao().itemCount() }.collectAsStateWithLifecycle(initialValue = 0)
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }

    fun run(action: suspend () -> BackupState) {
        state = BackupState.Working
        scope.launch {
            state = try {
                action()
            } catch (e: IOException) {
                BackupState.Failed(e.message ?: e.toString())
            }
        }
    }

    suspend fun output(uri: Uri, write: suspend (OutputStream) -> Unit) {
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri)?.use { write(it) } ?: throw IOException("Fichier impossible à créer.")
        }
    }

    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let {
            run {
                output(it) { out -> withContext(Dispatchers.IO) { container.export.writeCsv(out.writer()) } }
                BackupState.Done(R.string.export_done)
            }
        }
    }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let {
            run {
                output(it) { out -> withContext(Dispatchers.IO) { container.export.writeJson(out.writer()) } }
                BackupState.Done(R.string.export_done)
            }
        }
    }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let {
            run {
                val settings = BackupSettings(includeVariants = container.settings.includeVariants.first())
                var photos = 0
                output(it) { out -> photos = container.backup.write(out, settings, version) }
                container.settings.setLastBackup(System.currentTimeMillis())
                BackupState.Done(R.plurals.backup_done, listOf(photos), plural = photos)
            }
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            run {
                container.awaitCatalog() // premier lancement : les pièces sont retrouvées par leur clé du catalogue
                BackupState.Confirm(container.backup.plan { context.contentResolver.openInputStream(it) }, it)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.titleSmall)
        val now = System.currentTimeMillis()
        val due = backupDue(lastBackup, items, now)
        Text(
            when (val last = lastBackup) {
                null -> stringResource(R.string.backup_never)
                else -> daysSince(last, now).toInt().let { days ->
                    if (days == 0) stringResource(R.string.backup_today) else pluralStringResource(R.plurals.backup_last, days, days)
                }
            } + if (due) " " + stringResource(R.string.backup_reminder) else "",
            style = MaterialTheme.typography.bodySmall,
            color = if (due) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val idle = state !is BackupState.Working
            Button(onClick = { zip.launch(exportFileName("zip")) }, enabled = idle) { Text(stringResource(R.string.backup_zip)) }
            OutlinedButton(onClick = { csv.launch(exportFileName("csv")) }, enabled = idle) { Text(stringResource(R.string.export_csv)) }
            OutlinedButton(onClick = { json.launch(exportFileName("json")) }, enabled = idle) { Text(stringResource(R.string.export_json)) }
            OutlinedButton(onClick = { restore.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }, enabled = idle) {
                Text(stringResource(R.string.restore))
            }
        }
        Text(stringResource(R.string.backup_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (val current = state) {
            BackupState.Working -> LinearProgressIndicator(Modifier)
            is BackupState.Done -> Text(
                if (current.plural != null) pluralStringResource(current.message, current.plural, *current.args.toTypedArray())
                else stringResource(current.message, *current.args.toTypedArray()),
                color = MaterialTheme.colorScheme.primary,
            )
            is BackupState.Failed -> Text(current.message, color = MaterialTheme.colorScheme.error)
            else -> Unit
        }
    }

    (state as? BackupState.Confirm)?.let { confirm ->
        val plan = confirm.plan
        val date = Instant.ofEpochMilli(plan.backup.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
        AlertDialog(
            onDismissRequest = { state = BackupState.Idle },
            title = { Text(stringResource(R.string.restore_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.restore_summary, date.toString(), plan.backup.items.size, plan.pieces, plan.photoFiles))
                    if (plan.unknownCoins > 0) Text(stringResource(R.string.restore_unknown, plan.unknownCoins), color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.restore_warning), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    run {
                        val restored = container.backup.restore { context.contentResolver.openInputStream(confirm.uri) }
                        container.settings.setIncludeVariants(restored.settings.includeVariants)
                        container.settings.setLastBackup(restored.createdAt)
                        BackupState.Done(R.string.restore_done, listOf(restored.items.size, restored.photos.size))
                    }
                }) { Text(stringResource(R.string.restore_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { state = BackupState.Idle }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

