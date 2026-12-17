package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.apps.AppRepo
import ch.rolfwalker.hauszentrale.apps.TvApp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.ui.theme.Hz

@Composable
fun AllAppsScreen(apps: List<TvApp>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var menuFor by remember { mutableStateOf<TvApp?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    val visible = apps.filter { showHidden || it.packageName !in Settings.hiddenApps }
    Page("Alle Apps", onBack, tv = true) {
        Text("OK gedrückt halten: zu den Favoriten, ausblenden, App-Info", fontSize = 11.sp, color = Hz.muted)
        LazyVerticalGrid(
            GridCells.Fixed(6), contentPadding = PaddingValues(vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(visible, key = { it.packageName }) { app ->
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    AppTile(app, Modifier.fillMaxWidth(), onFocus = {}, onClick = { AppRepo.launch(ctx, app) }, onLongClick = { menuFor = app }, showLabel = false)
                    Text(
                        (if (app.packageName in Settings.favorites) "★ " else "") + app.label + (if (app.packageName in Settings.hiddenApps) " (ausgeblendet)" else ""),
                        fontSize = 10.sp, color = Hz.text.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (Settings.hiddenApps.isNotEmpty()) item {
                ActionButton(if (showHidden) "Ausgeblendete verbergen" else "Ausgeblendete zeigen (${Settings.hiddenApps.size})", { showHidden = !showHidden })
            }
        }
    }
    menuFor?.let { AppMenu(it, isFavorite = false, onDismiss = { menuFor = null }) }
}
