package ch.rolfwalker.hauszentrale.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Paperless
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale

private val nf: NumberFormat = NumberFormat.getIntegerInstance(Locale.forLanguageTag("de-CH"))

/** Bottom chip: "Paperless · 1'234 · 3 im Eingang". */
fun paperlessChip(st: Paperless.State): Pair<String, Boolean?>? {
    if (!st.configured) return null
    val s = st.stats ?: return (if (st.error != null) "Paperless: ${st.error}" else "Paperless: lädt …") to (if (st.error != null) false else null)
    return ("Paperless · ${nf.format(s.total)}" + (s.inbox?.takeIf { it > 0 }?.let { " · $it im Eingang" } ?: "")) to true
}

private fun mimeText(m: String) = when {
    m.contains("pdf") -> "PDF"; m.startsWith("image/") -> "Bild " + m.substringAfter('/').uppercase()
    m.contains("word") || m.contains("officedocument") -> "Office"; m.startsWith("text/") -> "Text"; m.contains("message") -> "E-Mail"
    else -> m.substringAfter('/')
}

private fun addedText(iso: String?): String? = iso?.let {
    runCatching {
        val t = java.time.OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime()
        "%02d.%02d.%d %s".format(t.dayOfMonth, t.monthValue, t.year, Fmt.time(t))
    }.getOrNull()
}

/** Numbers for everyone; titles, thumbnails and the documents only with the code. */
@Composable
fun PaperlessScreen(tv: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) { Paperless.acquireView(); onDispose { Paperless.releaseView(); Paperless.clearCache(ctx) } }
    val st by Paperless.state.collectAsStateWithLifecycle()
    var unlocked by remember { mutableStateOf(Paperless.unlocked()) }
    var askCode by remember { mutableStateOf(false) }
    var docs by remember { mutableStateOf<List<Paperless.Doc>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf<Paperless.Doc?>(null) }
    val first = remember { FocusRequester() }

    // lock again after five quiet minutes
    LaunchedEffect(unlocked) {
        if (!unlocked) { docs = null; return@LaunchedEffect }
        runCatching { Paperless.recent(if (tv) 12 else 20) }.fold({ docs = it }, { err = it.message })
        while (Paperless.unlocked()) delay(5_000)
        unlocked = false; view = null
    }

    view?.let { d -> DocViewer(d, tv) { view = null; Paperless.touch() }; return }
    androidx.activity.compose.BackHandler { Paperless.lock(); onBack() }
    Page("Paperless", { Paperless.lock(); onBack() }, tv) {
        if (!st.configured) { Text("Noch nicht eingerichtet: Einstellungen → Paperless", fontSize = 13.sp, color = Hz.muted); return@Page }
        st.error?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
        val s = st.stats
        if (s == null) { if (st.error == null) Text("Lade …", fontSize = 13.sp, color = Hz.muted); return@Page }
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatBox("Dokumente", nf.format(s.total), Modifier.weight(1f))
            StatBox("im Eingang", s.inbox?.let { nf.format(it) } ?: "–", Modifier.weight(1f), warn = (s.inbox ?: 0) > 0)
            StatBox("diesen Monat", s.thisMonth?.let { nf.format(it) } ?: "–", Modifier.weight(1f))
            StatBox("heute", s.today?.let { nf.format(it) } ?: "–", Modifier.weight(1f))
            if (tv) StatBox("Korrespondenten", s.correspondents?.let { nf.format(it) } ?: "–", Modifier.weight(1f))
        }
        Text(
            listOfNotNull(
                addedText(s.lastAdded)?.let { "zuletzt hinzugefügt $it" },
                s.fileTypes.take(4).joinToString(", ") { "${mimeText(it.first)} ${nf.format(it.second)}" }.ifBlank { null },
                s.tags?.let { "$it Tags" }, s.types?.let { "$it Dokumenttypen" },
                s.characters?.let { "${nf.format(it)} Zeichen erkannt" },
            ).joinToString(" · "),
            fontSize = 11.sp, color = Hz.muted, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
        )
        if (!unlocked) {
            Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Titel und Dokumente sind mit einem Code geschützt.", fontSize = 13.sp, color = Hz.text)
                if (!Paperless.hasCode()) Text("Noch kein Code festgelegt: Einstellungen → Paperless.", fontSize = 12.sp, color = Hz.warnText)
                else ActionButton("Letzte Dokumente zeigen", { askCode = true }, Modifier.focusRequester(first), primary = true)
            }
        } else {
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Zuletzt hinzugefügt", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                ActionButton("Sperren", { Paperless.lock(); unlocked = false })
                err?.let { Text(it, fontSize = 11.sp, color = Hz.warnText) }
            }
            val list = docs
            if (list == null) Text("Lade …", fontSize = 13.sp, color = Hz.muted, modifier = Modifier.padding(6.dp))
            else LazyVerticalGrid(
                GridCells.Fixed(if (tv) 6 else 2),
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(list, key = { _, d -> d.id }) { i, d ->
                    Focusable({ Paperless.touch(); view = d }, if (i == 0) Modifier.focusRequester(first) else Modifier, shape = RoundedCornerShape(10.dp), focusScale = 1.04f, onFocus = { if (it) Paperless.touch() }) {
                        DocTile(d)
                    }
                }
            }
        }
    }
    if (askCode) CodeDialog(onDone = { ok -> askCode = false; if (ok) unlocked = true }, onDismiss = { askCode = false })
    LaunchedEffect(st.stats != null, unlocked, docs != null) { runCatching { first.requestFocus() } }
}

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier, warn: Boolean = false) {
    Column(modifier.background(Hz.glass, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(value, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = if (warn) Hz.warnText else Hz.text, maxLines = 1)
        Text(label, fontSize = 11.sp, color = Hz.muted, maxLines = 1)
    }
}

@Composable
private fun DocTile(d: Paperless.Doc) {
    var bmp by remember(d.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(d.id) { bmp = Paperless.thumb(d.id) }
    Column(Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(10.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(110.dp).background(Color(0x14FFFFFF), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Text("…", color = Hz.faint)
        }
        Text(d.title, fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(d.created?.let { "%02d.%02d.%d".format(it.dayOfMonth, it.monthValue, it.year) }, d.correspondent).joinToString(" · ").ifBlank { " " },
            fontSize = 10.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Number pad for the code, usable with the remote (arrows and OK) and by touch. */
@Composable
private fun CodeDialog(onDone: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(300.dp).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Code für Paperless", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Hz.text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(18.dp)) {
                repeat(maxOf(4, code.length)) { i -> Box(Modifier.size(12.dp).background(if (i < code.length) Hz.accent else Color(0x33FFFFFF), CircleShape)) }
            }
            msg?.let { Text(it, fontSize = 11.sp, color = Hz.warnText) }
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
            Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                keys.chunked(3).forEachIndexed { r, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEachIndexed { c, k ->
                            Focusable({
                                when (k) {
                                    "⌫" -> code = code.dropLast(1)
                                    "OK" -> { val e = Paperless.unlock(code); code = ""; if (e == null) onDone(true) else msg = e }
                                    else -> if (code.length < 8) code += k
                                }
                            }, if (r == 0 && c == 0) Modifier.focusRequester(first) else Modifier, shape = RoundedCornerShape(10.dp), focusScale = 1.08f) { f ->
                                Box(Modifier.size(width = 64.dp, height = 44.dp).background(if (f) Hz.accent.copy(alpha = 0.35f) else Color(0x1AFFFFFF), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                    Text(k, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** A document page by page (PDF via PdfRenderer, images directly). The file is deleted when the viewer closes. */
@Composable
private fun DocViewer(d: Paperless.Doc, tv: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    androidx.activity.compose.BackHandler(onBack = onBack)
    var page by remember { mutableStateOf(0) }
    var pages by remember { mutableStateOf(0) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }
    val first = remember { FocusRequester() }
    val maxW = if (tv) 1400 else 1200
    DisposableEffect(d.id) {
        onDispose { runCatching { renderer?.close() }; renderer = null; bmp = null; Paperless.clearCache(ctx) }
    }
    LaunchedEffect(d.id) {
        runCatching {
            val (f, type) = Paperless.download(ctx, d.id)
            withContext(Dispatchers.IO) {
                if (type.contains("pdf")) {
                    renderer = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).also { pages = it.pageCount }
                } else {
                    pages = 1
                    bmp = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 })
                    f.delete()
                }
            }
        }.onFailure { err = it.message ?: "Fehler" }
    }
    LaunchedEffect(renderer, page) {
        val r = renderer ?: return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) {
            synchronized(r) {
                r.openPage(page).use { p ->
                    val scale = maxW.toFloat() / p.width
                    val b = Bitmap.createBitmap(maxW, (p.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    b
                }
            }
        }
        Paperless.touch()
    }
    var info by remember { mutableStateOf<Paperless.Details?>(null) }
    var infoErr by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(d.id) { runCatching { Paperless.details(d.id) }.fold({ info = it }, { infoErr = it.message ?: "nicht lesbar" }) }
    var big by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(big) { big = false }

    val buttons: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(6.dp)) {
            if (pages > 1) {
                ActionButton("‹", { if (page > 0) page-- })
                Text("${page + 1} / $pages", fontSize = 13.sp, color = Hz.text)
                ActionButton("›", { if (page < pages - 1) page++ })
            }
            ActionButton(if (big) "Ganze Seite" else "Gross", { big = !big; Paperless.touch() }, Modifier.focusRequester(first))
        }
    }
    val document: @Composable (Modifier) -> Unit = { m ->
        Box(m, contentAlignment = Alignment.Center) {
            when {
                err != null -> Text(err!!, fontSize = 13.sp, color = Hz.warnText)
                bmp == null -> Text("Lade Dokument …", fontSize = 13.sp, color = Hz.muted)
                big -> BigPage(bmp!!, page)
                else -> Image(bmp!!.asImageBitmap(), d.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
    }
    Page(d.title.ifBlank { "Dokument" }, onBack, tv) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            when {
                big -> Column(Modifier.fillMaxSize()) { buttons(); document(Modifier.fillMaxWidth().weight(1f)) }
                maxWidth >= 600.dp -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.width(if (tv) 340.dp else 300.dp)) { buttons(); DocInfo(d, info, infoErr, pages, Modifier.weight(1f)) }
                    document(Modifier.weight(1f).fillMaxSize())
                }
                // a phone held upright has no room beside the page
                else -> Column(Modifier.fillMaxSize()) {
                    buttons(); document(Modifier.fillMaxWidth().weight(1.3f)); Spacer(Modifier.height(8.dp))
                    DocInfo(d, info, infoErr, pages, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
    LaunchedEffect(big) { runCatching { first.requestFocus() } }
}

/** The page at full width; up and down on the remote move it, at the end the focus moves on. */
@Composable
private fun BigPage(b: Bitmap, page: Int) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(page) { scroll.scrollTo(0) }
    Box(
        Modifier.fillMaxSize().padding(4.dp)
            .border(2.dp, if (focused) Hz.accent.copy(alpha = 0.75f) else Color.Transparent, RoundedCornerShape(6.dp))
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                val dir = when (e.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> 0 }
                if (dir == 0 || (dir > 0 && !scroll.canScrollForward) || (dir < 0 && !scroll.canScrollBackward)) false
                else { if (e.type == KeyEventType.KeyDown) { Paperless.touch(); scope.launch { scroll.animateScrollBy(dir * scroll.viewportSize * 0.4f) } }; true }
            }
            .focusable().padding(4.dp).verticalScroll(scroll),
    ) { Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
}

private fun dateText(d: java.time.LocalDate) = "%02d.%02d.%d".format(d.dayOfMonth, d.monthValue, d.year)

/** What matters about the document, beside it. Each block takes the focus so the remote can scroll. */
@Composable
private fun DocInfo(d: Paperless.Doc, info: Paperless.Details?, err: String?, pages: Int, modifier: Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        InfoBlock(null) {
            InfoRow("Korrespondent", d.correspondent ?: "–", strong = true)
            InfoRow("Kategorie", d.type ?: "–")
            InfoRow("Datum", d.created?.let(::dateText) ?: "–")
            val tags = info?.tags ?: d.tags.map { Paperless.Tag(it, null) }
            Text("Tags", fontSize = 10.5.sp, color = Hz.muted)
            if (tags.isEmpty()) Text("–", fontSize = 13.sp, color = Hz.text)
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tags.forEach { t ->
                    val c = t.color?.let { Color(it) } ?: Color(0x26FFFFFF)
                    Text(t.name, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (t.color != null && c.luminance() > 0.4f) Color(0xFF0B0E13) else Color.White,
                        modifier = Modifier.background(c, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
        }
        if (info == null) Text(if (err != null) "Weitere Angaben: $err" else "Lade Angaben …", fontSize = 11.sp, color = if (err != null) Hz.warnText else Hz.muted)
        else {
            if (info.facts.isNotEmpty()) InfoBlock("Aus dem Text erkannt") {
                info.facts.forEach { InfoRow(it.label, it.value, strong = it.label == "Betrag" || it.label == "Zahlbar bis") }
            }
            if (info.fields.isNotEmpty()) InfoBlock("Eigene Felder") { info.fields.forEach { (k, v) -> InfoRow(k, v) } }
            if (info.notes.isNotEmpty()) InfoBlock("Notizen") { info.notes.forEach { Text(it, fontSize = 12.sp, lineHeight = 16.sp, color = Hz.text) } }
            InfoBlock("Ablage") {
                addedText(d.added)?.let { InfoRow("Hinzugefügt", it) }
                (info.pageCount ?: pages.takeIf { it > 0 })?.let { InfoRow("Seiten", "$it") }
                info.archiveNumber?.let { InfoRow("Archiv-Nr.", "$it") }
                info.storagePath?.let { InfoRow("Speicherpfad", it) }
                info.fileName?.let { InfoRow("Datei", it) }
            }
        }
    }
}

@Composable
private fun InfoBlock(title: String?, content: @Composable ColumnScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused; if (it.isFocused) Paperless.touch() }
            .background(Hz.glass, shape).border(2.dp, if (focused) Hz.accent.copy(alpha = 0.75f) else Color.Transparent, shape)
            .focusable().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        title?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.accent) }
        content()
    }
}

@Composable
private fun InfoRow(label: String, value: String, strong: Boolean = false) {
    if (strong) Column {
        Text(label, fontSize = 10.5.sp, color = Hz.muted)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Hz.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 11.sp, lineHeight = 17.sp, color = Hz.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(88.dp))
        Text(value, fontSize = 12.5.sp, lineHeight = 17.sp, color = Hz.text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}
