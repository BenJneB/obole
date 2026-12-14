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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.obole.app.data.db.ObjectType
import fr.obole.app.ui.commemo.CommemoTab
import fr.obole.app.ui.euro.EuroTab
import fr.obole.app.ui.objects.ObjectsTab

/**
 * Racine de l'interface : 5 onglets (navigation simple, sans bibliothèque, comme FreeDrop).
 * Le retour reste d'abord à l'onglet courant (fiche → liste, pays → liste des pays...) : ses BackHandler sont
 * composés après celui-ci, donc prioritaires.
 * Le retour depuis un autre onglet ramène à l'onglet Euro avant de quitter l'appli.
 */
@Composable
fun AppRoot() {
    var tabName by rememberSaveable { mutableStateOf(Tab.Default.name) }
    val tab = Tab.fromName(tabName)
    val stateHolder = rememberSaveableStateHolder()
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
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(tab.title), style = MaterialTheme.typography.titleLarge)
            // Chaque onglet garde son état (fiche en cours, filtres, pays ouvert) quand on passe à un autre
            stateHolder.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.Euro -> EuroTab()
                    Tab.Commemo -> CommemoTab()
                    Tab.Coins -> ObjectsTab(ObjectType.COIN)
                    Tab.Banknotes -> ObjectsTab(ObjectType.BANKNOTE)
                    Tab.Settings -> SettingsTab()
                }
            }
        }
    }
}
