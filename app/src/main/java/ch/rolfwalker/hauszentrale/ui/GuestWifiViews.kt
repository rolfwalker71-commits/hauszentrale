package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Fritz
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Escape for the WIFI: QR format (backslash, semicolon, comma, colon, quote). */
private fun wifiEscape(s: String) = buildString { s.forEach { c -> if (c in "\\;,:\"") append('\\'); append(c) } }

/** QR code a phone camera understands as "join this WLAN". One pixel per module; the image is scaled up sharp. */
fun wifiQr(ssid: String, pass: String?): ImageBitmap {
    val text = "WIFI:T:${if (pass == null) "nopass" else "WPA"};S:${wifiEscape(ssid)};" + (pass?.let { "P:${wifiEscape(it)};" } ?: "") + ";"
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.CHARACTER_SET to "UTF-8"))
    val bmp = android.graphics.Bitmap.createBitmap(m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888)
    for (y in 0 until m.height) for (x in 0 until m.width) bmp.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    return bmp.asImageBitmap()
}

private sealed interface Guest {
    data object Loading : Guest
    data class Ready(val ssid: String, val pass: String?, val on: Boolean?) : Guest
    data class Failed(val why: String) : Guest
}

/**
 * Guest WLAN as a QR code to scan. Name and password come from the settings if typed in there,
 * otherwise from the Fritzbox (needs its login).
 */
@Composable
fun GuestWifiDialog(onDismiss: () -> Unit) {
    var st by remember { mutableStateOf<Guest>(Guest.Loading) }
    var showPass by remember { mutableStateOf(false) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        val manual = Settings.guestSsid.trim()
        st = if (manual.isNotEmpty()) Guest.Ready(manual, Secrets.get(Secrets.GUEST_WIFI)?.takeIf { it.isNotEmpty() }, null)
        else if (!Fritz.hasLogin) Guest.Failed("Kein Gäste-WLAN eingetragen. In den Einstellungen unter «Gäste-WLAN» Name und Passwort eintragen oder einen Fritzbox-Benutzer hinterlegen.")
        else runCatching { Fritz.guestCredentials() }.fold(
            { (ssid, pass, on) -> if (ssid.isBlank()) Guest.Failed("Die Fritzbox meldet kein Gäste-WLAN.") else Guest.Ready(ssid, pass, on) },
            { Guest.Failed("${(it.message ?: "Fritzbox nicht lesbar").removePrefix("Fritzbox: ").replaceFirstChar { c -> c.uppercase() }}. Name und Passwort lassen sich auch in den Einstellungen eintragen.") },
        )
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(560.dp).background(Color(0xF2161B23), RoundedCornerShape(18.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(18.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Gäste-WLAN", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Hz.text)
            when (val s = st) {
                Guest.Loading -> Text("Wird von der Fritzbox gelesen …", fontSize = 13.sp, color = Hz.muted)
                is Guest.Failed -> Text(s.why, fontSize = 13.sp, color = Hz.warnText)
                is Guest.Ready -> Row(verticalAlignment = Alignment.CenterVertically) {
                    val qr = remember(s) { wifiQr(s.ssid, s.pass) }
                    Box(Modifier.background(Color.White, RoundedCornerShape(10.dp)).padding(6.dp)) {
                        Image(qr, "QR-Code Gäste-WLAN", Modifier.size(250.dp), filterQuality = FilterQuality.None)
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Kamera auf den Code richten, dann verbindet sich das Handy von selbst.", fontSize = 12.sp, color = Hz.muted)
                        Text("Netz", fontSize = 10.sp, color = Hz.faint)
                        Text(s.ssid, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Hz.text)
                        Text("Passwort", fontSize = 10.sp, color = Hz.faint)
                        Text(
                            when { s.pass == null -> "offen, ohne Passwort"; showPass -> s.pass; else -> "••••••••" },
                            fontSize = 16.sp, fontFamily = FontFamily.Monospace, color = Hz.text,
                        )
                        if (s.on == false) Text("Das Gäste-WLAN ist im Moment ausgeschaltet (Netzwerk-Seite → Gäste-WLAN).", fontSize = 11.sp, color = Hz.warnText)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Schliessen", onDismiss, Modifier.focusRequester(fr), primary = true)
                if ((st as? Guest.Ready)?.pass != null) ActionButton(if (showPass) "Passwort verbergen" else "Passwort zeigen", { showPass = !showPass })
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
}
