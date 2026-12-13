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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.obole.app.R
import fr.obole.app.data.db.CoinEntity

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
                Tab.Euro -> {
                    CatalogSummaryView(CoinEntity.KIND_REGULAR)
                    Placeholder(R.string.placeholder_euro)
                }
                Tab.Commemo -> {
                    CatalogSummaryView(CoinEntity.KIND_COMMEMORATIVE)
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
    EurikImportView()
    Placeholder(R.string.placeholder_settings)
    Text(
        stringResource(R.string.version, version),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
