package ch.rolfwalker.hauszentrale.update

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

/**
 * In-app update card (APK from the GitHub releases). Checks at most every 6 hours; without [alwaysShow] it renders
 * nothing unless a newer APK exists or is being downloaded/installed.
 */
@Composable
fun UpdateSection(modifier: Modifier = Modifier, alwaysShow: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    LaunchedEffect(Unit) { Updater.check(ctx) }
    val canInstall = remember(tick) { Updater.canInstall(ctx) }
    val st = Updater.state
    val active = st is Updater.State.Available || st is Updater.State.Downloading || st is Updater.State.Installing || st is Updater.State.Failed
    if (!active && !alwaysShow) return

    fun start(r: Updater.Release) {
        if (!Updater.canInstall(ctx)) Updater.openInstallPermission(ctx) else scope.launch { Updater.downloadAndInstall(ctx, r) }
    }

    val highlight = st is Updater.State.Available
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (highlight) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = if (highlight) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.SystemUpdate, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Text("App-Update", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("Version ${Updater.currentVersion}", style = MaterialTheme.typography.bodySmall)
            }
            when (st) {
                is Updater.State.Available -> {
                    val r = st.release
                    Text("Neue Version verfügbar: ${r.name}", style = MaterialTheme.typography.titleSmall)
                    val mb = r.size.takeIf { it > 0 }?.let {
                        NumberFormat.getNumberInstance(Locale.forLanguageTag("de-CH")).apply { maximumFractionDigits = 1 }.format(it / 1_048_576.0) + " MB"
                    }
                    Text(listOfNotNull("Build ${r.versionCode}", mb).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    if (r.notes.isNotBlank()) Text(r.notes.trim().take(600), style = MaterialTheme.typography.bodyMedium)
                    if (!canInstall) Text(
                        "Android fragt einmalig, ob diese App Updates installieren darf. Erlauben und danach zurückkehren.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = { start(r) }) { Text(if (canInstall) "Herunterladen und installieren" else "Installation erlauben") }
                }
                is Updater.State.Downloading -> {
                    Text("Lade ${st.release.name} herunter …")
                    LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth())
                }
                is Updater.State.Installing -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Installiere … Bitte die Android-Abfrage bestätigen.")
                }
                is Updater.State.Failed -> {
                    Text(st.message, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { start(st.release) }) { Text("Erneut versuchen") }
                }
                is Updater.State.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Suche nach Updates …")
                }
                else -> {
                    Text("Diese Version ist aktuell.", style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = { scope.launch { Updater.check(ctx, force = true) } }) { Text("Nach Update suchen") }
                }
            }
        }
    }
}
