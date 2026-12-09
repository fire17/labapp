package com.fire17.labapp

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import computer.iroh.IrohAndroid
import kotlinx.coroutines.delay
import org.json.JSONObject

class LabApp : Application() {
    override fun onCreate() {
        super.onCreate()
        IrohAndroid.installAndroidContext(this)
        // Unless the person pressed Stop, the visible service holds the link (and calls Link.start).
        if (!LinkService.paused(this)) Link.start(this)
    }
}

enum class Screen(val title: String) { HOME("מעבדה"), USAGE("שימוש"), SESSIONS("סשנים"), SYSTEM("מערכת"), LINK("חיבור"), LOG("יומן פעולות") }

/**
 * Codex-style navigation (mobilecodex-lab MainActivity): stacked screens, a top row with ‹ back + bold
 * title + ⚙ (opens a dialog list), status/nav bars painted BG. No bottom tabs.
 */
class MainActivity : ComponentActivity() {
    private val changes = mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { App(changes.longValue) }
    }

    override fun onResume() {
        super.onResume()
        Link.onChange = { runOnUiThread { changes.longValue++ } }
        Link.visible = true; Link.lastVisibleAt = System.currentTimeMillis()
        Binding.freshCodeIfStale(this)
        LinkService.start(this)
        changes.longValue++
    }

    override fun onPause() {
        super.onPause(); Link.onChange = null
        Link.visible = false; Link.lastVisibleAt = System.currentTimeMillis()
    }
}

@Composable
fun App(changes: Long) {
    val ctx = LocalContext.current
    val stack = remember { mutableStateListOf(Screen.HOME) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var gear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(10_000) } }
    val view = remember(changes, LabState.version) { LabState.current(ctx) }
    val screen = stack.last()
    val go: (Screen) -> Unit = { if (stack.last() != it) stack.add(it) }
    BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.size - 1) }

    Box(Modifier.fillMaxSize().background(C.BG).windowInsetsPadding(WindowInsets.systemBars)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 24.dp)) {
            TopRow(screen, stack.size > 1, onBack = { stack.removeAt(stack.size - 1) }, onGear = { gear = true })
            AgeLine(view, now, Modifier.padding(top = 4.dp, bottom = 20.dp)) { go(Screen.LINK) }
            when (screen) {
                Screen.HOME -> Home(view, go)
                Screen.USAGE -> Usage(view)
                Screen.SESSIONS -> Sessions(view)
                Screen.SYSTEM -> SystemScreen(view)
                Screen.LINK -> LinkScreen(view, changes, go)
                Screen.LOG -> LogScreen(changes)
            }
        }
    }
    if (gear) DialogList(
        "הגדרות",
        listOf(Screen.USAGE, Screen.SESSIONS, Screen.SYSTEM, Screen.LINK, Screen.LOG).map { it.title to { gear = false; go(it) } },
    ) { gear = false }
}

@Composable
fun TopRow(screen: Screen, canBack: Boolean, onBack: () -> Unit, onGear: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (canBack) T("‹", 30, C.FG, modifier = Modifier.clickable(onClick = onBack).padding(end = 14.dp, bottom = 4.dp))
        T(screen.title, if (screen == Screen.HOME) 30 else 22, C.FG, bold = true, modifier = Modifier.weight(1f), maxLines = 1)
        T("⚙", 24, C.DIM, modifier = Modifier.clickable(onClick = onGear).padding(start = 12.dp, end = 4.dp))
    }
}

/** Data age, always visible: amber after 15 min, red after 30 min (CONTRACT.md). Sample data is labelled "דוגמה". */
@Composable
fun AgeLine(view: LabState.View, now: Long, modifier: Modifier, onClick: () -> Unit) {
    val sec = Fmt.ageSec(view.snapshot.generatedAt, now)
    val lvl = Fmt.ageLevel(sec)
    val link = when {
        LinkService.paused(LocalContext.current) -> "החיבור מושהה"
        !Binding.isBound(LocalContext.current) -> "לא מצומד"
        Link.online -> "מחובר"
        else -> "לא מחובר"
    }
    Row(modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        T("●", 12, C.age(lvl), modifier = Modifier.padding(end = 6.dp))
        T("עודכן ${Fmt.ago(sec)} · $link", 13, if (lvl == Fmt.Age.FRESH) C.DIM else C.age(lvl), modifier = Modifier.weight(1f), maxLines = 1)
        if (view.isSample) Chip("דוגמה", C.AMBER)
    }
}

// ---------------------------------------------------------------- Home

@Composable
fun Home(view: LabState.View, go: (Screen) -> Unit) {
    val s = view.snapshot
    if (view.isSample) {
        T("דוגמה: נתונים מדומים מהמק, עד שתגיע תמונת מצב אמיתית ראשונה.", 13, C.AMBER)
        Spacer(Modifier.height(12.dp))
    }
    // Pool runway: the 5-second answer.
    val p = s.pool
    T("כמה זמן נשאר לכל החשבונות יחד", 13, C.DIM)
    T("≈ " + Fmt.hours(p?.runwayH), 40, C.FG, bold = true, modifier = Modifier.padding(top = 2.dp))
    T(
        "קצב ${Fmt.burn(p?.burnPctPerH)} · נשאר ${Fmt.pct(p?.leftPct)} מתוך ${p?.accounts?.let { it * 100 }?.toString()?.plus("%") ?: Fmt.DASH}" +
            " · איפוס הבא ${Fmt.whenAt(p?.nextResetAt)}",
        13, C.DIM, modifier = Modifier.padding(top = 4.dp),
    )
    // Alerts: AMBER/RED text, no boxes.
    if (s.alerts.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        s.alerts.forEach { a -> T((if (a.level == "bad") "✗ " else "⚠ ") + a.text, 15, C.alert(a.level), bold = a.level == "bad", modifier = Modifier.padding(top = 2.dp)) }
    }
    Spacer(Modifier.height(20.dp))

    val active = s.accounts.firstOrNull { it.active } ?: s.accounts.firstOrNull { it.label == s.activeAccount }
    active?.let { AccountCard(it, true) { go(Screen.USAGE) }; Spacer(Modifier.height(12.dp)) }
    s.accounts.filter { it !== active }.forEach { AccountCard(it, false) { go(Screen.USAGE) }; Spacer(Modifier.height(12.dp)) }

    // Now
    Card(onClick = { go(Screen.SESSIONS) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("עכשיו", 16, C.FG, bold = true, modifier = Modifier.weight(1f))
            T("›", 16, C.DIM)
        }
        val running = s.sessions.count { Glyph.state(it, s.generatedAt) == "running" }
        val top = s.sessions.filter { it.costUsd != null }.maxByOrNull { it.costUsd!! }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat("סשנים", "${s.sessions.size} · $running פעילים", modifier = Modifier.weight(1f))
            Stat("הכי יקר", top?.let { "${it.name?.ifBlank { null } ?: it.id ?: Fmt.DASH} · ${Fmt.usd(it.costUsd)}" } ?: Fmt.DASH, modifier = Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat("היום", Fmt.usd(s.spend?.todayUsd), modifier = Modifier.weight(1f))
            Stat("בשעה האחרונה", Fmt.usd(s.spend?.lastHourUsd), modifier = Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(12.dp))
    NavRow("שימוש וקצב שריפה", "גרף שבועי לכל חשבון") { go(Screen.USAGE) }
    NavRow("מערכת", "${s.system?.skillsLive ?: Fmt.DASH} סקילים חיים · ${s.system?.skillsArchived ?: Fmt.DASH} בארכיון") { go(Screen.SYSTEM) }
    NavRow("חיבור", "צימוד, בריאות הקישור, יומן") { go(Screen.LINK) }
}

@Composable
fun NavRow(title: String, meta: String, onClick: () -> Unit) {
    SmallCard(Modifier.padding(bottom = 8.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(title, 15, C.FG); T(meta, 12, C.DIM, maxLines = 1) }
            T("›", 16, C.DIM)
        }
    }
}

/** Codex account card: bold 16 name, 13 DIM meta, 5h / Week mini-bars; the active one gets the green ring. */
@Composable
fun AccountCard(a: Account, active: Boolean, onClick: () -> Unit) {
    Card(ring = active, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T((if (a.capped) "🔒 " else "") + a.label, 16, C.FG, bold = true, modifier = Modifier.weight(1f), maxLines = 1)
            if (active) Chip("פעיל", C.GREEN)
        }
        val meta = when {
            a.capped -> "מלא · מתאפס ${Fmt.whenAt(a.cappedUntil ?: a.weeklyResetsAt)}"
            else -> "שבועי · מתאפס ${Fmt.whenAt(a.weeklyResetsAt)}"
        }
        T(meta, 13, C.DIM, modifier = Modifier.padding(top = 2.dp))
        MiniBar("5h", a.fiveHourPct)
        MiniBar("Week", a.weeklyPct)
        if (active) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Stat("קצב שריפה", Fmt.burn(a.burn1h), modifier = Modifier.weight(1f))
                Stat("יתמלא בעוד", Fmt.hours(a.fullInH), if (a.fullBeforeReset == true) C.RED else C.FG, Modifier.weight(1f))
                Stat("5h כיסוי", a.fiveHourCoverage?.let { if (it < 1.0) "חלקי " + Fmt.pct(it * 100) else "מלא" } ?: Fmt.DASH, modifier = Modifier.weight(1f))
            }
            if (a.fullBeforeReset == true) T("יתמלא לפני האיפוס", 13, C.RED, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

// ---------------------------------------------------------------- Usage

private val SERIES = listOf(Color(0xFF66BB6A), Color(0xFF64A0FF), Color(0xFFFFB74D), Color(0xFFCE93D8), Color(0xFF4DD0E1), Color(0xFFEF5350))

@Composable
fun Usage(view: LabState.View) {
    val s = view.snapshot
    var range by remember { mutableStateOf(7) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("24 ש׳", selected = range == 1, onClick = { range = 1 })
        Chip("7 ימים", selected = range == 7, onClick = { range = 7 })
        Chip("30 ימים", selected = range == 30, onClick = { range = 30 })
    }
    Spacer(Modifier.height(16.dp))
    val end = s.generatedAt ?: (System.currentTimeMillis() / 1000.0)
    val start = end - range * 86400.0
    s.accounts.forEachIndexed { i, a ->
        val color = SERIES[i % SERIES.size]
        Card(ring = a.active) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("● ", 13, color)
                T(a.label, 16, C.FG, bold = true, modifier = Modifier.weight(1f), maxLines = 1)
                T("שבועי ${Fmt.pct(a.weeklyPct)}", 13, C.DIM)
            }
            val pts = a.history.filter { it.first >= start }
            if (pts.size < 2) T("אין מספיק היסטוריה בטווח הזה", 13, C.DIM, modifier = Modifier.padding(top = 10.dp))
            else WeeklyChart(pts, start, end, color)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Stat("שריפה שעה", Fmt.burn(a.burn1h), modifier = Modifier.weight(1f))
                Stat("שריפה 3 ש׳", Fmt.burn(a.burn3h), modifier = Modifier.weight(1f))
                Stat("יתמלא בעוד", Fmt.hours(a.fullInH), if (a.fullBeforeReset == true) C.RED else C.FG, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    Card {
        T("כל החשבונות", 16, C.FG, bold = true)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat("קצב מאוחד", Fmt.burn(s.pool?.burnPctPerH), modifier = Modifier.weight(1f))
            Stat("נשאר", Fmt.pct(s.pool?.leftPct), modifier = Modifier.weight(1f))
            Stat("מלאים", "${s.pool?.capped ?: Fmt.DASH}/${s.pool?.accounts ?: Fmt.DASH}", modifier = Modifier.weight(1f))
        }
        T("קווים מקווקווים = איפוס שבועי (ירידה של 30 נק׳ ומעלה).", 12, C.DIM, modifier = Modifier.padding(top = 10.dp))
    }
}

/** Weekly % over time, 0–100, with dashed reset markers where the value drops by ≥30 points. */
@Composable
fun WeeklyChart(pts: List<Pair<Long, Double>>, start: Double, end: Double, color: Color) {
    Column(Modifier.padding(top = 10.dp)) {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val w = size.width; val h = size.height
            fun x(t: Long) = (((t - start) / (end - start)).coerceIn(0.0, 1.0) * w).toFloat()
            fun y(v: Double) = (h - (v.coerceIn(0.0, 100.0) / 100.0) * h).toFloat()
            listOf(0.0, 50.0, 100.0).forEach { g -> drawLine(C.TRACK, Offset(0f, y(g)), Offset(w, y(g)), strokeWidth = 1f) }
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
            for (i in 1 until pts.size) if (pts[i - 1].second - pts[i].second >= 30)
                drawLine(C.DIM, Offset(x(pts[i].first), 0f), Offset(x(pts[i].first), h), strokeWidth = 2f, pathEffect = dash)
            val path = Path()
            pts.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
            drawPath(path, color, style = Stroke(width = 4f))
        }
        Row(Modifier.fillMaxWidth()) {
            T(Fmt.dayAt(start.toLong()), 12, C.DIM, modifier = Modifier.weight(1f))
            T(Fmt.dayAt(end.toLong()), 12, C.DIM, modifier = Modifier.weight(1f), align = TextAlign.End)
        }
    }
}

// ---------------------------------------------------------------- Sessions

@Composable
fun Sessions(view: LabState.View) {
    val s = view.snapshot
    if (s.sessions.isEmpty()) T("אין סשנים חיים בתמונת המצב.", 15, C.DIM)
    s.sessions.sortedByDescending { it.costUsd ?: -1.0 }.forEach { x ->
        val st = Glyph.state(x, s.generatedAt)
        SmallCard(Modifier.padding(bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(Glyph.of(st), 15, Glyph.color(st), modifier = Modifier.padding(end = 10.dp))
                T(x.name?.ifBlank { null } ?: (x.id ?: Fmt.DASH), 15, C.FG, modifier = Modifier.weight(1f), maxLines = 1)
                T(Fmt.usd(x.costUsd), 15, C.FG, bold = true)
            }
            T(listOf(x.model ?: Fmt.DASH, "effort ${x.effort ?: Fmt.DASH}", "נראה ${Fmt.ago(x.seenAt?.let { t -> s.generatedAt?.let { (it - t).toLong() } })}").joinToString(" · "),
                12, C.DIM, modifier = Modifier.padding(top = 2.dp), maxLines = 1)
            MiniBar("ctx", x.ctxPct)
        }
    }
    T("● פעיל (נראה בדקתיים האחרונות) · ✓ שקט · ○ לא נראה מעל 15 דק׳", 12, C.DIM, modifier = Modifier.padding(top = 8.dp))
}

// ---------------------------------------------------------------- System

private val TIERS = listOf(Color(0xFF66BB6A), Color(0xFF64A0FF), Color(0xFFFFB74D), Color(0xFF8E8EA0), Color(0xFFEF5350))

@Composable
fun SystemScreen(view: LabState.View) {
    val sys = view.snapshot.system
    if (sys == null) { T(Fmt.DASH, 15, C.DIM); return }
    Card {
        T("סקילים", 16, C.FG, bold = true)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat("חיים", sys.skillsLive?.toString() ?: Fmt.DASH, C.GREEN, Modifier.weight(1f))
            Stat("בארכיון", sys.skillsArchived?.toString() ?: Fmt.DASH, modifier = Modifier.weight(1f))
            Stat("הועברו לארכיון", sys.archivedOn ?: Fmt.DASH, modifier = Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(12.dp))
    Card {
        T("שכבות לפי קטגוריה", 16, C.FG, bold = true)
        T("תמונת שכבות ${sys.tiersSnapshot ?: Fmt.DASH}", 13, C.DIM, modifier = Modifier.padding(top = 2.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TIERS.forEachIndexed { i, c -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c)); T(" T${i + 1}", 12, C.DIM) } }
        }
        val max = sys.tierCounts.values.maxOfOrNull { l -> l.sumOf { it ?: 0 } }?.coerceAtLeast(1) ?: 1
        sys.tierCounts.forEach { (cat, counts) ->
            val total = counts.sumOf { it ?: 0 }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                T(cat, 12, C.DIM, modifier = Modifier.width(64.dp), maxLines = 1)
                Row(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(3.dp)).background(C.TRACK)) {
                    counts.forEachIndexed { i, n -> if (n != null && n > 0) Box(Modifier.weight(n.toFloat() / max).height(10.dp).background(TIERS[i % TIERS.size])) }
                    val rest = (max - total).toFloat() / max
                    if (rest > 0f) Spacer(Modifier.weight(rest))
                }
                T(if (counts.any { it == null }) "$total+" else total.toString(), 12, C.DIM, modifier = Modifier.width(40.dp), align = TextAlign.End)
            }
            T(counts.mapIndexed { i, n -> "T${i + 1} ${n ?: Fmt.DASH}" }.joinToString(" · "), 12, C.DIM, modifier = Modifier.padding(start = 64.dp))
        }
    }
}

// ---------------------------------------------------------------- Link

@Composable
fun LinkScreen(view: LabState.View, changes: Long, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    var refresh by remember { mutableLongStateOf(0L) }
    var confirmForget by remember { mutableStateOf(false) }
    val bound = remember(changes, refresh) { Binding.isBound(ctx) }
    val paused = remember(changes, refresh) { LinkService.paused(ctx) }

    Card {
        if (!bound) {
            T("צימוד למק", 16, C.FG, bold = true)
            T("הקוד שלך", 13, C.DIM, modifier = Modifier.padding(top = 12.dp))
            val code = remember(changes, refresh) { Binding.code(ctx) }
            T(code.chunked(3).joinToString(" "), 30, C.FG, bold = true, mono = true, modifier = Modifier.padding(top = 4.dp))
            T("שלח את השורה לג׳יני שלך בצ׳אט האישי. הקוד תקף 30 דקות, ונפסל אחרי 5 ניסיונות שגויים.", 13, C.DIM, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(14.dp))
            Pill("Share with my genie", primary = true) {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, Binding.pairingLine(ctx)), "Share with my genie"))
            }
        } else {
            T("מצומד", 16, C.FG, bold = true)
            T(Binding.genie(ctx)?.ifBlank { null } ?: Fmt.DASH, 13, C.DIM, modifier = Modifier.padding(top = 2.dp))
        }
    }
    Spacer(Modifier.height(12.dp))
    Card {
        T("בריאות הקישור", 16, C.FG, bold = true)
        val heard = Link.lastHeardAt
        val rows = listOf(
            "ALPN" to "labapp/1",
            "נקודת קצה" to when { paused -> "מושהה"; Link.online -> "מאזינה"; else -> "לא מחוברת" },
            "שירות רקע" to if (LinkService.running) "פועל" else "כבוי",
            "נשמע לאחרונה" to if (heard > 0) Fmt.ago((System.currentTimeMillis() - heard) / 1000) else Fmt.DASH,
            "גיל הנתונים" to if (view.isSample) "דוגמה" else Fmt.ago(Fmt.ageSec(view.snapshot.generatedAt, System.currentTimeMillis())),
            "seq אחרון" to (view.seq?.toString() ?: Fmt.DASH),
            "היסטוריה שמורה" to "${remember(changes) { LabState.store(ctx).ringCount() }}/${SnapshotStore.RING}",
            "גרסה" to BuildConfig.VERSION_NAME,
        )
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) { T(k, 13, C.DIM, modifier = Modifier.weight(1f)); T(v, 13, C.FG) }
        }
    }
    Spacer(Modifier.height(12.dp))
    if (paused) {
        Pill("חדש את החיבור", primary = true) { LinkService.resume(ctx); Link.start(ctx); refresh++ }
        Spacer(Modifier.height(10.dp))
    }
    Pill("יומן פעולות") { go(Screen.LOG) }
    if (bound) {
        Spacer(Modifier.height(10.dp))
        Pill("שכח את הג׳יני שלי", color = C.RED) { confirmForget = true }
    }
    if (confirmForget) ConfirmDialog(
        "לשכוח את הג׳יני?", "הקישור ינותק מיד. לחיבור מחדש צריך קוד חדש מהמסך הזה.", "שכח", C.RED,
        onYes = {
            // Only here, by a tap on the phone; Link.kt has no command for it.
            Binding.forget(ctx)
            ActionLog.append(ctx, "forget", JSONObject().put("by", "user_app"))
            confirmForget = false; refresh++
        },
        onNo = { confirmForget = false },
    )
}

@Composable
fun LogScreen(changes: Long) {
    val ctx = LocalContext.current
    val rows = remember(changes) { ActionLog.rows(ctx) }
    T("רישום שאי אפשר למחוק של כל פעולה בקישור (צימוד, חיבור, תמונת מצב, סירוב, שכחה).", 13, C.DIM)
    Spacer(Modifier.height(12.dp))
    if (rows.isNotEmpty()) {
        Pill("ייצוא") {
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "labapp-log.jsonl").putExtra(Intent.EXTRA_TEXT, ActionLog.raw(ctx)), "ייצוא"))
        }
        Spacer(Modifier.height(12.dp))
    } else T("היומן ריק.", 15, C.DIM)
    rows.forEach { r ->
        val extra = r.keys().asSequence().filter { it != "t" && it != "action" }.joinToString(" ") { "$it=${r.opt(it)}" }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            T(Fmt.whenAt(r.optLong("t").toDouble()), 12, C.DIM, modifier = Modifier.width(86.dp), maxLines = 1)
            Column(Modifier.weight(1f)) {
                T(r.optString("action"), 13, C.FG, mono = true, maxLines = 1)
                if (extra.isNotEmpty()) T(extra, 12, C.DIM, mono = true, maxLines = 2)
            }
        }
    }
}

// ---------------------------------------------------------------- dialogs (Codex: #2B2B2D, flat)

@Composable
fun DialogList(title: String, items: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) = Dialog(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.DIALOG).padding(vertical = 18.dp)) {
        T(title, 16, C.FG, bold = true, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
        items.forEach { (label, f) -> T(label, 15, C.FG, modifier = Modifier.fillMaxWidth().clickable(onClick = f).padding(horizontal = 24.dp, vertical = 14.dp)) }
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, yes: String, yesColor: Color, onYes: () -> Unit, onNo: () -> Unit) = Dialog(onDismissRequest = onNo) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.DIALOG).padding(24.dp)) {
        T(title, 16, C.FG, bold = true)
        T(body, 15, C.DIM, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.End) {
            T("ביטול", 15, C.FG, bold = true, modifier = Modifier.clickable(onClick = onNo).padding(12.dp))
            T(yes, 15, yesColor, bold = true, modifier = Modifier.clickable(onClick = onYes).padding(12.dp))
        }
    }
}
