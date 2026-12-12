package com.gebetszeiten.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.roundToInt

/** Nächstes Gebet einer Moschee: (Titel, Adhan, Iqamah?) – nutzt die Zeiten der Moschee, falls vorhanden. */
internal fun nextFor(m: Mosque, evs: List<Ev>, now: Long): Triple<String, String, String?>? {
    val n = evs.firstOrNull { it.at > now && it.kind.prayer } ?: return null
    val friday = n.kind == Kind.DHUHR && n.day.dayOfWeek == java.time.DayOfWeek.FRIDAY
    val key = if (friday && (m.adhan.containsKey("JUMUAH") || m.iqamah.containsKey("JUMUAH"))) "JUMUAH" else n.kind.name
    val adhan = m.adhan[key] ?: Fmt.time(n.at)
    return Triple(n.title, adhan, m.iqamah[key])
}

private fun hasTimes(m: Mosque) = m.adhan.isNotEmpty() || m.iqamah.isNotEmpty()

/** Geschätzte Fahr-/Gehzeit in Minuten (Stadtverkehr ~28 km/h + 2 Min Parken, zu Fuß 4,8 km/h). */
internal fun travelMin(distM: Float, mode: Int): Int =
    if (mode == 0) ((distM / 1000f * 1.35f) / 28f * 60f + 2f).roundToInt()
    else ((distM / 1000f * 1.25f) / 4.8f * 60f).roundToInt().coerceAtLeast(1)

/** Nächste noch kommende Iqamah einer Moschee: (Gebet, Adhan-Text, Iqamah-Zeitpunkt). */
/**
 * Relevante Iqamah: die erste, die bei Ankunft höchstens 20 Min vorbei ist.
 * Wer später ankommt, verpasst das Gebet wahrscheinlich – dann zählt das nächste.
 */
internal fun nextIqamah(m: Mosque, evs: List<Ev>, now: Long, arrival: Long = now): Triple<Ev, String, Long>? {
    if (m.iqamah.isEmpty()) return null
    for (e in evs) {
        if (!e.kind.prayer || e.at < now - 3 * 3600_000L) continue
        val key = if (e.isJumuah && m.iqamah.containsKey("JUMUAH")) "JUMUAH" else e.kind.name
        val iq = m.iqamah[key] ?: continue
        val parts = iq.split(":")
        val ms = try {
            e.day.atTime(parts[0].toInt(), parts[1].toInt()).atZone(Times.zone()).toInstant().toEpochMilli()
        } catch (ex: Exception) {
            continue
        }
        if (ms >= arrival - 20 * 60_000L && ms > now - 30 * 60_000L) return Triple(e, m.adhan[key] ?: Fmt.time(e.at), ms)
    }
    return null
}

/** Ankunfts-Hinweis: Text + Farbe. */
internal fun arrivalChip(iqMs: Long?, now: Long, travel: Int): Pair<String, Color> {
    val arr = now + travel * 60_000L
    if (iqMs == null) return t("arr_none", Fmt.time(arr)) to Color(0xFF8E8E93)
    val diff = ((iqMs - arr) / 60_000L).toInt()
    return when {
        diff >= 3 -> t("arr_ok", Fmt.time(arr), diff) to Color(0xFF248A3D)
        diff >= 0 -> t("arr_tight", Fmt.time(arr), diff) to Color(0xFFB25000)
        diff > -6 -> t("arr_late", Fmt.time(arr), -diff) to Color(0xFFC93400)
        else -> t("arr_missed") to Color(0xFFD70015)
    }
}

@Composable
internal fun ArrivalChip(text: String, color: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.13f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Txt(text, 13, FontWeight.SemiBold, color, maxLines = 1)
    }
}


/**
 * Blatt zum Hoch- und Runterziehen (wie Apple Karten):
 * unten nur die Anzahl, hochgezogen die Liste, beim Antippen die Moschee mit Zeiten.
 */
@Composable
fun BoxScope.MosqueBottomSheet(
    mosques: List<Mosque>,
    selected: Mosque?,
    lat: Double,
    lng: Double,
    now: Long,
    status: String?,
    gpsOff: Boolean = false,
    onPick: (Mosque) -> Unit,
    onClose: () -> Unit,
    onEdit: (Mosque) -> Unit,
    onRemove: (Mosque) -> Unit,
    onUpdated: (Mosque) -> Unit,
    onHide: (Mosque) -> Unit = {},
    onReport: (Mosque) -> Unit = {},
    onReload: () -> Unit = {},
    onMove: (Mosque) -> Unit = {},
    onCover: (Float) -> Unit = {}
) {
    val ctx = LocalContext.current
    val p = LocalPal.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var parentPx by remember { mutableFloatStateOf(0f) }
    val peekDp = 72.dp
    val peekPx = with(density) { peekDp.toPx() }
    // Unten liegt die schwebende Leiste: das Blatt geht darunter weiter, alle Höhen zählen ab ihrer Oberkante
    val barDp = LocalBottomBar.current
    val barPx = with(density) { barDp.toPx() }
    val listMaxPx = maxOf(peekPx + 1f, if (parentPx > 0f) parentPx * 0.86f - barPx else with(density) { 420.dp.toPx() })
    // Moschee angetippt: halb offen (Route + Zeiten) oder ganz hochgezogen (alles auf einem Bildschirm)
    // ganz oben bleibt die Statusleiste frei (sonst lag die Route unter Uhrzeit und Akku)
    val topInset = WindowInsets.statusBars.getTop(density).toFloat()
    val fullPx = maxOf(peekPx + 1f, if (parentPx > 0f) parentPx - barPx - topInset - with(density) { 8.dp.toPx() } else with(density) { 640.dp.toPx() })
    // Halb offen ist genau so hoch wie Kopf + Inhalt der halben Ansicht – kein leerer Platz darunter
    var headerPx by remember { mutableFloatStateOf(0f) }
    var halfPx by remember(selected?.id) { mutableFloatStateOf(0f) }
    val midPx = maxOf(
        peekPx + 1f,
        minOf(
            fullPx - 1f,
            if (halfPx > 0f && headerPx > 0f) headerPx + halfPx
            else if (parentPx > 0f) parentPx * 0.70f else with(density) { 460.dp.toPx() }
        )
    )
    val maxPx = if (selected != null) fullPx else listMaxPx
    val h = remember { Animatable(peekPx) }
    // Position der Liste bleibt erhalten, auch während eine Moschee offen ist
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // wantMid: das Blatt soll eingeklappt sein (Route + Zeiten). Erst wenn man selbst hochzieht, wird es „ganz“.
    // So zeigt eine Moschee aus der hochgezogenen Liste nie kurz oder dauerhaft die ausgeklappte Ansicht.
    var wantMid by remember { mutableStateOf(false) }
    val full = selected != null && !wantMid && h.value > (midPx + fullPx) / 2f

    // Der Karte melden, wie viel unten verdeckt ist (erst wenn das Blatt zur Ruhe kommt)
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { if (h.isRunning) -1f else h.value + barPx }
            .collectLatest { v ->
                if (v >= 0f) {
                    kotlinx.coroutines.delay(220)
                    onCover(v)
                }
            }
    }
    // Höhe der Liste, bevor eine Moschee geöffnet wurde – beim Schließen geht es genau dorthin zurück
    var listH by remember { mutableFloatStateOf(-1f) }
    var hadSel by remember { mutableStateOf(false) }
    // Moschee angetippt (auch aus der hochgezogenen Liste): immer zuerst eingeklappt
    LaunchedEffect(selected?.id) {
        if (selected != null) {
            if (!hadSel) listH = h.value
            hadSel = true
            wantMid = true
        } else {
            wantMid = false
            val back = if (hadSel && listH > 0f) listH.coerceIn(peekPx, listMaxPx) else minOf(h.value, listMaxPx)
            hadSel = false
            if (kotlin.math.abs(h.value - back) > 1f) h.animateTo(back, spring(dampingRatio = 0.85f, stiffness = 380f))
        }
    }
    // Zurück-Taste/-Geste: erst die Moschee schließen, dann die hochgezogene Liste einklappen – nicht die App verlassen
    val mapActive = LocalMapActive.current
    androidx.activity.compose.BackHandler(enabled = mapActive && (selected != null || h.value > peekPx + 1f)) {
        if (selected != null) onClose()
        else scope.launch { h.animateTo(peekPx, spring(dampingRatio = 0.85f, stiffness = 380f)) }
    }
    // Ziel folgt der gemessenen Höhe: ändert sie sich während der Bewegung, wird einfach neu angesteuert
    LaunchedEffect(wantMid, midPx, selected?.id) {
        if (selected != null && wantMid) h.animateTo(midPx, spring(dampingRatio = 0.85f, stiffness = 380f))
    }

    /** Einrasten nach dem Ziehen – vom Kopf aus oder aus dem Inhalt heraus (velocity > 0 = nach unten). */
    suspend fun settle(velocity: Float) {
        if (selected != null) {
            // halb ↔ ganz; weit nach unten gewischt = schließen
            val v = h.value
            when {
                velocity > 1400f && v < midPx -> onClose()
                v < midPx - with(density) { 110.dp.toPx() } -> onClose()
                velocity < -600f -> { wantMid = false; h.animateTo(fullPx, spring(dampingRatio = 0.85f)) }
                velocity > 600f -> wantMid = true
                v > (midPx + fullPx) / 2f -> { wantMid = false; h.animateTo(fullPx, spring(dampingRatio = 0.85f)) }
                else -> wantMid = true
            }
        } else {
            val target = when {
                velocity < -600f -> maxPx
                velocity > 600f -> peekPx
                h.value > (peekPx + maxPx) / 2f -> maxPx
                else -> peekPx
            }
            h.animateTo(target, spring(dampingRatio = 0.85f))
        }
    }

    // Ziehen aus dem Inhalt heraus: erst das Blatt hoch bis ganz oben, dann scrollt der Inhalt.
    // Nach unten: erst der Inhalt bis oben, dann geht das Blatt mit nach unten.
    val lowPx = peekPx
    val sheetScroll = remember(selected?.id, maxPx, lowPx, midPx, fullPx) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            var cur = Float.NaN
            var moved = false
            private fun move(to: Float) {
                cur = to
                moved = true
                wantMid = false
                scope.launch { h.snapTo(to) }
            }

            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return androidx.compose.ui.geometry.Offset.Zero
                val dy = available.y
                val base = if (cur.isNaN()) h.value else cur
                if (dy < 0f && base < maxPx - 0.5f) {
                    val nv = (base - dy).coerceAtMost(maxPx)
                    move(nv)
                    return androidx.compose.ui.geometry.Offset(0f, -(nv - base))
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return androidx.compose.ui.geometry.Offset.Zero
                val dy = available.y
                val base = if (cur.isNaN()) h.value else cur
                if (dy > 0f && base > lowPx + 0.5f) {
                    val nv = (base - dy).coerceAtLeast(lowPx)
                    move(nv)
                    return androidx.compose.ui.geometry.Offset(0f, base - nv)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                val wasMoved = moved
                cur = Float.NaN
                moved = false
                if (!wasMoved) return androidx.compose.ui.unit.Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }

    val evs = remember(now / 60_000L) { Times.around(now) }
    val sortMode = Prefs.sortMode
    val mode = Prefs.travelMode
    val nearBy = Prefs.nearBy
    // Sortierung oder Fahrt/Fuß gewechselt → Liste wieder ganz oben
    var firstSort by remember { mutableStateOf(true) }
    LaunchedEffect(sortMode, mode, nearBy) {
        if (firstSort) { firstSort = false; return@LaunchedEffect }
        try { listState.scrollToItem(0) } catch (e: Exception) { }
    }
    // Neue Position (> ~100 m) oder Moscheen fertig geladen → Liste wieder ganz oben, damit die nächste oben steht
    val posKey = (lat * 1000).toInt() to (lng * 1000).toInt()
    val hasList = mosques.isNotEmpty()
    var firstPos by remember { mutableStateOf(true) }
    LaunchedEffect(posKey, hasList) {
        if (firstPos) { firstPos = false; return@LaunchedEffect }
        if (selected != null) return@LaunchedEffect
        try { listState.scrollToItem(0) } catch (e: Exception) { }
    }
    // Echte Routenzeiten (OpenStreetMap) für die nächsten Moscheen holen
    var routeSec by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    LaunchedEffect(mosques.size, (lat * 500).toInt(), (lng * 500).toInt(), mode) {
        val near = mosques.sortedBy { Mosques.distance(lat, lng, it.lat, it.lng) }.take(40)
        routeSec = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            Routing.durations(lat, lng, near, mode)
        }
    }
    // Adressen (und fehlende Zeiten) für die nächsten Orte im Hintergrund nachladen
    val addrs = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    LaunchedEffect(selected?.id) {
        val m = selected ?: return@LaunchedEffect
        if (Places.isPlace(m) || m.address.isNotBlank() || addrs.containsKey(m.id)) return@LaunchedEffect
        val a = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { try { Mosques.lookupAddress(ctx, m) } catch (e: Exception) { null } }
        if (!a.isNullOrBlank()) addrs[m.id] = a
    }
    LaunchedEffect(mosques.size, (lat * 200).toInt(), (lng * 200).toInt()) {
        val near = mosques.filter { !Places.isPlace(it) }
            .sortedBy { Mosques.distance(lat, lng, it.lat, it.lng) }.take(15)
        for (m in near) {
            if (m.address.isNotBlank() || addrs.containsKey(m.id)) continue
            val a = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Mosques.lookupAddress(ctx, m) }
            if (!a.isNullOrBlank()) addrs[m.id] = a
            kotlinx.coroutines.delay(1100) // Regeln der Adresssuche: höchstens 1 Anfrage pro Sekunde
        }
        var found = false
        for (m in near) {
            // auch Moscheen mit Adhan, aber ohne Iqamah weiter suchen (z. B. nur die Kurzbeschreibung gelesen)
            if (m.iqamah.isNotEmpty() || !Mosques.shouldAutoFind(ctx, m.id)) continue
            val withAddr = if (m.address.isBlank()) m.copy(address = addrs[m.id] ?: "") else m
            val d = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { Mosques.findTimes(withAddr) } catch (e: Exception) { null }
            }
            if (d != null && (d.adhan.isNotEmpty() || d.iqamah.isNotEmpty())) {
                Mosques.attachLink(ctx, m, d)
                found = true
            }
        }
        if (found) onReload()
    }
    val sorted = remember(mosques, lat, lng, sortMode, nearBy, mode, routeSec, now / 60_000L) {
        val byDist = mosques.distinctBy { it.id }
            .map { it to Mosques.distance(lat, lng, it.lat, it.lng) }.sortedBy { it.second }.take(80)
        when {
            sortMode == 1 -> byDist.sortedWith(compareBy({ nextIqamah(it.first, evs, now)?.third ?: Long.MAX_VALUE }, { it.second }))
            // nach Zeit: echte Fahr-/Gehzeit (sonst aus der Entfernung geschätzt), bei gleicher Zeit die nähere zuerst
            nearBy == 0 -> byDist.sortedWith(compareBy({ Routing.minutes(routeSec[it.first.id], it.second, mode) }, { it.second }))
            else -> byDist
        }
    }
    val expanded = h.value > (peekPx + maxPx) / 2f

    fun toggle() {
        scope.launch { h.animateTo(if (expanded) peekPx else maxPx, spring(dampingRatio = 0.85f)) }
    }

    // Unsichtbarer Messer für die verfügbare Höhe
    Box(Modifier.matchParentSize().onSizeChanged { parentPx = it.height.toFloat() })

    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(with(density) { h.value.coerceIn(peekPx, maxPx).toDp() } + barDp)
            .shadow(10.dp, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(p.card)
            .padding(bottom = barDp)
            .nestedScroll(sheetScroll)
    ) {
        // Griff + Kopf: ziehen oder antippen
        Column(
            Modifier
                .fillMaxWidth()
                .onSizeChanged { headerPx = it.height.toFloat() }
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        wantMid = false
                        scope.launch { h.snapTo((h.value - delta).coerceIn(peekPx, maxPx)) }
                    },
                    onDragStopped = { velocity -> settle(velocity) }
                )
                .tap {
                    if (selected == null) toggle()
                    else if (full) wantMid = true
                    else { wantMid = false; scope.launch { h.animateTo(fullPx, spring(dampingRatio = 0.85f)) } }
                }
                .then(if (selected == null) Modifier.height(peekDp) else Modifier)
                .padding(start = 16.dp, end = if (selected == null) 16.dp else 12.dp, top = 8.dp, bottom = 10.dp)
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(36.dp, 5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(p.line)
            )
            Box(Modifier.height(8.dp))
            if (selected == null) {
                // mittig, ruhig und elegant: beim Laden ein feiner Ladekreis, danach Anzahl und Aufteilung
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val mCount = sorted.count { it.first.category == "Moschee" }
                    val oCount = sorted.size - mCount
                    if (status == t("loading_mosques")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(15.dp), color = p.sub, strokeWidth = 2.dp, trackColor = p.line
                            )
                            Spacer(Modifier.width(9.dp))
                            Txt(t("loading_mosques"), 15, FontWeight.Medium, p.sub, maxLines = 1)
                        }
                    } else if (status != null || sorted.isEmpty()) {
                        Txt(status ?: t("none_loaded"), 15, FontWeight.Medium, p.sub, maxLines = 1, align = TextAlign.Center)
                    } else if (gpsOff) {
                        // Standort aus: ehrlich sagen, um welchen Ort herum gesucht wird
                        Txt(t("places_in", Prefs.place.substringBefore(",").trim()), 16, FontWeight.SemiBold, maxLines = 1, align = TextAlign.Center)
                        Txt(t("gps_off_around"), 13, color = p.sub, maxLines = 1, align = TextAlign.Center)
                    } else {
                        Txt(t("n_places", sorted.size), 16, FontWeight.SemiBold, maxLines = 1, align = TextAlign.Center)
                        Txt(t("count_split", mCount, oCount), 13, color = p.sub, maxLines = 1, align = TextAlign.Center)
                    }
                }
            } else {
                // Kopf: Symbol · Name · Art und Entfernung · (hochgezogen: Stern „Meine Moschee“) · Schließen
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KindIcon(selected.category, 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(NameFmt.name(selected.name), 19, FontWeight.Bold, maxLines = 1)
                        val adrSel = if (Places.isPlace(selected)) "" else selected.address.ifBlank { addrs[selected.id].orEmpty() }
                        if (adrSel.isNotBlank()) Txt(adrSel, 13, color = p.text.copy(alpha = 0.75f), maxLines = 1)
                        val d = Mosques.distance(lat, lng, selected.lat, selected.lng)
                        Txt(
                            listOf(
                                when (selected.category) {
                                    "Moschee" -> NameFmt.type(selected.name).ifBlank { t("cat_mosque") }
                                    Places.CAT_PRAYER -> t("kind_prayer")
                                    Places.CAT_WUDU -> t("kind_wudu")
                                    else -> NameFmt.type(selected.name).ifBlank { t("cat_room") }
                                },
                                Mosques.fmtDist(d)
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                            13, color = p.sub, maxLines = 1
                        )
                    }
                    if (full && !Places.isPlace(selected)) {
                        val fav = Prefs.favId == selected.id
                        Box(
                            Modifier.size(32.dp).clip(CircleShape)
                                .background(if (fav) p.accentText.copy(alpha = 0.18f) else p.fill)
                                .tap(scale = 0.88f) {
                                    Prefs.favId = if (fav) "" else selected.id
                                    Widgets.updateAll(ctx)
                                },
                            contentAlignment = Alignment.Center
                        ) { StarIcon(fav, if (fav) p.accentText else p.sub) }
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(p.fill).tap(onClick = onClose),
                        contentAlignment = Alignment.Center
                    ) { GlyphIcon(Glyph.CLOSE, p.sub, 13.dp) }
                }
            }
        }

        if (selected == null && h.value > peekPx + 4f) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    Segmented(listOf(t("sort_near"), t("sort_iq")), sortMode) { Prefs.sortMode = it }
                }
                ModeSegmented(mode) { Prefs.travelMode = it }
            }
            // Unterauswahl für „Nach Nähe“: nach Zeit oder nach km
            if (sortMode == 0) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(t("near_time"), t("near_km")).forEachIndexed { i, label ->
                        val on = nearBy == i
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (on) p.accent.copy(alpha = 0.22f) else p.fill)
                                .border(1.dp, if (on) p.accentText.copy(alpha = 0.45f) else p.line, RoundedCornerShape(14.dp))
                                .tap { Prefs.nearBy = i }
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Txt(label, 13, FontWeight.Medium, color = if (on) p.accentText else p.sub, maxLines = 1)
                        }
                    }
                }
            }
            if (sorted.isEmpty() && status == null) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp)).background(p.bg).padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlyphIcon(Glyph.SEARCH, p.sub, 40.dp)
                    Txt(t("empty_title"), 16, FontWeight.SemiBold)
                    Txt(t("empty_text"), 13, color = p.sub, align = TextAlign.Center)
                }
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                state = listState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(sorted, key = { it.first.id }) { (m, d) ->
                    val nx = if (hasTimes(m)) nextFor(m, evs, now) else null
                    val travel = Routing.minutes(routeSec[m.id], d, mode)
                    val arr = now + travel * 60_000L
                    val niq = nextIqamah(m, evs, now, arr)
                    val adr = if (Places.isPlace(m)) "" else (m.address.ifBlank { addrs[m.id].orEmpty() })
                    MosqueCard(m, d, adr, travel, mode, arr, niq, nx, now, hi = if (sortMode == 0) nearBy else -1) { onPick(m) }
                }
            }
        } else if (selected != null) {
            val expand = { wantMid = false; scope.launch { h.animateTo(fullPx, spring(dampingRatio = 0.85f)) }; Unit }
            val place = remember(selected.id, now / 60_000L) { Places.get(ctx, selected.id) }
            if (place != null) {
                PlaceDetailNew(place, selected, now, lat, lng, routeSec[selected.id], full, expand, onHalfHeight = { halfPx = it }) {
                    Places.delete(ctx, selected.id)
                    onHide(selected)
                }
            } else {
                MosqueDetailNew(selected, evs, now, lat, lng, routeSec[selected.id], full, expand, onUpdated, onHide, onMove, onHalfHeight = { halfPx = it })
            }
        }
    }
}

/** Stern für „Meine Moschee“ (gefüllt, wenn gesetzt). */
@Composable
private fun StarIcon(on: Boolean, c: Color) {
    val path = remember { androidx.compose.ui.graphics.vector.PathParser().parsePathString("M12 2.5l2.9 6.1 6.6.8-4.9 4.6 1.3 6.6L12 17.3 6.1 20.6l1.3-6.6L2.5 9.4l6.6-.8z").toPath() }
    androidx.compose.foundation.Canvas(Modifier.size(16.dp)) {
        val f = size.width / 24f
        scale(f, f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            if (on) drawPath(path, c)
            else drawPath(path, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}


/** Pfeil nach oben/unten wie bei Apple. */
@Composable
private fun Chevron(expanded: Boolean) {
    val p = LocalPal.current
    val rot by androidx.compose.animation.core.animateFloatAsState(if (expanded) 180f else 0f, label = "chev")
    androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
        rotate(rot) {
            val w = size.width
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.25f, w * 0.62f)
                lineTo(w * 0.5f, w * 0.37f)
                lineTo(w * 0.75f, w * 0.62f)
            }
            drawPath(
                path, p.sub,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = w * 0.11f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                )
            )
        }
    }
}


/** Umschalter Auto / zu Fuß mit gefüllten Symbolen. */
@Composable
private fun ModeSegmented(selected: Int, onSelect: (Int) -> Unit) {
    val p = LocalPal.current
    Row(Modifier.clip(RoundedCornerShape(9.dp)).background(p.fill).padding(2.dp)) {
        for (i in 0..1) {
            Box(
                Modifier
                    .size(48.dp, 32.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (i == selected) p.seg else Color.Transparent)
                    .tap { onSelect(i) },
                contentAlignment = Alignment.Center
            ) { TravelIcon(i, p.text, if (i == selected) p.seg else p.fill, 20.dp) }
        }
    }
}


/** Ankunft grün (vor/pünktlich zur Iqamah) oder rot (danach) mit der Differenz rechts. */
@Composable
internal fun ArrivalBar(arrMs: Long, iqMs: Long?) {
    val p = LocalPal.current
    val arrMin = Math.ceil(arrMs / 60_000.0).toLong()
    val green = okColor(p)
    val red = badColor(p)
    val (c, diffText) = if (iqMs == null) {
        p.sub to ""
    } else {
        val diff = iqMs / 60_000L - arrMin
        when {
            diff > 0 -> green to t("diff_before", Fmt.duration(diff * 60_000L))
            diff == 0L -> green to t("diff_ontime")
            else -> red to t("diff_after", Fmt.duration(-diff * 60_000L))
        }
    }
    val bg = when (c) {
        green -> Color(0x2234C759)
        red -> Color(0x1AFF3B30)
        else -> p.fill
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(8.dp))
        Txt(t("arrival", Fmt.time(arrMin * 60_000L)), 14, FontWeight.SemiBold, c, Modifier.weight(1f), maxLines = 1)
        if (diffText.isNotEmpty()) Txt(diffText, 14, FontWeight.Bold, c, maxLines = 1)
    }
}


@Composable
private fun LinkIcon(c: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        val w = size.width
        val st = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.11f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        rotate(-45f) {
            drawRoundRect(c, androidx.compose.ui.geometry.Offset(w * 0.08f, w * 0.34f), androidx.compose.ui.geometry.Size(w * 0.5f, w * 0.32f), androidx.compose.ui.geometry.CornerRadius(w * 0.16f), style = st)
            drawRoundRect(c, androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.34f), androidx.compose.ui.geometry.Size(w * 0.5f, w * 0.32f), androidx.compose.ui.geometry.CornerRadius(w * 0.16f), style = st)
        }
    }
}

@Composable
private fun ClockIcon(c: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(30.dp)) {
        val w = size.width
        drawCircle(c, w * 0.42f, center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.07f))
        drawLine(c, center, androidx.compose.ui.geometry.Offset(center.x, w * 0.24f), strokeWidth = w * 0.07f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(c, center, androidx.compose.ui.geometry.Offset(w * 0.68f, w * 0.6f), strokeWidth = w * 0.07f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}


@Composable
private fun RowScope.ActionTile(glyph: String, label: String, onClick: () -> Unit) {
    val p = LocalPal.current
    Column(
        Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(12.dp)).background(p.bg).tap(scale = 0.92f, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        GlyphIcon(glyph, Color(0xFF007AFF), 20.dp)
        Spacer(Modifier.height(4.dp))
        Txt(label, 11, FontWeight.SemiBold, Color(0xFF007AFF), maxLines = 1, align = TextAlign.Center)
    }
}


/** „Fajr 05:22 · in 2 Std 10 Min“ – Uhrzeit plus Restzeit (oder „hat begonnen“). */
@Composable
private fun CountLine(label: String, time: String, day: java.time.LocalDate?, now: Long, color: Color, absMs: Long? = null) {
    val ms = absMs ?: try {
        val p = time.split(":")
        (day ?: Times.today(now)).atTime(p[0].toInt(), p[1].toInt()).atZone(Times.zone()).toInstant().toEpochMilli()
    } catch (e: Exception) {
        null
    }
    val rest = when {
        ms == null -> ""
        ms > now -> " · " + t("in_time", Fmt.duration(ms - now))
        else -> " · " + t("started")
    }
    Txt("$label $time$rest", 13, FontWeight.SemiBold, color, maxLines = 1)
}


/** Aufgeräumte Karte in der Liste: Name + Adresse, Adhan und Iqamah nebeneinander, ca. Ankunft. */
@Composable
private fun MosqueCard(
    m: Mosque, d: Float, adr: String, travel: Int, mode: Int, arr: Long,
    niq: Triple<Ev, String, Long>?, nx: Triple<String, String, String?>?, now: Long, hi: Int = -1, onClick: () -> Unit
) {
    val p = LocalPal.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).tap(scale = 0.98f, onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KindIcon(m.category, 38.dp)
            Column(Modifier.weight(1f)) {
                Txt(NameFmt.name(m.name), 16, FontWeight.SemiBold, maxLines = 1)
                val sub = when {
                    Places.isPlace(m) -> (if (m.category == Places.CAT_WUDU) t("kind_wudu") else t("kind_prayer")) +
                        (if (m.address.isNotBlank()) " · " + m.address else "")
                    adr.isNotBlank() -> Bezirk.short(adr)
                    else -> NameFmt.type(m.name)
                }
                if (sub.isNotBlank()) Txt(sub, 12, color = p.sub, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TravelIcon(mode, p.text, p.bg, 16.dp)
                    Txt(Fmt.duration(travel * 60_000L), 14, FontWeight.Bold, color = if (hi == 0) p.accentText else p.text)
                }
                Txt(Mosques.fmtDist(d), 12, if (hi == 1) FontWeight.SemiBold else FontWeight.Normal, color = if (hi == 1) p.accentText else p.sub)
            }
        }
        if (!Places.isPlace(m)) {
            if (niq != null || nx != null) {
                val title = niq?.first?.title ?: nx!!.first
                val adhan = niq?.second ?: nx!!.second
                val adhanMs = try {
                    val day = niq?.first?.day ?: Times.today(now)
                    val parts = adhan.split(":")
                    day.atTime(parts[0].toInt(), parts[1].toInt()).atZone(Times.zone()).toInstant().toEpochMilli()
                } catch (e: Exception) {
                    null
                }
                val iqText = niq?.let { Fmt.time(it.third) } ?: nx?.third
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeTile("$title · ${t("adhan")}".uppercase(), adhan, adhanMs, now, p.text, p.sub, Modifier.weight(1f))
                    TimeTile(t("iqamah").uppercase(), iqText ?: "–", niq?.third, now, p.accentText, p.accentText, Modifier.weight(1f))
                }
            } else {
                Txt(t("no_times"), 13, FontWeight.Medium, p.sub, maxLines = 1)
            }
            ArrivalBar(arr, niq?.third)
        }
    }
}

@Composable
private fun TimeTile(label: String, time: String, ms: Long?, now: Long, color: Color, labelColor: Color, modifier: Modifier) {
    val p = LocalPal.current
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(p.card).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Txt(label, 11, FontWeight.SemiBold, labelColor, maxLines = 1)
        Txt(time, 22, FontWeight.SemiBold, color, maxLines = 1)
        val rest = when {
            ms == null -> ""
            ms > now -> t("in_time", Fmt.duration(ms - now))
            else -> t("started")
        }
        if (rest.isNotBlank()) Txt(rest, 12, color = p.sub, maxLines = 1)
    }
}
