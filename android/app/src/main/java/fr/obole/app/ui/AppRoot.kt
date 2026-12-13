package fr.obole.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.appContainer
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.obole.app.R
import fr.obole.app.ui.euro.EuroTab

/**
 * Racine de l'interface : 5 onglets (navigation simple, sans bibliothèque, comme FreeDrop).
 * Le retour depuis un autre onglet ramène à l'onglet Euro avant de quitter l'appli.
 */
@Composable
fun AppRoot() {
    var tabName by rememberSaveable { mutableStateOf(Tab.Default.name) }
    val tab = Tab.fromName(tabName)
    BackHandler(enabled = tab != Tab.Default) { tabName = Tab.Default.name }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == tab,
                        onClick = { tabName = item.name },
                        icon = { Text(item.glyph, fontSize = 22.sp) },
                        label = { Text(stringResource(item.label)) },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(tab.title), style = MaterialTheme.typography.headlineSmall)
            when (tab) {
                Tab.Euro -> EuroTab()
                Tab.Commemo -> {
                    CommemorativeSummaryView()
                    Placeholder(R.string.placeholder_commemo)
                }
                Tab.Coins -> Placeholder(R.string.placeholder_coins)
                Tab.Banknotes -> Placeholder(R.string.placeholder_banknotes)
                Tab.Settings -> SettingsPlaceholder()
            }
        }
    }
}

@Composable
private fun Placeholder(text: Int) {
    Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SettingsPlaceholder() {
    val context = LocalContext.current
    val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    VariantsSetting()
    EurikImportView()
    Placeholder(R.string.placeholder_settings)
    Text(
        stringResource(R.string.version, version),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
