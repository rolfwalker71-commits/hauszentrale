package ch.rolfwalker.hauszentrale

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import ch.rolfwalker.hauszentrale.home.ShiftArt

/** Share target: a Shiftplanner backup shared to the Hauszentrale brings in the shift pictures. */
class ShiftImportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val uri = (intent?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)) ?: intent?.data
        val msg = runCatching {
            val text = contentResolver.openInputStream(uri ?: error("Keine Datei"))!!.use { it.readBytes().toString(Charsets.UTF_8) }
            val (n, pics) = ShiftArt.importBackup(text)
            "Schichtbilder übernommen: $n Schichtarten, $pics mit Bild. Mit «Übertragen» auf die Boxen geben."
        }.getOrElse { "Nicht übernommen: " + (it.message ?: "Fehler") }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }
}
