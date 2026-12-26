package fr.obole.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.numista.NumistaException
import fr.obole.app.data.numista.NumistaObjectType
import fr.obole.app.data.numista.NumistaQuota
import fr.obole.app.data.numista.NumistaType
import fr.obole.app.data.numista.PushLine
import fr.obole.app.data.numista.PushPlan
import fr.obole.app.data.numista.SyncBlocked
import fr.obole.app.data.numista.Unlinked
import fr.obole.app.data.numista.UnlinkedReason
import fr.obole.app.ui.objects.ResultRow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Résultat d'un envoi : null = réussi, sinon le message d'erreur. */
private typealias SendResult = String?

/**
 * Réglages → « Synchro Numista » (A7) : compare ma collection avec celle de Numista, puis ajoute ce qui manque, une
 * ligne à la fois (premier essai) ou tout ; ajout seulement. Les pièces du catalogue sans fiche se relient par une
 * recherche.
 */
@Composable
fun NumistaSyncScreen(onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    val hasKey by remember { container.secrets.numistaKey.map { it != null } }.collectAsStateWithLifecycle(initialValue = null)
    var plan by remember { mutableStateOf<PushPlan?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val results = remember { mutableStateMapOf<Int, SendResult>() }
    var sending by remember { mutableStateOf<Job?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf<Unlinked?>(null) }
    val used = numistaRequestsThisMonth()
    val guard = rememberQuotaGuard()
    val linkedText = stringResource(R.string.sync_linked)

    fun readPlan() {
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                plan = container.numistaSync.prepare { done, total -> progress = done to total }
                results.clear()
            } catch (e: NumistaException) {
                error = e.message
            } catch (e: SyncBlocked) {
                error = e.message
            } finally {
                busy = false
                progress = null
            }
        }
    }

    fun compare() {
        scope.launch { guard(container.numistaSync.prepareCost(), ::readPlan) }
    }

    /** Envoie les lignes [indices] l'une après l'autre ; s'arrête sur une erreur qui toucherait aussi les suivantes. */
    fun send(lines: List<PushLine>, indices: List<Int>) {
        sending = scope.launch {
            try {
                for ((n, index) in indices.withIndex()) {
                    progress = n to indices.size
                    try {
                        container.numistaSync.send(lines[index])
                        results[index] = null
                    } catch (e: NumistaException.Http) {
                        results[index] = e.message ?: e.toString()
                    } catch (e: NumistaException) {
                        results[index] = e.message ?: e.toString()
                        error = e.message
                        break
                    }
                }
            } finally {
                progress = null
                sending = null
            }
        }
    }

    val current = plan
    val pending = current?.lines?.indices?.filter { it !in results || results[it] != null }.orEmpty()
    val working = busy || sending != null

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton(onClick = onBack) { Text(stringResource(R.string.back_settings)) }
            Text(stringResource(R.string.sync_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.sync_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (hasKey == false) {
            item { Text(stringResource(R.string.sync_no_key), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            return@LazyColumn
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (current == null) {
                    Button(onClick = ::compare, enabled = !working && hasKey == true) { Text(stringResource(R.string.sync_compare)) }
                } else {
                    OutlinedButton(onClick = ::compare, enabled = !working) { Text(stringResource(R.string.sync_compare_again)) }
                    if (pending.isNotEmpty()) {
                        Button(onClick = { confirmAll = true }, enabled = !working) { Text(stringResource(R.string.sync_send_all)) }
                    }
                }
                sending?.let { job -> TextButton(onClick = { job.cancel() }) { Text(stringResource(R.string.sync_stop)) } }
            }
            progress?.let { (done, total) ->
                Text(stringResource(if (busy) R.string.sync_issues_progress else R.string.sync_sending, done, total), style = MaterialTheme.typography.bodySmall)
            }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        }
        if (current == null) return@LazyColumn

        item { Summary(current, results) }
        if (current.unlinked.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.sync_unlinked, current.unlinked.sumOf { it.quantity }),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(current.unlinked) { unlinked ->
                UnlinkedRow(unlinked, enabled = !working, onLink = { linking = unlinked })
                HorizontalDivider()
            }
        }
        if (current.yearsToFill.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.sync_years_to_fill, current.yearsToFill.sumOf { it.quantity }),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(stringResource(R.string.sync_years_to_fill_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(current.yearsToFill) { fill ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("${fill.label} × ${fill.quantity}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.sync_fill_detail, fill.typeId, fill.issueId),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }
        }
        if (current.lines.isNotEmpty()) {
            item {
                Text(stringResource(R.string.sync_lines), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                if (results.isEmpty()) {
                    Text(stringResource(R.string.sync_first_tip), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            itemsIndexed(current.lines) { index, line ->
                LineRow(
                    line,
                    result = if (index in results) results[index] ?: "" else null,
                    enabled = !working && (index !in results || results[index] != null),
                    onSend = { send(current.lines, listOf(index)) },
                )
                HorizontalDivider()
            }
        }
    }

    if (confirmAll && current != null) {
        val lines = pending.map { current.lines[it] }
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text(stringResource(R.string.sync_confirm_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.sync_confirm_text, lines.size, lines.sumOf { it.quantity }))
                    if (NumistaQuota.isHigh(used, lines.size)) Text(quotaWarning(used, lines.size), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = { confirmAll = false; send(current.lines, pending) }) { Text(stringResource(R.string.sync_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    linking?.let { unlinked ->
        LinkDialog(
            unlinked,
            onPick = { type ->
                scope.launch {
                    container.numistaSync.link(unlinked.coinKey ?: return@launch, type.id, type.title)
                    linking = null
                    notice = linkedText
                }
            },
            onDismiss = { linking = null },
        )
    }
}

@Composable
private fun Summary(plan: PushPlan, results: Map<Int, SendResult>) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (plan.lines.isEmpty()) {
            Text(stringResource(R.string.sync_nothing), color = MaterialTheme.colorScheme.primary)
        } else {
            Text(stringResource(R.string.sync_to_send, plan.pieces, plan.lines.size), style = MaterialTheme.typography.titleSmall)
        }
        Text(stringResource(R.string.sync_already, plan.already), color = muted)
        if (plan.onlyOnNumista > 0) Text(stringResource(R.string.sync_only_numista, plan.onlyOnNumista), color = muted)
        if (plan.withoutIssue > 0) Text(stringResource(R.string.sync_without_issue, plan.withoutIssue), color = muted)
        Text(stringResource(R.string.sync_requests, plan.requestsUsed), style = MaterialTheme.typography.bodySmall, color = muted)
        if (results.isNotEmpty()) {
            Text(
                stringResource(R.string.sync_sent_summary, results.count { it.value == null }, results.count { it.value != null }),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** [result] : null = pas encore envoyée, "" = envoyée, sinon l'erreur. */
@Composable
private fun LineRow(line: PushLine, result: String?, enabled: Boolean, onSend: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(line.label, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(
                    R.string.sync_line_detail,
                    line.typeId,
                    line.issueId?.let { stringResource(R.string.sync_issue, it) } ?: stringResource(R.string.sync_no_issue),
                    line.grade ?: stringResource(R.string.sync_no_grade),
                    line.quantity,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!result.isNullOrEmpty()) Text(result, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.width(8.dp))
        if (result == "") {
            Text(stringResource(R.string.sync_sent), color = MaterialTheme.colorScheme.primary)
        } else {
            TextButton(onClick = onSend, enabled = enabled) { Text(stringResource(R.string.sync_send_one)) }
        }
    }
}

@Composable
private fun UnlinkedRow(unlinked: Unlinked, enabled: Boolean, onLink: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${unlinked.label} × ${unlinked.quantity}", style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(
                    when (unlinked.reason) {
                        UnlinkedReason.NO_TYPE -> R.string.sync_reason_no_type
                        UnlinkedReason.SEVERAL_TYPES -> R.string.sync_reason_several
                        UnlinkedReason.NO_NUMISTA_ID -> R.string.sync_reason_no_id
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (unlinked.coinKey != null) TextButton(onClick = onLink, enabled = enabled) { Text(stringResource(R.string.sync_link)) }
    }
}

/** Recherche Numista (1 requête par recherche nouvelle) pour relier une pièce du catalogue à une fiche. */
@Composable
private fun LinkDialog(unlinked: Unlinked, onPick: (NumistaType) -> Unit, onDismiss: () -> Unit) {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(unlinked.query.orEmpty()) }
    var found by remember { mutableStateOf<List<NumistaType>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun search() {
        if (query.isBlank() || busy) return
        busy = true
        error = null
        scope.launch {
            try {
                found = container.numista.search(query, NumistaObjectType.COINS)
            } catch (e: NumistaException) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sync_link_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(unlinked.label, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    trailingIcon = { TextButton(onClick = ::search, enabled = query.isNotBlank() && !busy) { Text(stringResource(R.string.search)) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                found?.let { list ->
                    if (list.isEmpty()) Text(stringResource(R.string.numista_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(list, key = { it.id }) { type ->
                            ResultRow(type, round = true, onClick = { onPick(type) })
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
