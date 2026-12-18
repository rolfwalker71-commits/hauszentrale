package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/** Detail pages as tiles: four columns on the TV, two on a phone; section titles and notes span the whole width. */
@Composable
fun TileGrid(tv: Boolean, content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    GridCells.Adaptive(if (tv) 196.dp else 150.dp),
    Modifier.fillMaxSize(),
    // room for the focus zoom and ring, so the outer tiles are not cut off
    contentPadding = androidx.compose.foundation.layout.PaddingValues(if (tv) 8.dp else 4.dp),
    horizontalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 8.dp),
    verticalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 8.dp),
    content = content,
)

/** Section title over the whole width. */
fun LazyGridScope.header(title: String) = item(key = "h$title", span = { GridItemSpan(maxLineSpan) }) { SectionTitle(title) }

/** Anything over the whole width (notes, buttons). */
fun LazyGridScope.wide(key: Any? = null, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** Item over two columns (one on a narrow phone). */
fun LazyGridScope.double(key: Any? = null, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(minOf(2, maxLineSpan)) }) { content() }

/**
 * One tile. On the TV every tile takes the focus (with [onClick] or without), so the remote walks through them;
 * on the phone only tiles with an action react.
 */
@Composable
fun Tile(tv: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, accent: Color? = null, minHeight: Dp = 84.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val inner: @Composable (Boolean) -> Unit = { f ->
        Column(
            Modifier.fillMaxWidth().heightIn(min = minHeight)
                .background(if (f) Color(0xE62C3542) else Hz.glass, shape)
                .border(1.dp, accent?.copy(alpha = 0.55f) ?: Hz.glassBorder, shape)
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
    val click = onClick ?: if (tv) ({}) else null
    if (click != null) Focusable(click, modifier.fillMaxWidth(), shape = shape, focusScale = 1.03f) { inner(it) }
    else Box(modifier.fillMaxWidth()) { inner(false) }
}

/** Title line of a tile: status dot, name, optional small tag on the right. */
@Composable
fun TileTitle(name: String, dot: Color?, tag: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) { Dot(dot, 7.dp); Spacer(Modifier.width(7.dp)) }
        Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (tag != null) Text(tag, fontSize = 10.sp, color = Hz.muted, maxLines = 1)
    }
}

/** Small grey detail line of a tile. */
@Composable
fun TileLine(text: String, color: Color = Hz.muted, lines: Int = 1) =
    Text(text, fontSize = 10.5.sp, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)

/** Usage bar inside a tile. */
@Composable
fun TileBar(percent: Double, color: Color) {
    Box(Modifier.fillMaxWidth().height(5.dp).background(Hz.track, RoundedCornerShape(3.dp))) {
        Box(Modifier.fillMaxWidth((percent / 100).coerceIn(0.0, 1.0).toFloat()).height(5.dp).background(color, RoundedCornerShape(3.dp)))
    }
}

/** KPI tile: a caption, one big value and a line below; or a ring gauge instead of the value. */
@Composable
fun KpiTile(tv: Boolean, caption: String, value: String, sub: String? = null, color: Color = Hz.text, ring: Double? = null, ringColor: Color = Hz.blue, accent: Color? = null, onClick: (() -> Unit)? = null) {
    Tile(tv, onClick = onClick, accent = accent) {
        Text(caption, fontSize = 10.5.sp, color = Hz.muted, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (ring != null) { Ring(ring, ringColor, "", size = 34.dp, stroke = 4.dp); Spacer(Modifier.width(10.dp)) }
            BigNumber(value, color, if (value.length > 9) 18 else 24)
        }
        if (sub != null) TileLine(sub)
    }
}

@Composable
internal fun Gap(h: Dp = 2.dp) = Spacer(Modifier.height(h).padding(0.dp))
