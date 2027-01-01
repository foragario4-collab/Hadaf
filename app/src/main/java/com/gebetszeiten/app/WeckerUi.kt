package com.gebetszeiten.app

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/** Wecker-Symbol (Raster 24×24). */
internal const val GLYPH_ALARM =
    "M12 6.5a7 7 0 1 0 0 14a7 7 0 1 0 0-14zM12 10v3.8l2.4 1.6M3.8 6.6L7 3.9M20.2 6.6L17 3.9"

internal const val GLYPH_BELL = "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 2H4.5zM10 21.2h4"
internal const val GLYPH_BELL_OFF = "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 2H4.5zM10 21.2h4M4 3.5l16 17"
internal const val GLYPH_CHECK = "M5 12.5l4.5 4.5L19 7.5"

private val MIN_PRESETS = listOf(5, 10, 15, 20, 30, 40, 50, 60, 90)
private val STEP_PRESETS = listOf(5, 10, 15, 20, 30)

/** Liste aller fünf Gebete mit Schalter; Antippen öffnet die Einstellungen dieses Gebets. */
@Composable
internal fun WeckerList(history: () -> Unit, open: (Kind) -> Unit) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    Section("", footer = t("wk_foot")) {
        Wecker.KINDS.forEachIndexed { i, k ->
            RowBase(i == 0, { open(k) }) {
                LabelCol(k.label, listOf(Wecker.startText(k, now), Wecker.summary(k, now)).filter { it.isNotEmpty() }.joinToString(" · "))
                IosSwitch(Prefs.weckerOn(k)) {
                    Prefs.setWeckerOn(k, it)
                    Wecker.changed(ctx)
                }
                RowChevron()
            }
        }
    }
    val last = Wecker.log().let { l -> l.firstOrNull()?.let { f -> l.filter { it.kind == f.kind && Times.today(it.at) == Times.today(f.at) } } }
    Section("") {
        ValueRow(t("wk_history"), "", first = true, sub = last?.let { it[0].kind.label + " · " + Wecker.outcome(it).second }) { history() }
    }
    WeckerGeneral()
    WeckerHints(ctx)
}

/** Verlauf: jedes Gebet je Tag mit allen Läut-Zeiten – erledigt (grün), keine Reaktion (orange), nicht geläutet (rot). */
@Composable
internal fun WeckerHistory() {
    Prefs.version.intValue
    val p = LocalPal.current
    val today = Times.today()
    val days = Wecker.log().groupBy { Times.today(it.at) }.toSortedMap(compareByDescending { it })
    if (days.isEmpty()) {
        Txt(t("wk_h_empty"), 16, color = p.sub, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp))
        return
    }
    val open = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    days.forEach { (day, rows) ->
        Txt(
            when (day) {
                today -> t("today_title")
                today.minusDays(1) -> t("yesterday")
                else -> day.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            }, 14, FontWeight.Medium, p.sub, maxLines = 1, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp)
        )
        rows.groupBy { it.kind }.entries.sortedByDescending { e -> e.value.maxOf { it.at } }.forEach { (kind, list) ->
            val (level, text) = Wecker.outcome(list)
            val c = when (level) { 0 -> Color(0xFF2FBF8F); 1 -> Color(0xFFF2A33A); else -> badColor(p) }
            val key = "$day$kind"
            val isOpen = open[key] ?: (day == today || level == 2)
            Column(
                Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp)).background(p.card)
                    .tap(scale = 0.98f) { open[key] = !isOpen }.padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(36.dp).height(36.dp).clip(RoundedCornerShape(18.dp)).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        GlyphIcon(when (level) { 0 -> GLYPH_CHECK; 1 -> GLYPH_BELL; else -> GLYPH_BELL_OFF }, c, 20.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(kind.label, 17, FontWeight.Medium, maxLines = 1)
                        Txt(text, 14, color = if (level == 2) c else p.sub, maxLines = 2)
                    }
                }
                if (isOpen) list.sortedBy { it.at }.forEach { r ->
                    Row(Modifier.fillMaxWidth().padding(start = 48.dp, top = 9.dp)) {
                        Txt(Fmt.time(r.at), 14, FontWeight.Medium, maxLines = 1)
                        Spacer(Modifier.width(12.dp))
                        Txt(Wecker.rowText(r), 14, color = if (r.how == "missed") badColor(p) else p.sub, align = TextAlign.End, maxLines = 3, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

private data class Sample(val uri: Uri?, val percent: Int, val nr: Int)

/** Hörprobe über die Wecker-Lautstärke: sample(Ton, Prozent) spielt 4 Sekunden, sample(null, 0) hält an. */
@Composable
private fun rememberSampler(): (Uri?, Int) -> Unit {
    val ctx = LocalContext.current
    var req by remember { mutableStateOf(Sample(null, 0, 0)) }
    LaunchedEffect(req) {
        val uri = req.uri
        if (uri == null || Wecker.ringing != null) return@LaunchedEffect
        val vol = AlarmVolume(ctx, req.percent)
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            mp.setDataSource(ctx, uri)
            mp.isLooping = true
            mp.setVolume(vol.gain, vol.gain)
            mp.prepare()
            vol.hold()
            mp.start()
            // läutet inzwischen der echte Wecker, sofort Platz machen
            var n = 0
            while (n < 40 && Wecker.ringing == null) {
                delay(100)
                n++
            }
        } catch (e: java.io.IOException) {
        } catch (e: IllegalStateException) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        } catch (e: SecurityException) {
        } finally {
            mp.release()
            vol.restore()
        }
    }
    return { uri, percent -> req = Sample(uri, percent, req.nr + 1) }
}

/** Allgemein: Ton und Lautstärke für alle Gebete, die nichts Eigenes eingestellt haben. */
@Composable
private fun WeckerGeneral() {
    val ctx = LocalContext.current
    Prefs.version.intValue   // neu zeichnen, sobald sich eine Einstellung ändert
    val sample = rememberSampler()
    var open by remember { mutableStateOf(false) }
    val tone = Prefs.weckerToneAll
    Section(t("wk_general"), footer = t("wk_volume_sub")) {
        ValueRow(t("mode_tone"), Wecker.toneLabel(tone), first = true) {
            open = !open
            if (!open) sample(null, 0)
        }
        if (open) Wecker.tones().forEach { id ->
            CheckRow(Wecker.toneLabel(id), tone == id) {
                Prefs.weckerToneAll = id
                sample(Wecker.toneUri(ctx, Kind.DHUHR, id), Prefs.weckerVol)
            }
        }
        VolumeRow(Prefs.weckerVol) {
            Prefs.weckerVol = it
            Wecker.schedule(ctx)
            sample(Wecker.toneUri(ctx, Kind.DHUHR, Prefs.weckerToneAll), it)
        }
    }
}

/** Zeile mit Lautstärke-Regler; [onSet] kommt erst beim Loslassen. */
@Composable
private fun VolumeRow(saved: Int, onSet: (Int) -> Unit) {
    val p = LocalPal.current
    var value by remember(saved) { mutableIntStateOf(saved) }
    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(p.line))
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Txt(t("wk_volume"), 17, maxLines = 1, modifier = Modifier.weight(1f))
            Txt("$value %", 16, color = p.sub, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        VolumeSlider(value, 10, 100, onChange = { value = it }) { onSet(value) }
    }
}

/** Regler über die ganze Breite: ziehen oder antippen, stufenlos in 1-%-Schritten. */
@Composable
private fun VolumeSlider(value: Int, min: Int, max: Int, onChange: (Int) -> Unit, onDone: () -> Unit) {
    val p = LocalPal.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    fun at(x: Float, width: Float, knob: Float): Int {
        val f = ((x - knob) / (width - 2 * knob).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return Math.round(min + (max - min) * (if (rtl) 1f - f else f))
    }
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(44.dp)
            .pointerInput(rtl) {
                detectTapGestures { change(at(it.x, size.width.toFloat(), 14.dp.toPx())); done() }
            }
            .pointerInput(rtl) {
                detectHorizontalDragGestures(
                    onDragStart = { change(at(it.x, size.width.toFloat(), 14.dp.toPx())) },
                    onDragEnd = { done() }, onDragCancel = { done() }
                ) { c, _ ->
                    c.consume()
                    change(at(c.position.x, size.width.toFloat(), 14.dp.toPx()))
                }
            }
    ) {
        val k = 14.dp.toPx()
        val y = size.height / 2
        val f = (value - min).toFloat() / (max - min)
        val x = k + (size.width - 2 * k) * (if (rtl) 1f - f else f)
        val from = if (rtl) size.width - k else k
        val w = 6.dp.toPx()
        val round = androidx.compose.ui.graphics.StrokeCap.Round
        drawLine(p.fill, Offset(k, y), Offset(size.width - k, y), w, round)
        drawLine(p.accent, Offset(from, y), Offset(x, y), w, round)
        drawCircle(Color.Black.copy(alpha = 0.18f), k, Offset(x, y + 1.dp.toPx()))
        drawCircle(Color.White, k - 1.dp.toPx(), Offset(x, y))
    }
}

/** Nur wenn etwas das Läuten verhindern würde: „Bitte nicht stören“ komplett oder Vollbild nicht erlaubt. */
@Composable
private fun WeckerHints(ctx: Context) {
    val full = Wecker.canFullScreen(ctx)
    // „Bitte nicht stören“ in der Stufe „Lautlos komplett“ sperrt auch Wecker
    val dnd = ctx.getSystemService(android.app.NotificationManager::class.java)?.currentInterruptionFilter ==
        android.app.NotificationManager.INTERRUPTION_FILTER_NONE
    val red = badColor(LocalPal.current)
    val restr = Wecker.restricted(ctx)
    if (full && !dnd && !restr) return
    Section("") {
        if (dnd) ButtonRow(t("wk_dnd"), first = true, color = red) {
            try { ctx.startActivity(Intent("android.settings.ZEN_MODE_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
        }
        if (restr) ButtonRow(t("wk_h_restr"), first = !dnd, color = red) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
        }
        if (!full) ButtonRow(t("wk_fsi"), first = !dnd && !restr, color = red) {
            try {
                ctx.startActivity(
                    Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) { }
        }
    }
}

/** Wecker eines Gebets: an/aus, Weckzeiten, Abstand, Ton, Vibration, Vorschau und Probe. */
@Composable
internal fun WeckerEditor(kind: Kind) {
    val ctx = LocalContext.current
    val p = LocalPal.current
    val rev = Prefs.version.intValue   // neu zeichnen, sobald sich eine Einstellung ändert
    val now = remember(rev, kind) { System.currentTimeMillis() }
    var openStart by remember(kind) { mutableIntStateOf(-1) }
    var openStep by remember(kind) { mutableStateOf(false) }
    var openTone by remember(kind) { mutableStateOf(false) }
    val sample = rememberSampler()

    val on = Prefs.weckerOn(kind)
    val starts = Prefs.weckerStarts(kind)
    val step = Prefs.weckerStep(kind)
    val win = remember(rev, kind) { Wecker.window(kind, now) }

    fun save(l: List<WeckStart>) {
        Prefs.setWeckerStarts(kind, l)
        Wecker.changed(ctx)
    }

    Section("", footer = if (on) win?.let { (_, end) -> t("wk_end_is", kind.label, end.title, Fmt.time(end.at)) } else t("wk_foot")) {
        ToggleRow(t("wk_on"), on, first = true) {
            Prefs.setWeckerOn(kind, it)
            Wecker.changed(ctx)
        }
        if (on) {
            starts.forEachIndexed { i, s ->
                val isOpen = openStart == i
                val at = win?.let { (ev, end) -> Wecker.startAt(ev, end, s).takeIf { x -> x < end.at } }
                RowBase(false, { openStart = if (isOpen) -1 else i }) {
                    LabelCol(
                        Wecker.startLabel(s),
                        if (at == null) t("wk_none")
                        else listOf(Wecker.dayLabel(at, now), t("wk_from", Fmt.time(at))).filter { it.isNotEmpty() }.joinToString(" ")
                    )
                    Txt(t("wk_every", step), 15, color = p.sub, maxLines = 1)
                    RowChevron()
                }
                if (isOpen) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WideSeg(listOf(t("wk_s0"), t("wk_s1"), t("wk_s2")), s.base) { b ->
                        save(starts.toMutableList().also { it[i] = WeckStart(b, if (b == 1) s.min else s.min.coerceAtLeast(1)) })
                    }
                    MinutePick(s.min, MIN_PRESETS, if (s.base == 1) 0 else 1, 240) { m ->
                        save(starts.toMutableList().also { it[i] = s.copy(min = m) })
                    }
                    if (starts.size > 1) Box(
                        Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(11.dp)).background(badColor(p).copy(alpha = 0.12f))
                            .tap(scale = 0.97f) {
                                openStart = -1
                                save(starts.filterIndexed { j, _ -> j != i })
                            },
                        contentAlignment = Alignment.Center
                    ) { Txt(t("delete"), 15, FontWeight.SemiBold, badColor(p), maxLines = 1) }
                }
            }
            if (starts.size < 5) ButtonRow("+ " + t("wk_add"), color = accentBlue(p)) {
                val add = listOf(WeckStart(1, 10), WeckStart(2, 50), WeckStart(0, 10), WeckStart(2, 30), WeckStart(1, 30))
                    .firstOrNull { it !in starts } ?: WeckStart(2, 20)
                openStart = starts.size
                save(starts + add)
            }
        }
    }
    if (!on) return

    // Vorschau: genau diese Zeiten läutet er
    val up = remember(rev, kind) { Wecker.upcoming(kind, now) }
    Section(t("wk_next") + (up.firstOrNull()?.let { r -> Wecker.dayLabel(r.at, now).let { if (it.isEmpty()) "" else " · $it" } } ?: "")) {
        val ts = up.map { Fmt.time(it.at) }
        Txt(
            when {
                ts.isEmpty() -> t("wk_none")
                ts.size <= 10 -> ts.joinToString("  ·  ")
                else -> ts.take(7).joinToString("  ·  ") + "  …  " + ts.last() + "  (" + ts.size + "×)"
            },
            16, FontWeight.Medium, align = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)
        )
    }

    Section("") {
        ValueRow(t("wk_step"), t("wk_every", step), first = true) { openStep = !openStep }
        if (openStep) Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            MinutePick(step, STEP_PRESETS, 1, 60) {
                Prefs.setWeckerStep(kind, it)
                Wecker.changed(ctx)
            }
        }
        // Ton und Lautstärke: wie allgemein oder nur für dieses Gebet eigene
        val own = Prefs.weckerToneOwn(kind)
        ValueRow(t("mode_tone"), if (own == null) t("wk_general") else Wecker.toneLabel(own), sub = if (own == null) Wecker.toneLabel(Prefs.weckerToneAll) else null) {
            openTone = !openTone
            if (!openTone) sample(null, 0)
        }
        if (openTone) {
            CheckRow(t("wk_general") + " · " + Wecker.toneLabel(Prefs.weckerToneAll), own == null) {
                Prefs.setWeckerToneOwn(kind, null)
                sample(Wecker.toneUri(ctx, kind), Prefs.weckerVolFor(kind))
            }
            Wecker.tones().forEach { id ->
                CheckRow(Wecker.toneLabel(id), own == id) {
                    Prefs.setWeckerToneOwn(kind, id)
                    sample(Wecker.toneUri(ctx, kind), Prefs.weckerVolFor(kind))
                }
            }
        }
        val ownVol = Prefs.weckerVolOwn(kind)
        ToggleRow(t("wk_volume_own"), ownVol >= 0, sub = if (ownVol >= 0) null else t("wk_general") + " · " + Prefs.weckerVol + " %") {
            Prefs.setWeckerVolOwn(kind, if (it) Prefs.weckerVol else -1)
            Wecker.schedule(ctx)
        }
        if (ownVol >= 0) VolumeRow(ownVol) {
            Prefs.setWeckerVolOwn(kind, it)
            Wecker.schedule(ctx)
            sample(Wecker.toneUri(ctx, kind), it)
        }
        ToggleRow(t("wk_vib"), Prefs.weckerVib(kind)) { Prefs.setWeckerVib(kind, it) }
    }

    WeckerHints(ctx)
    Section("") {
        ButtonRow(t("wk_test"), first = true) {
            sample(null, 0)
            Wecker.test(ctx, kind)
        }
    }
}

/** Auswahl über die ganze Breite. */
@Composable
private fun WideSeg(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val p = LocalPal.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(p.fill).padding(2.dp)) {
        options.forEachIndexed { i, o ->
            Box(
                Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(7.dp))
                    .background(if (i == selected) p.seg else Color.Transparent)
                    .tap(scale = 0.97f) { onSelect(i) },
                contentAlignment = Alignment.Center
            ) {
                Txt(
                    o, 14, if (i == selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                    align = TextAlign.Center, modifier = Modifier.padding(horizontal = 3.dp)
                )
            }
        }
    }
}

/** Minuten wählen: schnelle Werte zum Antippen, darunter auf die Minute genau mit − und +. */
@Composable
private fun MinutePick(value: Int, presets: List<Int>, min: Int, max: Int, onChange: (Int) -> Unit) {
    val p = LocalPal.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { m ->
                val on = m == value
                Box(
                    Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(if (on) p.accent else p.fill)
                        .tap(scale = 0.94f) { onChange(m) }.widthIn(min = 46.dp).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) { Txt("$m", 15, FontWeight.SemiBold, if (on) Color.White else p.text, maxLines = 1) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StepKey("−") { onChange((value - 1).coerceIn(min, max)) }
            Txt(t("min_short", value), 20, FontWeight.SemiBold, align = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f))
            StepKey("+") { onChange((value + 1).coerceIn(min, max)) }
        }
    }
}

@Composable
private fun StepKey(label: String, onClick: () -> Unit) {
    Box(
        Modifier.width(64.dp).height(38.dp).clip(RoundedCornerShape(10.dp)).background(LocalPal.current.fill).tap(scale = 0.92f, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Txt(label, 21, maxLines = 1) }
}

/** Weckbildschirm über der Sperre. Schließt sich, sobald nicht mehr geläutet wird. */
class WeckerActivity : ComponentActivity() {
    companion object {
        /** Ist der Weckbildschirm gerade zu sehen? */
        @Volatile var shown = false
    }

    override fun onStart() {
        super.onStart()
        shown = true
        WeckerService.onShown(this)
    }

    override fun onStop() {
        shown = false
        // Ein-/Aus-Taste oder weggewischt: läutet weiter, dann spielt das System
        WeckerService.checkLater(this, 1_500L)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        load(intent)
        if (Wecker.ringing == null && waiting == null) {
            finish()
            return
        }
        setContent {
            val dir = if (Prefs.lang.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            androidx.compose.material3.MaterialTheme(colorScheme = materialScheme(DarkPal), typography = AppType) { CompositionLocalProvider(LocalPal provides DarkPal, LocalLayoutDirection provides dir) {
                val ring = Wecker.ringing
                val r = ring ?: waiting
                // läutet es, während der Zwischen-Bildschirm offen ist, gilt danach nur noch das Läuten
                LaunchedEffect(ring == null, waiting) {
                    if (ring != null) waiting = null else if (waiting == null) finish()
                }
                if (r != null) RingScreen(
                    r,
                    onSnooze = { if (ring != null) Wecker.snooze(this) else waiting = null },
                    onAwake = {
                        waiting = null
                        Wecker.awake(this, r.ev.kind, r.ev.at, r.test)
                    }
                )
                else Box(Modifier.fillMaxSize().background(Color(0xFF0B0E16)))
            } }
        }
    }

    /** Zwischen zwei Läut-Zeiten geöffnet (aus der Mitteilung nach dem Schlummern). */
    private var waiting by mutableStateOf<WeckRing?>(null)

    private fun load(i: Intent?) {
        if (i?.action != "wait") return
        val now = System.currentTimeMillis()
        val k = Kind.entries.firstOrNull { it.name == i.getStringExtra("kind") } ?: return
        val at = i.getLongExtra("at", 0L)
        val n = Wecker.rings(k, now).firstOrNull { it.at > now && Math.abs(it.ev.at - at) < 6 * 3600_000L } ?: return
        waiting = WeckRing(now, n.ev, n.end, n.at)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        load(intent)
    }
}

/** „Ich bin wach“: muss 3 Sekunden gehalten werden, damit man ihn im Halbschlaf nicht erwischt. */
@Composable
private fun HoldButton(onDone: () -> Unit) {
    val fill = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val done by rememberUpdatedState(onDone)
    Box(
        Modifier.widthIn(max = 460.dp).fillMaxWidth(0.8f).height(62.dp).clip(RoundedCornerShape(31.dp)).background(Color(0xFF1B2030))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val run = scope.launch {
                        fill.animateTo(1f, tween(3000, easing = LinearEasing))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        done()
                    }
                    tryAwaitRelease()
                    if (fill.value < 1f) {
                        run.cancel()
                        scope.launch { fill.animateTo(0f, tween(200)) }
                    }
                })
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(fill.value).background(Color(0xFF3A4560)))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(t("wk_awake"), 16, FontWeight.SemiBold, Color(0xFFC9D0DC), maxLines = 1)
            Txt(t("wk_hold"), 13, color = Color(0xFF8A93A6), maxLines = 1)
        }
    }
}

@Composable
private fun RingScreen(r: WeckRing, onSnooze: () -> Unit, onAwake: () -> Unit) {
    val sub = Color(0xFF8A93A6)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val before = now < r.ev.at
    // erstes Läuten am nächsten Tag (gleiches Gebet, neue Zeit)
    val tomorrow = remember(r) { Wecker.rings(r.ev.kind, r.at).firstOrNull { it.ev.at > r.ev.at + 6 * 3600_000L } }
    // Zurück-Geste beendet das Läuten nicht aus Versehen
    androidx.activity.compose.BackHandler { }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF0B0E16)).systemBarsPadding().padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(36.dp))
        Txt(t("wk") + " · " + r.ev.title, 17, FontWeight.Medium, sub, maxLines = 1)
        Spacer(Modifier.height(18.dp))
        androidx.compose.material3.Text(
            Fmt.time(now), color = Color.White, maxLines = 1, softWrap = false,
            style = TextStyle(
                fontFamily = GSans,
                fontSize = if (Prefs.use24) 92.sp else 64.sp, fontWeight = FontWeight.Medium,
                letterSpacing = (-2).sp, fontFeatureSettings = "tnum"
            )
        )
        Spacer(Modifier.height(6.dp))
        Txt(
            if (before) t("wk_starts", r.ev.title, Fmt.duration(r.ev.at - now))
            else t("wk_since", r.ev.title, Fmt.duration((now - r.ev.at) / 60_000L * 60_000L)),
            18, color = Color(0xFFC9D0DC), align = TextAlign.Center, maxLines = 2
        )
        Spacer(Modifier.height(26.dp))
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth(0.86f).clip(RoundedCornerShape(22.dp)).background(Color(0xFF1B2030)).padding(vertical = 18.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val target = if (before) r.ev else r.end
            Txt(if (before) t("wk_begin_in") else t("wk_end_in"), 15, color = sub, maxLines = 1)
            Txt(WidgetPainter.cd((target.at - now).coerceAtLeast(0L)), 40, FontWeight.Medium, Color.White, maxLines = 1)
            Txt(target.title + " " + Fmt.time(target.at), 15, color = sub, maxLines = 1)
        }
        // „Ich bin wach“ liegt weg vom Daumen und muss gehalten werden; unten nur das große Schlummern
        Spacer(Modifier.weight(1f))
        HoldButton(onAwake)
        Spacer(Modifier.weight(1f))
        if (r.next != null) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(36.dp)).background(Color(0xFFF2A33A))
                    .tap(scale = 0.97f, onClick = onSnooze).padding(vertical = 11.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
            ) {
                Txt(t("wk_snooze"), 20, FontWeight.SemiBold, Color(0xFF3A2200), maxLines = 1)
                Txt(t("wk_again", Fmt.time(r.next)), 14, color = Color(0xFF3A2200), maxLines = 1)
            }
        } else {
            Txt(t("wk_last"), 15, color = Color(0xFFF2A33A), align = TextAlign.Center)
        }
        Spacer(Modifier.height(16.dp))
        Txt(tomorrow?.let { t("wk_tom", Fmt.time(it.at)) } ?: "", 14, color = sub, align = TextAlign.Center, maxLines = 1)
        Spacer(Modifier.height(20.dp))
    }
}
