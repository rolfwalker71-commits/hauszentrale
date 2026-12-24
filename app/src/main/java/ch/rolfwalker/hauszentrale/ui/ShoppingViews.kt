package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Poschte
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.ShopCatalog
import ch.rolfwalker.hauszentrale.home.ShopEntry
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay

@Composable
fun ShoppingPill(st: Poschte.State) {
    val urgent = st.urgent > 0
    Row(
        Modifier.background(Color(0x14FFFFFF), RoundedCornerShape(50)).border(1.dp, if (urgent) Hz.warn.copy(alpha = 0.6f) else Color(0x30FFFFFF), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.ShoppingCart, null, tint = Hz.ok, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        val text = when {
            st.updatedAt == 0L -> "Einkauf"
            st.open == 0 -> "Einkauf erledigt"
            else -> "Einkauf ${st.open}" + if (urgent) " · ${st.urgent} dringend" else ""
        }
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

private enum class ShopTab(val title: String) { Open("Offen"), Bought("Zuletzt gekauft"), Add("Hinzufügen") }
private val tileShape = RoundedCornerShape(12.dp)

/** The shopping list: what is open, what was bought last, and adding articles (ticking off stays in the Poschte! app). */
@Composable
fun ShoppingScreen(tv: Boolean, onBack: () -> Unit) {
    DisposableEffect(Unit) { Poschte.acquireView(); Poschte.clearWriteError(); onDispose { Poschte.releaseView() } }
    val st by Poschte.state.collectAsStateWithLifecycle()
    val writeError by Poschte.writeError.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(onBack = onBack)
    val first = remember { FocusRequester() }
    var tab by rememberSaveable { mutableStateOf(ShopTab.Open) }
    LaunchedEffect(st.configured) { if (st.configured) ShopCatalog.ensure() }
    Page("Einkaufsliste", onBack, tv) {
        if (!st.configured) { Text("Noch nicht angemeldet: Einstellungen → Einkaufsliste", fontSize = 13.sp, color = Hz.muted); return@Page }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShopTab.entries.forEach { t ->
                val label = if (t == ShopTab.Open && st.updatedAt > 0) "${t.title} · ${st.open}" else t.title
                Choice(label, tab == t, if (t == ShopTab.Open) Modifier.focusRequester(first) else Modifier) { tab = t }
            }
        }
        (writeError ?: st.error)?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)) }
        if (st.updatedAt == 0L) { if (st.error == null) Text("Lade …", fontSize = 13.sp, color = Hz.muted, modifier = Modifier.padding(8.dp)) }
        else when (tab) {
            ShopTab.Open -> OpenItems(st, tv)
            ShopTab.Bought -> BoughtItems(st, tv)
            ShopTab.Add -> AddItems(st, tv)
        }
        if (tv) LaunchedEffect(Unit) { delay(250); runCatching { first.requestFocus() } }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Focusable(onClick, modifier, shape = RoundedCornerShape(50), focusScale = 1.05f) { f ->
        Text(
            text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, color = if (f || selected) Color(0xFF0B0E13) else Hz.text,
            modifier = Modifier.background(when { f -> Hz.accent; selected -> Color.White; else -> Color(0x1AFFFFFF) }, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun ShopGrid(tv: Boolean, content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    GridCells.Adaptive(if (tv) 150.dp else 120.dp), Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

private fun LazyGridScope.heading(text: String, key: String) = item(span = { GridItemSpan(maxLineSpan) }, key = key) {
    Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun OpenItems(st: Poschte.State, tv: Boolean) {
    if (st.open == 0) { Text("Alles eingekauft.", fontSize = 15.sp, color = Hz.okText, modifier = Modifier.padding(8.dp)); return }
    val lists = st.lists.filter { it.items.isNotEmpty() }
    ShopGrid(tv) {
        lists.forEach { list ->
            if (lists.size > 1) heading(list.name + " · " + list.items.size, "h" + list.id)
            items(list.items, key = { it.id }) { item ->
                // focusable only so the remote can scroll through long lists
                Focusable({}, shape = tileShape, focusScale = 1.05f) { f ->
                    val sub = listOfNotNull(item.quantity, item.note, "dringend".takeIf { item.urgent }, "Aktion".takeIf { item.offer }).joinToString(" · ")
                    ItemTile(item.name, item.catalogKey, sub, f, when { item.urgent -> Hz.warn; item.offer -> Hz.ok; else -> null }, if (item.urgent) Hz.warnText else Hz.muted)
                }
            }
        }
    }
}

/** The last purchases by day, newest first. OK puts an article on its list again. */
@Composable
private fun BoughtItems(st: Poschte.State, tv: Boolean) {
    if (st.bought.isEmpty()) { Text("Noch nichts gekauft.", fontSize = 13.sp, color = Hz.muted, modifier = Modifier.padding(8.dp)); return }
    val zone = java.time.ZoneId.systemDefault()
    val days = remember(st.bought) { st.bought.groupBy { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() } }
    val today = java.time.LocalDate.now()
    val several = remember(st.bought) { st.bought.distinctBy { it.listId }.size > 1 }
    ShopGrid(tv) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "hint") { Text((if (tv) "OK" else "Antippen") + " setzt einen Artikel wieder auf die Liste, nochmals nimmt ihn zurück.", fontSize = 12.sp, color = Hz.muted) }
        days.forEach { (day, items) ->
            heading("${shopDay(day, today)} · ${items.size} Artikel", "d$day")
            items(items, key = { it.id }) { b ->
                val time = java.time.Instant.ofEpochMilli(b.at).atZone(zone).toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                AddTile(st, b.listId, b.entry, listOfNotNull(b.quantity, b.by, time, st.listName(b.listId).takeIf { several }).joinToString(" · "))
            }
        }
    }
}

internal fun shopDay(day: java.time.LocalDate, today: java.time.LocalDate): String {
    val date = day.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    return when (day) {
        today -> "Heute, $date"
        today.minusDays(1) -> "Gestern, $date"
        else -> listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")[day.dayOfWeek.value - 1] + ", $date"
    }
}

/** Adding without typing: what is bought most, then the catalogue by aisle; the search field for the rest. */
@Composable
private fun AddItems(st: Poschte.State, tv: Boolean) {
    val cat by ShopCatalog.data.collectAsStateWithLifecycle()
    val target = st.lists.firstOrNull { it.id == Settings.shopList }
        ?: st.lists.maxByOrNull { l -> st.bought.count { it.listId == l.id } + l.items.size }
    if (target == null) { Text("In Poschte! gibt es noch keine Liste.", fontSize = 13.sp, color = Hz.muted, modifier = Modifier.padding(8.dp)); return }
    var query by rememberSaveable { mutableStateOf("") }
    var aisle by rememberSaveable { mutableStateOf<String?>(null) }
    val often = remember(st.bought, target.id, cat) { ShopCatalog.often(st.bought, target.id, cat) }
    val text = query.trim()
    val search = remember { FocusRequester() }
    val shown = remember(text, aisle, often, cat, st.bought) {
        when {
            text.isNotEmpty() -> {
                val own = st.bought.map { it.entry }.filter { ShopCatalog.loose(text) in ShopCatalog.loose(it.name) && cat.exact(it.name) == null }
                val found = (cat.search(text) + own).distinctBy { it.name.lowercase() }.take(60)
                if (found.any { it.name.equals(text, true) }) found
                else found + ShopEntry(text.replaceFirstChar { it.uppercase() }.take(80), "Andere", "")
            }
            aisle != null -> cat.entries.filter { it.category == aisle }
            else -> often
        }
    }
    if (st.lists.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Auf die Liste", fontSize = 12.sp, color = Hz.muted)
        st.lists.forEach { l -> Choice(l.name, l.id == target.id) { Settings.shopList = l.id } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        HzField("Suchen", query, { query = it }, Modifier.width(if (tv) 250.dp else 170.dp).focusRequester(search), keyboardType = androidx.compose.ui.text.input.KeyboardType.Text)
        if (query.isNotEmpty()) Choice("Leeren", false) { runCatching { search.requestFocus() }; query = "" }
        Choice("Oft gebraucht", text.isEmpty() && aisle == null) { query = ""; aisle = null }
        cat.aisles.forEach { a -> Choice(a.label, text.isEmpty() && aisle == a.category) { query = ""; aisle = a.category } }
    }
    // a new grid for every selection: the old one would stay scrolled to the article it showed first
    androidx.compose.runtime.key(target.id, aisle, text) {
        ShopGrid(tv) {
            // the two tiles below the search field: the focus search would skip the field on the way up
            itemsIndexed(shown, key = { _, e -> e.name.lowercase() }) { i, e -> AddTile(st, target.id, e, if (text.isNotEmpty() && e.key.isEmpty()) "eigener Artikel" else "", if (tv && i < 2) Modifier.focusProperties { up = search } else Modifier) }
        }
    }
}

/** A tile that puts its article on the list; green when it is there. */
@Composable
private fun AddTile(st: Poschte.State, listId: String, e: ShopEntry, info: String, modifier: Modifier = Modifier) {
    val busy by Poschte.busy.collectAsStateWithLifecycle()
    val mine by Poschte.mine.collectAsStateWithLifecycle()
    val there = st.openItem(listId, e.name)
    val sub = when {
        Poschte.busyKey(listId, e.name) in busy -> "…"
        there == null -> info
        there.id in mine -> "✓ hinzugefügt"
        else -> "✓ auf der Liste"
    }
    Focusable({ Poschte.toggle(listId, e) }, modifier, shape = tileShape, focusScale = 1.05f) { f ->
        ItemTile(e.name, e.key, sub, f, if (there != null) Hz.ok else null, if (there != null) Hz.okText else Hz.muted)
    }
}

@Composable
private fun ItemTile(name: String, key: String?, sub: String, focused: Boolean, mark: Color?, subColor: Color) {
    val version by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    val url = remember(key) { Poschte.picture(key) }
    val pic = remember(url, version) { ch.rolfwalker.hauszentrale.net.Logos.get(url, 176) }
    Column(
        Modifier.fillMaxWidth().height(166.dp).background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(12.dp))
            .border(if (mark != null) 1.5.dp else 1.dp, mark ?: Hz.glassBorder, RoundedCornerShape(12.dp)).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.size(90.dp), contentAlignment = Alignment.Center) {
            if (pic != null) Image(pic, null, Modifier.fillMaxSize())
            else Text(name.take(1).uppercase(), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Hz.text.copy(alpha = 0.6f))
        }
        Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
        if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Phone and tablet: how much is on the list. */
@Composable
fun ShoppingCard(st: Poschte.State, focused: Boolean, modifier: Modifier = Modifier) {
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.ShoppingCart, "Einkaufsliste", tag = "Poschte!")
        val names = st.lists.flatMap { it.items }.take(6).joinToString(", ") { it.name }
        Text(
            when { st.error != null -> st.error; st.updatedAt == 0L -> "Lade …"; st.open == 0 -> "Alles eingekauft"; else -> "${st.open} offen" + (if (st.urgent > 0) ", ${st.urgent} dringend" else "") },
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (st.error != null) Hz.warnText else Hz.text,
        )
        if (names.isNotBlank()) Text(names, fontSize = 11.sp, color = Hz.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
