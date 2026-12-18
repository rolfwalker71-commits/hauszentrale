package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Mountains
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.text.NumberFormat
import java.util.Locale

/** Colours of the European avalanche danger scale. */
fun avalancheColor(l: Int) = when (l) { 1 -> Color(0xFF7CC86A); 2 -> Color(0xFFF2D43A); 3 -> Color(0xFFF29A3A); 4 -> Color(0xFFE5484D); 5 -> Color(0xFFB0203A); else -> Hz.muted }
fun levelColor(l: Int) = when (l) { 3 -> Hz.warn; 2 -> Hz.accent; 1 -> Color(0xFFE8C16A); else -> Hz.okText }

private val chf = NumberFormat.getNumberInstance(Locale("de", "CH")).apply { maximumFractionDigits = 1 }

/** Tiles in rows (inside a scrolling column, where a lazy grid cannot be used). */
@Composable
fun TileRows(tv: Boolean, tiles: List<Pair<Int, @Composable () -> Unit>>) {
    val cols = if (tv) 4 else 2
    val rows = mutableListOf<MutableList<Pair<Int, @Composable () -> Unit>>>()
    var used = cols
    tiles.forEach { t ->
        val span = t.first.coerceAtMost(cols)
        if (used + span > cols) { rows += mutableListOf<Pair<Int, @Composable () -> Unit>>(); used = 0 }
        rows.last() += span to t.second; used += span
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 8.dp)) {
        rows.forEach { r ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 8.dp)) {
                r.forEach { (span, c) -> Box(Modifier.weight(span.toFloat())) { c() } }
                val rest = cols - r.sumOf { it.first }
                if (rest > 0) Spacer(Modifier.weight(rest.toFloat()))
            }
        }
    }
}

/** Mountains of Uri on the weather page: avalanches, snow, ski area, pollen and UV. */
@Composable
fun MountainSection(tv: Boolean) {
    val st by Mountains.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (System.currentTimeMillis() - st.updatedAt > 10 * 60_000L) Mountains.refresh() }
    if (st.updatedAt == 0L) { Text("Berge Uri: wird geladen …", fontSize = 11.sp, color = Hz.muted); return }

    if (st.avalanches.isNotEmpty()) {
        SectionTitle("Lawinengefahr Uri (SLF)" + (st.avalanches.firstOrNull()?.until?.let { " · gültig bis " + Fmt.dateTime(java.time.LocalDateTime.ofInstant(it, java.time.ZoneId.systemDefault())) } ?: ""))
        TileRows(tv, st.avalanches.map { a ->
            1 to @Composable {
                val c = avalancheColor(a.level)
                Tile(tv, accent = if (a.level >= 3) c else null) {
                    Text(a.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BigNumber("${a.level}${a.sub ?: ""}", c, 26)
                        Spacer(Modifier.width(8.dp))
                        Text(Mountains.levelName(a.level), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c)
                    }
                    TileLine(a.problems.joinToString(", ").ifBlank { "–" })
                    a.above?.let { TileLine("vor allem über $it m", Hz.faint) }
                }
            }
        })
    }

    if (st.snow.isNotEmpty()) {
        SectionTitle("Schneehöhe (SLF-Messstationen)")
        TileRows(tv, st.snow.map { s ->
            1 to @Composable {
                Tile(tv) {
                    TileTitle(s.name, null, "${s.elevation} m")
                    BigNumber(s.depth?.let { "$it cm" } ?: "–", size = 24)
                    TileLine(listOfNotNull(
                        s.change24?.let { if (it > 0) "+$it cm in 24 h" else if (it < 0) "$it cm in 24 h" else "unverändert" },
                        s.temp?.let { chf.format(it) + " °C" },
                    ).joinToString(" · "), if ((s.change24 ?: 0) >= 10) Hz.blue else Hz.muted)
                }
            }
        })
    }

    st.ski?.let { k ->
        SectionTitle("Skigebiet " + k.name + (k.updated?.let { " · Stand " + it.replace('T', ' ').take(16).let { s -> runCatching { java.time.LocalDateTime.parse(s.replace(' ', 'T')).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")) }.getOrDefault(s) } } ?: ""))
        TileRows(tv, listOf(
            1 to @Composable { KpiTile(tv, "Anlagen offen", "${k.liftsOpen} / ${k.lifts}", if (k.liftsOpen == 0) "alles zu" else null, color = if (k.liftsOpen > 0) Hz.okText else Hz.muted) },
            1 to @Composable { KpiTile(tv, "Pisten offen", "${k.slopesOpen} / ${k.slopes}", null, color = if (k.slopesOpen > 0) Hz.okText else Hz.muted) },
            2 to @Composable {
                Tile(tv) {
                    Text("Offene Anlagen", fontSize = 10.5.sp, color = Hz.muted)
                    TileLine(k.openLifts.joinToString(", ").ifBlank { "keine" }, Hz.text, 4)
                }
            },
        ))
    }

    st.air?.let { a ->
        SectionTitle("Pollen, UV und Luft (" + ch.rolfwalker.hauszentrale.data.Settings.weatherName + ")")
        val tiles = mutableListOf<Pair<Int, @Composable () -> Unit>>()
        a.uvMax?.let { uv -> tiles += 1 to @Composable { KpiTile(tv, "UV-Index heute", chf.format(uv), Mountains.uvWord(uv) + (a.uvNow?.let { " · jetzt " + chf.format(it) } ?: ""), color = if (uv >= 6) Hz.warnText else if (uv >= 3) Hz.accent else Hz.text) } }
        a.aqi?.let { q -> tiles += 1 to @Composable { KpiTile(tv, "Luftqualität (EAQI)", "$q", when { q <= 20 -> "sehr gut"; q <= 40 -> "gut"; q <= 60 -> "mässig"; q <= 80 -> "schlecht"; else -> "sehr schlecht" }, color = if (q > 60) Hz.warnText else Hz.okText) } }
        tiles += 2 to @Composable {
            Tile(tv) {
                Text("Pollen", fontSize = 10.5.sp, color = Hz.muted)
                a.pollen.forEach { (n, v) ->
                    val l = Mountains.pollenLevel(n, v)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(levelColor(l), 7.dp); Spacer(Modifier.width(7.dp))
                        Text(n, fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f))
                        Text(Mountains.pollenWord(l) + if (v >= 1) " · ${Math.round(v)}/m³" else "", fontSize = 11.sp, color = if (l >= 2) levelColor(l) else Hz.muted)
                    }
                }
            }
        }
        TileRows(tv, tiles)
    }
    Text("Daten: SLF (Lawinenbulletin, IMIS-Stationen), Pistenplan Andermatt-Sedrun-Disentis, Open-Meteo (Pollen, UV, Luft). Stand ${Fmt.ago(st.updatedAt)}" + (st.error?.let { " · $it" } ?: ""), fontSize = 10.sp, color = Hz.faint)
}
