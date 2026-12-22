package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Poschte
import ch.rolfwalker.hauszentrale.home.ShopItem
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

/** The open items of all lists as picture tiles, read only (ticking off stays in the Poschte! app). */
@Composable
fun ShoppingScreen(tv: Boolean, onBack: () -> Unit) {
    DisposableEffect(Unit) { Poschte.acquireView(); onDispose { Poschte.releaseView() } }
    val st by Poschte.state.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(onBack = onBack)
    val first = remember { FocusRequester() }
    Page("Einkaufsliste", onBack, tv) {
        if (!st.configured) { Text("Noch nicht angemeldet: Einstellungen → Poschte!", fontSize = 13.sp, color = Hz.muted); return@Page }
        st.error?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
        if (st.updatedAt == 0L) { if (st.error == null) Text("Lade …", fontSize = 13.sp, color = Hz.muted); return@Page }
        if (st.open == 0) { Text("Alles eingekauft.", fontSize = 15.sp, color = Hz.okText); return@Page }
        val lists = st.lists.filter { it.items.isNotEmpty() }
        LazyVerticalGrid(
            GridCells.Adaptive(if (tv) 150.dp else 120.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            lists.forEachIndexed { li, list ->
                if (lists.size > 1 || li > 0) item(span = { GridItemSpan(maxLineSpan) }, key = "h" + list.id) {
                    Text(list.name + " · " + list.items.size, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.padding(top = if (li > 0) 8.dp else 0.dp))
                }
                items(list.items, key = { it.id }) { item ->
                    val m = if (li == 0 && item == list.items.first()) Modifier.focusRequester(first) else Modifier
                    // focusable only so the remote can scroll through long lists
                    Focusable({}, m, shape = RoundedCornerShape(12.dp), focusScale = 1.05f) { f -> ItemTile(item, f) }
                }
            }
        }
        if (tv) LaunchedEffect(Unit) { delay(250); runCatching { first.requestFocus() } }
    }
}

@Composable
private fun ItemTile(item: ShopItem, focused: Boolean) {
    val version by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    val url = remember(item.catalogKey) { Poschte.picture(item.catalogKey) }
    val pic = remember(url, version) { ch.rolfwalker.hauszentrale.net.Logos.get(url, 176) }
    val border = when { item.urgent -> Hz.warn; item.offer -> Hz.ok; else -> Hz.glassBorder }
    Column(
        Modifier.fillMaxWidth().height(166.dp).background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(12.dp))
            .border(if (item.urgent || item.offer) 1.5.dp else 1.dp, border, RoundedCornerShape(12.dp)).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.size(90.dp), contentAlignment = Alignment.Center) {
            if (pic != null) Image(pic, null, Modifier.fillMaxSize())
            else Text(item.name.take(1).uppercase(), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Hz.text.copy(alpha = 0.6f))
        }
        Text(item.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
        val sub = listOfNotNull(item.quantity, item.note, "dringend".takeIf { item.urgent }, "Aktion".takeIf { item.offer }).joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = if (item.urgent) Hz.warnText else Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
