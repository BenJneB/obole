package fr.obole.app.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.currentMonth
import fr.obole.app.data.numista.NumistaQuota
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Requêtes Numista faites depuis ce téléphone ce mois-ci. */
@Composable
fun numistaRequestsThisMonth(): Int {
    val settings = LocalContext.current.appContainer.settings
    val month = currentMonth()
    val requests by remember(month) { settings.numistaRequests(month) }.collectAsStateWithLifecycle(initialValue = 0)
    return requests
}

/** Texte d'alerte avant [planned] requêtes de plus. */
@Composable
fun quotaWarning(used: Int, planned: Int): String =
    stringResource(R.string.quota_warning, planned, used, NumistaQuota.MONTHLY)

private class PendingOperation(val used: Int, val planned: Int, val action: () -> Unit)

/**
 * Garde du quota : `guard(planned) { action }` lance l'action, après accord si ses [planned] requêtes au plus
 * dépassent le seuil d'alerte. Le compteur est lu au moment du clic.
 */
@Composable
fun rememberQuotaGuard(): (planned: Int, action: () -> Unit) -> Unit {
    val settings = LocalContext.current.appContainer.settings
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<PendingOperation?>(null) }
    pending?.let {
        QuotaDialog(it.used, it.planned, onConfirm = { pending = null; it.action() }, onDismiss = { pending = null })
    }
    return remember(settings, scope) {
        { planned, action ->
            scope.launch {
                val used = settings.numistaRequests(currentMonth()).first()
                if (NumistaQuota.isHigh(used, planned)) pending = PendingOperation(used, planned, action) else action()
            }
        }
    }
}

@Composable
private fun QuotaDialog(used: Int, planned: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.quota_title)) },
        text = { Text(quotaWarning(used, planned)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.quota_continue)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
