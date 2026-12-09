package com.fire17.labapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The Codex mobile look (mobilecodex-lab Ui.java / pwa-codex tokens), in Compose. Dark only, flat fills,
 * no borders or shadows except the active account's 2dp green inset ring.
 */
object C {
    val BG = Color(0xFF0D0D0D)
    val FG = Color(0xFFECECEC)
    val DIM = Color(0xFF8E8EA0)
    val CARD = Color(0xFF1C1C1E)
    val CHIP = Color(0xFF303030)
    val GREEN = Color(0xFF66BB6A)
    val AMBER = Color(0xFFFFB74D)
    val RED = Color(0xFFEF5350)
    val TRACK = Color(0xFF3C3C40)
    val DIALOG = Color(0xFF2B2B2D)
    val BLUE = Color(0xFF64A0FF)

    /** Codex MainActivity.barColor: >=90 red, >=70 amber, else green. */
    fun bar(used: Double?) = when {
        used == null -> DIM
        used >= 90 -> RED
        used >= 70 -> AMBER
        else -> GREEN
    }

    fun age(a: Fmt.Age) = when (a) {
        Fmt.Age.FRESH -> GREEN
        Fmt.Age.AMBER -> AMBER
        Fmt.Age.RED -> RED
        Fmt.Age.UNKNOWN -> DIM
    }

    fun alert(level: String) = when (level) { "bad" -> RED; "warn" -> AMBER; else -> DIM }
}

/** Text with first-strong direction per paragraph (MdView.java): Hebrew reads right, English left. */
@Composable
fun T(
    s: String, sp: Int = 15, color: Color = C.FG, bold: Boolean = false, modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Start, mono: Boolean = false,
) = BasicText(
    s, modifier,
    style = TextStyle(
        color = color, fontSize = sp.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        textDirection = TextDirection.Content, textAlign = align,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
    ),
    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

/** Codex card: CARD fill, radius 18, padding 18/16. */
@Composable
fun Card(modifier: Modifier = Modifier, ring: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    var m = modifier.fillMaxWidth().clip(shape).background(C.CARD, shape)
    if (ring) m = m.border(2.dp, C.GREEN, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(horizontal = 18.dp, vertical = 16.dp), content = content)
}

/** Small card (radius 12), for list rows. */
@Composable
fun SmallCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    var m = modifier.fillMaxWidth().clip(shape).background(C.CARD, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(horizontal = 14.dp, vertical = 12.dp), content = content)
}

/** Codex chip: CHIP fill, radius 14, padding 10/5, 13sp. */
@Composable
fun Chip(s: String, color: Color = C.FG, onClick: (() -> Unit)? = null, selected: Boolean = false) {
    val shape = RoundedCornerShape(14.dp)
    var m = Modifier.clip(shape).background(if (selected) C.FG else C.CHIP, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Box(m.padding(horizontal = 10.dp, vertical = 5.dp)) { T(s, 13, if (selected) Color.Black else color, maxLines = 1) }
}

/** Codex big pill button: primary = WHITE fill + black text; secondary = CHIP fill. Radius 28. */
@Composable
fun Pill(s: String, primary: Boolean = false, color: Color = C.FG, onClick: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape).background(if (primary) Color(0xFFF0F0F0) else C.CHIP, shape)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) { T(s, 15, if (primary) Color.Black else color, bold = true, maxLines = 1, align = TextAlign.Center) }
}

/** Codex miniBar: 12sp DIM label (44dp) · 5dp bar on the #3C3C40 track · 12sp DIM percent (44dp). Null = empty track + "—". */
@Composable
fun MiniBar(label: String, pct: Double?) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, 12, C.DIM, modifier = Modifier.width(44.dp), maxLines = 1)
        val shape = RoundedCornerShape(3.dp)
        Box(Modifier.weight(1f).height(5.dp).clip(shape).background(C.TRACK)) {
            if (pct != null) Box(Modifier.fillMaxWidth((pct / 100.0).coerceIn(0.0, 1.0).toFloat()).height(5.dp).background(C.bar(pct)))
        }
        T(Fmt.pct(pct), 12, C.DIM, modifier = Modifier.width(44.dp), align = TextAlign.End, maxLines = 1)
    }
}

/** Label over value, as in the account card's stats. */
@Composable
fun Stat(label: String, value: String, color: Color = C.FG, modifier: Modifier = Modifier) {
    Column(modifier) {
        T(label, 12, C.DIM, maxLines = 1)
        T(value, 15, color, bold = true, maxLines = 1)
    }
}

/** Codex session state glyphs: ● running · ✓ idle · ⏸ waiting · ✗ error · ○ not loaded · ◌ starting. */
object Glyph {
    fun of(state: String) = when (state) {
        "running" -> "●"; "approval" -> "⏸"; "error" -> "✗"; "notLoaded" -> "○"; "starting" -> "◌"; else -> "✓"
    }
    fun color(state: String) = when (state) {
        "running" -> C.GREEN; "approval" -> C.AMBER; "error" -> C.RED; else -> C.DIM
    }

    /**
     * The snapshot has no explicit session state, only `seen_at`; derive it relative to the snapshot's own
     * time (not the phone clock, so stale data does not turn everything idle): ≤2 min running, ≤15 min idle,
     * older not loaded, unknown seen_at = starting.
     */
    fun state(s: Session, generatedAt: Double?): String {
        val seen = s.seenAt ?: return "starting"
        val ref = generatedAt ?: return "idle"
        val age = ref - seen
        return when { age <= 120 -> "running"; age <= 15 * 60 -> "idle"; else -> "notLoaded" }
    }
}
