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

/** Onglet Réglages : statistiques, variétés, clé Numista, import Eurik, version. */
@Composable
fun SettingsTab() {
    var stats by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = stats) { stats = false }
    if (stats) {
        StatsScreen(onBack = { stats = false })
        return
    }
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { stats = true }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.stats_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        HorizontalDivider()
        VariantsSetting()
        HorizontalDivider()
        NumistaKeySetting()
        HorizontalDivider()
        EurikImportView()
        HorizontalDivider()
        Text(stringResource(R.string.placeholder_settings), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.version, version), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    if (stored != null) {
        TextButton(onClick = { scope.launch { container.secrets.setNumistaKey("") } }) { Text(stringResource(R.string.numista_key_remove)) }
    }
    Text(
        stringResource(R.string.numista_requests, requests),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
