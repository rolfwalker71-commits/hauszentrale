package ch.rolfwalker.hauszentrale.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Birthday
import ch.rolfwalker.hauszentrale.home.Birthdays
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay
import java.time.LocalDate

internal val Pink = Color(0xFFEC6EA0)
private val days = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

/** "heute", "morgen", "Sa 26.12." */
internal fun birthdayWhen(b: Birthday, today: LocalDate = LocalDate.now()): String {
    val n = b.daysUntil(today)
    val d = b.next(today)
    return when (n) {
        0 -> "heute"
        1 -> "morgen"
        else -> days[d.dayOfWeek.value - 1] + " " + "%02d.%02d.".format(d.dayOfMonth, d.monthValue)
    }
}

private fun initials(name: String) = name.split(' ', '-').filter { it.isNotBlank() }.let { p -> (p.firstOrNull()?.take(1) ?: "") + (if (p.size > 1) p.last().take(1) else "") }.uppercase()

/** Card in the bottom row of the TV start page: who is next, today in pink. */
@Composable
fun TvBirthdayCard(st: Birthdays.State, focused: Boolean, modifier: Modifier) {
    val today = LocalDate.now()
    val next = remember(st, today) { Birthdays.upcoming(3, today) }
    Column(
        modifier.background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(14.dp))
            .border(if (next.firstOrNull()?.daysUntil(today) == 0) 2.dp else 1.dp, if (next.firstOrNull()?.daysUntil(today) == 0) Pink else Hz.glassBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CardHeader(Icons.Outlined.Cake, "Geburtstage")
        when {
            st.list.isEmpty() && st.error != null -> Text(st.error, fontSize = 11.sp, color = Hz.warnText, maxLines = 3)
            st.updatedAt == 0L -> Text("Wird geladen …", fontSize = 11.sp, color = Hz.muted)
            next.isEmpty() -> Text("Keine Geburtstage im Adressbuch", fontSize = 11.sp, color = Hz.muted)
            else -> next.forEach { b -> BirthdayLine(b, today, compact = true) }
        }
    }
}

@Composable
private fun BirthdayLine(b: Birthday, today: LocalDate, compact: Boolean) {
    val n = b.daysUntil(today)
    val hot = n == 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (hot) "🎂 " + b.name else b.name, fontSize = if (hot) (if (compact) 15.sp else 17.sp) else if (compact) 12.sp else 14.sp,
            fontWeight = if (hot) FontWeight.Bold else FontWeight.Medium, color = if (hot) Pink else Hz.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        b.turns(today)?.let { Text(" $it", fontSize = if (compact) 11.sp else 13.sp, color = Hz.muted) }
        Text(
            "  " + birthdayWhen(b, today), fontSize = if (compact) 11.sp else 13.sp, fontWeight = FontWeight.SemiBold,
            color = when (n) { 0 -> Pink; 1, 2 -> Color(0xFFFAB9D2); else -> Hz.muted },
        )
    }
}

/** Card on the phone. */
@Composable
fun BirthdayCard(st: Birthdays.State, focused: Boolean, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Cake, "Geburtstage")
        val next = remember(st, today) { Birthdays.upcoming(3, today) }
        if (next.isEmpty()) Text(if (st.updatedAt == 0L) "Lade …" else st.error ?: "Keine Geburtstage im Adressbuch", fontSize = 12.sp, color = if (st.error != null) Hz.warnText else Hz.muted)
        else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { next.forEach { BirthdayLine(it, today, compact = false) } }
    }
}

/** All birthdays, the next ones first, as tiles. */
@Composable
fun BirthdayScreen(tv: Boolean, onBack: () -> Unit) {
    val st by Birthdays.state.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(onBack = onBack)
    val first = remember { FocusRequester() }
    val today = LocalDate.now()
    Page("Geburtstage", onBack, tv) {
        if (!st.configured) { Text("Noch kein Adressbuch eingerichtet: Einstellungen → Geburtstage", fontSize = 13.sp, color = Hz.muted); return@Page }
        st.error?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
        val list = remember(st, today) { Birthdays.upcoming(500, today) }
        if (list.isEmpty()) { Text(if (st.updatedAt == 0L) "Lade …" else "Keine Geburtstage im Adressbuch.", fontSize = 13.sp, color = Hz.muted); return@Page }
        LazyVerticalGrid(
            GridCells.Adaptive(if (tv) 200.dp else 160.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(list, key = { it.name + it.month + "-" + it.day }) { b ->
                val m = if (b == list.first()) Modifier.focusRequester(first) else Modifier
                Focusable({}, m, shape = RoundedCornerShape(12.dp), focusScale = 1.04f) { f -> BirthdayTile(b, today, f) }
            }
        }
        if (tv) LaunchedEffect(Unit) { delay(250); runCatching { first.requestFocus() } }
    }
}

@Composable
private fun BirthdayTile(b: Birthday, today: LocalDate, focused: Boolean) {
    val n = b.daysUntil(today)
    val accent = when (n) { 0 -> Pink; in 1..7 -> Color(0xFFFAB9D2); else -> Hz.muted }
    Row(
        Modifier.fillMaxWidth().background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(12.dp))
            .border(if (n == 0) 1.5.dp else 1.dp, if (n == 0) Pink else Hz.glassBorder, RoundedCornerShape(12.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).background(accent.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Text(if (n == 0) "🎂" else initials(b.name), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = accent)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(b.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(birthdayWhen(b, today).replaceFirstChar { it.uppercase() }, b.turns(today)?.let { "wird $it" }, if (n > 1) "in $n Tagen" else null).joinToString(" · "),
                fontSize = 11.sp, color = accent, maxLines = 1,
            )
        }
    }
}

/**
 * One quiet line under the clock on the TV start page: the birthdays of the next 14 days (at most three),
 * today in pink with a cake. Nothing at all when no one is due. Only to read; the card in the bottom row opens the list.
 */
@Composable
fun ClockBirthdays(st: Birthdays.State, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    val soon = remember(st, today) { Birthdays.upcoming(20, today).filter { it.daysUntil(today) <= 14 } }
    if (soon.isEmpty()) return
    val now = soon.filter { it.daysUntil(today) == 0 }
    val later = soon.filter { it.daysUntil(today) > 0 }
    // narrow: about as wide as the clock, never across the screen
    Column(modifier.widthIn(max = 300.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (now.isNotEmpty()) Row(
            Modifier.background(Pink.copy(alpha = 0.16f), RoundedCornerShape(50)).border(1.5.dp, Pink, RoundedCornerShape(50))
                .padding(start = 8.dp, end = 10.dp, top = 1.dp, bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("🎂", fontSize = 13.sp)
            Spacer(Modifier.width(5.dp))
            val names = now.singleOrNull()?.let { b -> b.name + (b.turns(today)?.let { " wird $it" } ?: "") }
                ?: (now.take(2).joinToString(", ") { it.name.substringBefore(' ') } + if (now.size > 2) " +${now.size - 2}" else "")
            Text(names, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(" · heute", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFFAB9D2), maxLines = 1)
        }
        if (later.isNotEmpty() && (now.isEmpty() || later.first().daysUntil(today) <= 7)) {
            val first = later.first()
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (now.isEmpty()) {
                    androidx.compose.material3.Icon(Icons.Outlined.Cake, null, tint = Color(0xFFFAB9D2), modifier = Modifier.size(11.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    first.name + " · " + birthdayWhen(first, today) + if (later.size > 1) "  +${later.size - 1}" else "",
                    fontSize = 10.5.sp, color = Hz.text.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
