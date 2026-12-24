package com.gebetszeiten.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Einrichtung beim ersten Start – genau nach dem freigegebenen Entwurf „Hadaf Einrichtung Glas“:
 * Himmel der App als Hintergrund, Glasflächen, türkise Knöpfe (Kapsel), Punkte oben.
 * Schritte: Willkommen · Sprache · Standort · Berechnung · Mitteilungen · Live-Radar · Erlaubnisse · Fertig
 */

private const val STEPS = 8
private val TEAL = Color(0xFF0B8F7A)
private val TEAL_L = Color(0xFF4FD6BC)
private val OK_GREEN = Color(0xFF34C759)

/** Linien- oder Flächen-Symbol aus einem SVG-Pfad (Raster 24×24). */
@Composable
private fun PathIcon(path: String, color: Color, size: Dp, fill: Boolean = false, stroke: Float = 2f) {
    val pth = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(Modifier.size(size)) {
        val f = this.size.width / 24f
        scale(f, f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(pth, color, style = if (fill) Fill else Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private object Og {
    const val MOON = "M15 3a8 8 0 1 0 6 13.5A7 7 0 0 1 15 3z"
    const val ARROW = "M3 11l18-8-8 18-2-8z"
    const val CHECK = "M5 12l5 5 9-10"
    const val BELL = "M6 16v-5a6 6 0 0 1 12 0v5l2 2H4zM10 20.5a2 2 0 0 0 4 0"
    const val BELL_S = "M6 16v-5a6 6 0 0 1 12 0v5l2 2H4z"
    const val RADAR = "M12 9.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5zM12 3.5a8.5 8.5 0 1 1-8.5 8.5M12 7.5a4.5 4.5 0 1 1-4.5 4.5"
    const val PIN = "M12 21s-6-6.2-6-11a6 6 0 0 1 12 0c0 4.8-6 11-6 11z"
    const val X = "M6 6l12 12M18 6L6 18"
    const val LIVE = "M3.5 12a4.5 4.5 0 0 1 4.5-4.5h8a4.5 4.5 0 0 1 0 9H8A4.5 4.5 0 0 1 3.5 12z"
    const val BATT = "M5.5 7h11A2.5 2.5 0 0 1 19 9.5v5a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 3 14.5v-5A2.5 2.5 0 0 1 5.5 7zM21 10.5v3"
    const val DOWN = "M12 4v10M7.5 10l4.5 4.5 4.5-4.5M5 19.5h14"
}

@Composable
fun OnboardingScreen(v: Int) {
    val ctx = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    var gpsState by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<String?>(null) }   // "live" oder "upd": Hinweis vor dem Sprung
    var tick by remember { mutableIntStateOf(0) }              // nach Rückkehr aus den Einstellungen neu prüfen

    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    BackHandler(enabled = sheet != null || step in 1..6) { if (sheet != null) sheet = null else step-- }

    // Himmel der App (folgt der echten Tageszeit)
    val now = remember { System.currentTimeMillis() }
    val sky = rememberSky(now)
    val (fg, shade) = rememberSkyText(sky)
    SkyBar.lightIcons = fg == Color.White
    val subFg = fg.copy(alpha = 0.82f)
    // Glas: auf dunklem Himmel weiß getönt (wie im Entwurf), auf hellem Himmel dunkel getönt, damit Schrift lesbar bleibt
    val bright = sky.listLum >= 0.3f
    val glassBg = if (bright) Color(0xFF0E1426).copy(alpha = 0.42f) else Color.White.copy(alpha = 0.13f)
    val glassRim = Color.White.copy(alpha = 0.24f)

    fun useGps() {
        gpsState = t("locating")
        Loc.fetch(ctx) { loc ->
            if (loc == null) {
                gpsState = t("no_loc")
            } else {
                Prefs.lat = loc.latitude
                Prefs.lng = loc.longitude
                Prefs.place = t("my_location")
                Prefs.autoLoc = true
                gpsState = t("ob_found", Prefs.place)
                Loc.placeName(ctx, loc.latitude, loc.longitude) { n ->
                    if (n != null) {
                        Prefs.place = n
                        gpsState = t("ob_found", n)
                    }
                }
            }
        }
    }

    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        tick++
        if (res.values.any { it }) useGps() else gpsState = t("no_perm")
    }
    val locPermRow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val radarPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) {
            Prefs.radar = true
            if (!RadarService.start(ctx)) Prefs.radar = false
        }
        step = 6
    }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++; step = 5 }
    val notifPermRow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val locPerms = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun finish() {
        Prefs.setupDone = true
        Notifs.channels(ctx)
        Scheduler.reschedule(ctx)
    }

    fun next() {
        when (step) {
            4 -> if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) else step = 5
            5 -> {
                if (hasLocPermission(ctx)) {
                    Prefs.radar = true
                    if (!RadarService.start(ctx)) Prefs.radar = false
                    step = 6
                } else {
                    radarPerm.launch(locPerms)
                }
            }
            7 -> finish()
            else -> step++
        }
    }

    // Glasfläche wie im Entwurf
    val glass: Modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(glassBg).border(1.dp, glassRim, RoundedCornerShape(18.dp))

    @Composable
    fun Title(title: String, sub: String?) {
        Text(title, color = fg, fontSize = 30.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFamily = GSans, shadow = shade, letterSpacing = (-0.4).sp))
        if (sub != null) {
            Spacer(Modifier.height(6.dp))
            Text(sub, color = subFg, fontSize = 15.sp, lineHeight = 21.sp, style = TextStyle(fontFamily = GSans, shadow = shade))
        }
        Spacer(Modifier.height(16.dp))
    }

    @Composable
    fun Label(text: String) {
        Text(
            text.uppercase(), color = fg.copy(alpha = 0.72f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp,
            modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 7.dp), style = TextStyle(fontFamily = GSans, shadow = shade)
        )
    }

    @Composable
    fun Line(first: Boolean, inset: Dp = 16.dp) {
        if (!first) Box(Modifier.padding(start = inset).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.14f)))
    }

    @Composable
    fun CheckLine(label: String, checked: Boolean, first: Boolean, sub: String? = null, onClick: () -> Unit) {
        Line(first)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).tap(scale = 0.985f, dim = false, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Txt(label, 16, color = Color.White, maxLines = 1)
                if (sub != null) Txt(sub, 13, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
            }
            if (checked) PathIcon(Og.CHECK, TEAL_L, 18.dp, stroke = 3f)
        }
    }

    @Composable
    fun IconLine(first: Boolean, iconBg: Color, glyph: String, label: String, sub: String, trailing: @Composable RowScope.() -> Unit = {}) {
        Line(first, inset = 66.dp)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(iconBg), contentAlignment = Alignment.Center) {
                PathIcon(glyph, Color.White, 19.dp, stroke = 2.2f)
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Txt(label, 16, color = Color.White, maxLines = 1)
                Txt(sub, 13, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
            }
            trailing()
        }
    }

    @Composable
    fun OkDot() {
        Box(Modifier.size(24.dp).clip(CircleShape).background(OK_GREEN), contentAlignment = Alignment.Center) {
            PathIcon(Og.CHECK, Color.White, 14.dp, stroke = 3.4f)
        }
    }

    @Composable
    fun Pill(text: String, onClick: () -> Unit) {
        Box(
            Modifier.clip(RoundedCornerShape(14.dp)).background(TEAL_L.copy(alpha = 0.16f)).tap(scale = 0.94f, dim = false, onClick = onClick)
                .padding(horizontal = 11.dp, vertical = 6.dp)
        ) { Txt(text, 13, FontWeight.SemiBold, TEAL_L, maxLines = 1) }
    }

    @Composable
    fun Centered(content: @Composable ColumnScope.() -> Unit) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            content = content
        )
    }

    @Composable
    fun Big(content: @Composable () -> Unit) {
        Box(
            Modifier.size(96.dp).clip(CircleShape).background(glassBg).border(1.dp, glassRim, CircleShape),
            contentAlignment = Alignment.Center
        ) { content() }
        Spacer(Modifier.height(18.dp))
    }

    @Composable
    fun CenterText(title: String, sub: String) {
        Text(title, color = fg, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, style = TextStyle(fontFamily = GSans, shadow = shade))
        Spacer(Modifier.height(8.dp))
        Text(sub, color = subFg, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center, style = TextStyle(fontFamily = GSans, shadow = shade))
    }

    Box(Modifier.fillMaxSize()) {
        SkyBackground(sky, Modifier.fillMaxSize())

        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 20.dp)
        ) {
            // Fortschritt: aktueller Punkt breit und weiß, erledigte hell, offene schwach
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 20.dp), horizontalArrangement = Arrangement.Center) {
                repeat(STEPS) { i ->
                    val w by animateDpAsState(if (i == step) 22.dp else 6.dp, label = "punkt")
                    Box(
                        Modifier.padding(horizontal = 3.dp).size(w, 6.dp).clip(RoundedCornerShape(3.dp))
                            .background(
                                when {
                                    i == step -> fg
                                    i < step -> fg.copy(alpha = 0.75f)
                                    else -> fg.copy(alpha = 0.28f)
                                }
                            )
                    )
                }
            }

            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(200)) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "schritt"
            ) { s ->
                when (s) {
                    // ---------- 1 Willkommen ----------
                    0 -> Centered {
                        Box(
                            Modifier.size(104.dp).shadow(18.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF2C3A6E), Color(0xFF0E1630))))
                                .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(26.dp)),
                            contentAlignment = Alignment.Center
                        ) { PathIcon(Og.MOON, Color.White, 56.dp, fill = true) }
                        Spacer(Modifier.height(22.dp))
                        Text(t("ob_welcome"), color = fg, fontSize = 36.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFamily = GSans, shadow = shade))
                        Spacer(Modifier.height(8.dp))
                        Text(t("ob_welcome_sub"), color = subFg, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center, style = TextStyle(fontFamily = GSans, shadow = shade))
                    }
                    // ---------- 2 Sprache ----------
                    1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Title(t("sec_language"), t("ob_lang_sub"))
                        Column(Modifier.fillMaxWidth().then(glass)) {
                            Lang.entries.forEachIndexed { i, l ->
                                CheckLine(l.native, Prefs.lang == l, i == 0) {
                                    Prefs.lang = l
                                    Notifs.channels(ctx)
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    // ---------- 3 Standort ----------
                    2 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Title(t("sec_location"), t("ob_loc_sub"))
                        Column(Modifier.fillMaxWidth().then(glass)) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 58.dp).tap(scale = 0.985f, dim = false) {
                                    if (hasLocPermission(ctx)) useGps() else locPerm.launch(locPerms)
                                }.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF0A84FF)), contentAlignment = Alignment.Center) {
                                    PathIcon(Og.ARROW, Color.White, 18.dp, fill = true)
                                }
                                Spacer(Modifier.width(13.dp))
                                Column(Modifier.weight(1f)) {
                                    Txt(t("ob_use_gps"), 16, color = Color.White, maxLines = 2)
                                    Txt(gpsState ?: t("ob_gps_sub"), 13, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
                                }
                                if (Prefs.autoLoc) OkDot()
                            }
                        }
                        Label(t("ob_or_city"))
                        Column(Modifier.fillMaxWidth().then(glass)) {
                            Loc.cities.forEachIndexed { i, c ->
                                CheckLine(c.name, !Prefs.autoLoc && Prefs.place == c.name, i == 0) {
                                    Prefs.lat = c.lat
                                    Prefs.lng = c.lng
                                    Prefs.place = c.name
                                    Prefs.autoLoc = false
                                    gpsState = null
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    // ---------- 4 Berechnung ----------
                    3 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Title(t("sec_calc"), t("ob_calc_sub"))
                        val order = listOf("mwl", "diyanet", "isna", "egypt", "makkah")
                        Column(Modifier.fillMaxWidth().then(glass)) {
                            order.forEachIndexed { i, id ->
                                CheckLine(PrayerCalc.method(id).label, Prefs.method == id, i == 0) { Prefs.method = id }
                            }
                        }
                        Label(Kind.ASR.label)
                        Row(Modifier.fillMaxWidth().then(glass).padding(3.dp)) {
                            listOf(t("asr_std") to 1, t("asr_hanafi") to 2).forEach { (lbl, value) ->
                                val on = Prefs.asr == value
                                Box(
                                    Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(14.dp))
                                        .background(if (on) Color.White.copy(alpha = 0.24f) else Color.Transparent)
                                        .tap(scale = 0.97f, dim = false) { Prefs.asr = value },
                                    contentAlignment = Alignment.Center
                                ) { Txt(lbl, 15, if (on) FontWeight.SemiBold else FontWeight.Normal, if (on) Color.White else Color.White.copy(alpha = 0.8f), maxLines = 1) }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    // ---------- 5 Mitteilungen ----------
                    4 -> Centered {
                        Big { PathIcon(Og.BELL, Color.White, 44.dp, stroke = 1.8f) }
                        CenterText(t("sec_notif"), t("ob_notif_sub2"))
                    }
                    // ---------- 6 Live-Radar ----------
                    5 -> Centered {
                        Big { PathIcon(Og.RADAR, TEAL_L, 46.dp, stroke = 1.8f) }
                        CenterText(t("radar"), t("ob_radar_sub"))
                        Spacer(Modifier.height(20.dp))
                        Column(Modifier.fillMaxWidth().then(glass)) {
                            IconLine(true, Color(0xFF13917C), Og.PIN, t("ob_radar_r1"), t("ob_radar_r1s"))
                            IconLine(false, Color(0xFF8E8E93), Og.X, t("ob_radar_r2"), t("ob_radar_r2s"))
                        }
                    }
                    // ---------- 7 Erlaubnisse ----------
                    6 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        @Suppress("UNUSED_VARIABLE") val refresh = tick   // nach jeder Rückkehr neu prüfen
                        Title(t("ob_perm_title"), t("ob_perm_sub"))
                        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                        val notifOk = nm?.areNotificationsEnabled() == true
                        val locOk = hasLocPermission(ctx)
                        val showLive = Build.VERSION.SDK_INT >= 36
                        val liveOk = !showLive || try {
                            android.app.NotificationManager::class.java.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean ?: true
                        } catch (e: Exception) {
                            true
                        }
                        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
                        val battOk = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
                        val updOk = Updater.canInstall(ctx)
                        Column(Modifier.fillMaxWidth().then(glass)) {
                            IconLine(true, Color(0xFFFF3B30), Og.BELL_S, t("sec_notif"), t("pm_notif_s")) {
                                if (notifOk) OkDot() else Pill(t("ob_allow")) {
                                    if (Build.VERSION.SDK_INT >= 33) notifPermRow.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    else try {
                                        ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                                    } catch (e: Exception) { }
                                }
                            }
                            IconLine(false, Color(0xFF0A84FF), Og.PIN, t("sec_location"), t("pm_loc_s")) {
                                if (locOk) OkDot() else Pill(t("ob_allow")) { locPermRow.launch(locPerms) }
                            }
                            if (showLive) IconLine(false, OK_GREEN, Og.LIVE, t("pm_live"), t("pm_live_s")) {
                                if (liveOk) OkDot() else Pill(t("pm_open")) { sheet = "live" }
                            }
                            IconLine(false, Color(0xFFFF9F0A), Og.BATT, t("pm_batt"), t("pm_batt_s")) {
                                if (battOk) OkDot() else Pill(t("ob_allow")) {
                                    try {
                                        @android.annotation.SuppressLint("BatteryLife")
                                        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
                                        ctx.startActivity(i)
                                    } catch (e: Exception) {
                                        try { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Exception) { }
                                    }
                                }
                            }
                            IconLine(false, Color(0xFF5E5CE6), Og.DOWN, t("pm_upd"), t("pm_upd_s")) {
                                if (updOk) OkDot() else Pill(t("ob_allow")) { sheet = "upd" }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    // ---------- 8 Fertig ----------
                    else -> Centered {
                        Box(
                            Modifier.size(96.dp).clip(CircleShape).background(OK_GREEN.copy(alpha = 0.22f)).border(1.dp, OK_GREEN.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) { PathIcon(Og.CHECK, OK_GREEN, 46.dp, stroke = 2.6f) }
                        Spacer(Modifier.height(18.dp))
                        CenterText(t("ob_done"), t("ob_done_sub"))
                        Spacer(Modifier.height(12.dp))
                        Text(t("ob_more2"), color = fg.copy(alpha = 0.7f), fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, style = TextStyle(fontFamily = GSans, shadow = shade))
                    }
                }
            }

            // Knopf: türkise Kapsel mit Leuchten
            val label = when (step) {
                0 -> t("ob_start")
                4 -> t("ob_allow")
                5 -> t("ob_radar_on")
                7 -> t("ob_open")
                else -> t("next")
            }
            Box(
                Modifier.fillMaxWidth().padding(top = 12.dp).height(54.dp)
                    .shadow(16.dp, RoundedCornerShape(27.dp), ambientColor = TEAL, spotColor = TEAL)
                    .clip(RoundedCornerShape(27.dp)).background(TEAL)
                    .tap(scale = 0.97f, dim = false) { next() },
                contentAlignment = Alignment.Center
            ) { Txt(label, 17, FontWeight.SemiBold, Color.White, maxLines = 1) }
            // darunter: Zurück (bzw. „Später“ beim Radar); bei Willkommen und Fertig nur Platz
            Box(Modifier.fillMaxWidth().height(46.dp), contentAlignment = Alignment.Center) {
                when (step) {
                    in 1..4, 6 -> Text(
                        t("back"), color = fg.copy(alpha = 0.85f), fontSize = 15.sp, style = TextStyle(fontFamily = GSans, shadow = shade),
                        modifier = Modifier.tap(dim = false) { step-- }.padding(10.dp)
                    )
                    5 -> Text(
                        t("ob_later"), color = fg.copy(alpha = 0.85f), fontSize = 15.sp, style = TextStyle(fontFamily = GSans, shadow = shade),
                        modifier = Modifier.tap(dim = false) { step = 6 }.padding(10.dp)
                    )
                }
            }
        }

        // ---------- Hinweis vor dem Sprung in die Einstellungen ----------
        AnimatedVisibility(sheet != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)).tap(dim = false, scale = 1f) { sheet = null })
        }
        AnimatedVisibility(
            sheet != null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320, easing = FastOutSlowInEasing)) { it },
            exit = slideOutVertically(tween(240)) { it }
        ) {
            val kind = sheet ?: "live"
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Color(0xF21E2030))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(38.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.35f)))
                Spacer(Modifier.height(16.dp))
                Txt(if (kind == "live") t("sh_live_t") else t("sh_upd_t"), 22, FontWeight.Bold, Color.White, align = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Txt(t("sh_text"), 15, color = Color.White.copy(alpha = 0.82f), align = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                // Vorschau des Schalters: Zeile blinkt dreimal, dann schaltet der Schalter ein
                val inf = rememberInfiniteTransition(label = "hinweis")
                val glow by inf.animateFloat(
                    0f, 0f,
                    infiniteRepeatable(keyframes {
                        durationMillis = 2400
                        0f at 0; 1f at 290; 0f at 580; 1f at 860; 0f at 1150; 1f at 1440; 0f at 1730; 0f at 2400
                    }, RepeatMode.Restart), label = "blink"
                )
                val knob by inf.animateFloat(
                    0f, 0f,
                    infiniteRepeatable(keyframes {
                        durationMillis = 2400
                        0f at 0; 0f at 1870; 1f at 2060; 1f at 2400
                    }, RepeatMode.Restart), label = "schalter"
                )
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.28f)).padding(12.dp)) {
                    Txt(t("sh_demo").uppercase(), 12, FontWeight.SemiBold, Color.White.copy(alpha = 0.65f), modifier = Modifier.padding(start = 4.dp, bottom = 7.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.1f))
                            .background(TEAL_L.copy(alpha = 0.28f * glow)).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Txt(if (kind == "live") t("sh_live_row") else t("sh_upd_row"), 16, color = Color.White, modifier = Modifier.weight(1f), maxLines = 2)
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.size(50.dp, 30.dp).clip(RoundedCornerShape(15.dp))
                                .background(androidx.compose.ui.graphics.lerp(Color(0x80787880), OK_GREEN, knob))
                        ) {
                            Box(Modifier.offset(x = 2.dp + 20.dp * knob, y = 2.dp).size(26.dp).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White))
                        }
                    }
                }
                Box(
                    Modifier.fillMaxWidth().padding(top = 18.dp).height(54.dp)
                        .shadow(16.dp, RoundedCornerShape(27.dp), ambientColor = TEAL, spotColor = TEAL)
                        .clip(RoundedCornerShape(27.dp)).background(TEAL)
                        .tap(scale = 0.97f, dim = false) {
                            val k = sheet
                            sheet = null
                            if (k == "live") {
                                try {
                                    ctx.startActivity(Intent("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS").putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                                } catch (e: Exception) {
                                    try {
                                        ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                                    } catch (e2: Exception) { }
                                }
                            } else {
                                Updater.openInstallPermission(ctx)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) { Txt(t("sh_open"), 17, FontWeight.SemiBold, Color.White, maxLines = 1) }
                Box(Modifier.fillMaxWidth().height(46.dp), contentAlignment = Alignment.Center) {
                    Txt(t("cancel"), 15, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.tap(dim = false) { sheet = null }.padding(10.dp))
                }
            }
        }
    }
}
