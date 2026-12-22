package fr.obole.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.currentMonth
import fr.obole.app.ui.stats.StatsScreen
import kotlinx.coroutines.launch

/** Onglet Réglages : statistiques, variétés, clé Numista et synchro, export et sauvegarde, import Eurik, version. */
@Composable
fun SettingsTab() {
    var stats by rememberSaveable { mutableStateOf(false) }
    var sync by rememberSaveable { mutableStateOf(false) }
    // Défilement des réglages gardé au retour des statistiques ou de la synchro (déclaré avant les retours anticipés)
    val screens = rememberSaveableStateHolder()
    BackHandler(enabled = stats || sync) { stats = false; sync = false }
    if (stats) {
        StatsScreen(onBack = { stats = false })
        return
    }
    if (sync) {
        NumistaSyncScreen(onBack = { sync = false })
        return
    }
    screens.SaveableStateProvider("settings") { SettingsList(onStats = { stats = true }, onSync = { sync = true }) }
}

@Composable
private fun SettingsList(onStats: () -> Unit, onSync: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenLink(stringResource(R.string.stats_title), onClick = onStats)
        HorizontalDivider()
        VariantsSetting()
        HorizontalDivider()
        NumistaKeySetting()
        ScreenLink(stringResource(R.string.sync_title), stringResource(R.string.sync_row_help), onClick = onSync)
        HorizontalDivider()
        BackupView()
        HorizontalDivider()
        EurikImportView()
        HorizontalDivider()
        Text(stringResource(R.string.version, version), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Ligne qui ouvre un écran de Réglages. */
@Composable
private fun ScreenLink(title: String, help: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/** Réglage : variétés comptées ou non dans les % de complétion. */
@Composable
private fun VariantsSetting() {
    val settings = LocalContext.current.appContainer.settings
    val include by settings.includeVariants.collectAsStateWithLifecycle(initialValue = false)
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.include_variants))
            Text(
                stringResource(R.string.include_variants_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = include, onCheckedChange = { scope.launch { settings.setIncludeVariants(it) } })
    }
}

/**
 * Clé de l'API Numista (recherche des autres pièces et billets) : masquée, jamais sauvegardée ; requêtes du mois
 * faites depuis le téléphone.
 */
@Composable
private fun NumistaKeySetting() {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    val stored by container.secrets.numistaKey.collectAsStateWithLifecycle(initialValue = null)
    val typed by container.secrets.storedNumistaKey.collectAsStateWithLifecycle(initialValue = null)
    val month = remember { currentMonth() }
    val requests by remember(month) { container.settings.numistaRequests(month) }.collectAsStateWithLifecycle(initialValue = 0)
    val key = rememberTextFieldState()

    Text(stringResource(R.string.numista_key_title), style = MaterialTheme.typography.titleSmall)
    Text(
        stringResource(if (stored == null) R.string.numista_key_missing else R.string.numista_key_set),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedSecureTextField(
            state = key,
            label = { Text(stringResource(R.string.numista_key_label)) },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = { scope.launch { container.secrets.setNumistaKey(key.text.toString()); key.clearText() } },
            enabled = key.text.isNotBlank(),
        ) {
            Text(stringResource(R.string.save))
        }
    }
    if (typed != null) {
        TextButton(onClick = { scope.launch { container.secrets.setNumistaKey("") } }) { Text(stringResource(R.string.numista_key_remove)) }
    }
    Text(
        stringResource(R.string.numista_requests, requests),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
