package com.gebetszeiten.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    /** Höchste Bildrate des Displays (z. B. 120 Hz) anfordern, solange die App offen ist. */
    private fun highRefresh() {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val d = display ?: return
            val cur = d.mode
            val best = d.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
        } catch (e: Exception) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        NavRequest.tab = intent?.getIntExtra("openTab", -1) ?: -1
        NavRequest.settings = intent?.getBooleanExtra("openSettings", false) ?: false
        Updater.autoCheck(this)
        Updater.scheduleAuto(this)
        Updater.cleanup(this)
        SkyQuality.init()
        SkyShader.warmUp()
        Notifs.channels(this)
        enableEdgeToEdge()
        highRefresh()
        if (Prefs.setupDone && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Scheduler.schedule(this)
        Widgets.updateAll(this)
        Mosques.importSeeds(this) { }
        setContent { App() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        NavRequest.tab = intent.getIntExtra("openTab", -1)
        NavRequest.settings = intent.getBooleanExtra("openSettings", false)
    }

    override fun onResume() {
        super.onResume()
        Scheduler.showCurrentLive(this)
        Scheduler.schedule(this)
        // „Automatisch (GPS)“: Ort beim Öffnen aktualisieren
        if (hasLocPermission(this)) Loc.autoUpdate(this)
        Widgets.updateAll(this)
    }
}

@Composable
fun App() {
    val v = Prefs.version.intValue
    val sysDark = isSystemInDarkTheme()
    val dark = when (Prefs.theme) {
        1 -> false
        2 -> true
        else -> sysDark
    }
    val pal = if (dark) DarkPal else LightPal
    val dir = if (Prefs.lang.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Sprung aus einer Mitteilung (z. B. „Andere Moschee“ → Karte)
    androidx.compose.runtime.LaunchedEffect(NavRequest.tab) {
        if (NavRequest.tab in 0..2) {
            tab = NavRequest.tab
            NavRequest.tab = -1
        }
    }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // Mitteilung „Neue Version“ öffnet die Einstellungen
    androidx.compose.runtime.LaunchedEffect(NavRequest.settings) {
        if (NavRequest.settings) {
            showSettings = true
            NavRequest.settings = false
        }
    }
    // Material-Bausteine (Dialoge, Ladekreise, Textauswahl) passen sich hell/dunkel an
    androidx.compose.material3.MaterialTheme(colorScheme = materialScheme(pal), typography = AppType) {
    CompositionLocalProvider(LocalPal provides pal, LocalLayoutDirection provides dir) {
        // Statusleiste (Uhrzeit, Akku): auf dem Himmel je nach Helligkeit, sonst passend zu Hell/Dunkel
        val onSky = !Prefs.setupDone || (tab == 0 && !showSettings)
        val lightIcons = if (onSky) SkyBar.lightIcons else pal.dark
        val view = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.SideEffect {
            val w = (view.context as? android.app.Activity)?.window
            if (w != null) androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightStatusBars = !lightIcons
        }
        if (!Prefs.setupDone) {
            OnboardingScreen(v)
            return@CompositionLocalProvider
        }
        Box(Modifier.fillMaxSize()) {
            // Platz der schwebenden Leiste: 62 Leiste + 12 Abstand unten + 10 Luft + Gestenleiste
            val navBottom = WindowInsets.navigationBars
                .asPaddingValues().calculateBottomPadding()
            // Inhalt wird für die Glas-Leiste mitgeschnitten und dort weichgezeichnet
            val haze = androidx.compose.runtime.remember { dev.chrisbanes.haze.HazeState() }
            Box(Modifier.fillMaxSize().background(pal.bg)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(pal.bg)
                        .then(Modifier.haze(state = haze))
                        // „Heute“ zeichnet den Himmel bis unter die Statusleiste
                        .then(if (tab == 0) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars))
                ) {
                    CompositionLocalProvider(LocalBottomBar provides navBottom + 84.dp) {
                        when (tab) {
                            0 -> TodayScreen(v, onSettings = { showSettings = true }, onOpenMap = { tab = 2 })
                            1 -> QiblaScreen(v)
                        }
                        // Karte bleibt nach dem ersten Öffnen bestehen (nur versteckt) – kein langsames Neuaufbauen
                        // bei jedem Tab-Wechsel. Versteckt liegt sie außerhalb des Bildschirms: nicht sichtbar, nicht antippbar.
                        var mapAlive by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                        if (tab == 2) mapAlive = true
                        if (mapAlive) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .offset { androidx.compose.ui.unit.IntOffset(if (tab == 2) 0 else 100_000, 0) }
                                    .graphicsLayer { alpha = if (tab == 2) 1f else 0f }
                            ) { CompositionLocalProvider(LocalMapActive provides (tab == 2)) { MapScreen(v) } }
                        }
                    }
                }
                TabBar(tab, haze, Modifier.align(Alignment.BottomCenter)) { tab = it }
            }
            // Einstellungen als eigene Seite über allem (Knopf oben rechts in „Heute“)
            androidx.compose.animation.AnimatedVisibility(
                visible = showSettings,
                enter = androidx.compose.animation.slideInHorizontally { it } + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.slideOutHorizontally { it } + androidx.compose.animation.fadeOut()
            ) {
                androidx.activity.compose.BackHandler { showSettings = false }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(pal.bg)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    SettingsScreen(v) { showSettings = false }
                }
        }
            // Blätter über allem (auch über der Tab-Leiste), z. B. Ton-Einstellungen eines Gebets
            SheetHost.content?.invoke()
        }
    }
    }
}

@Composable
private fun TabBar(tab: Int, haze: dev.chrisbanes.haze.HazeState, modifier: Modifier = Modifier, onTab: (Int) -> Unit) {
    val p = LocalPal.current
    val shape = RoundedCornerShape(31.dp)
    val pillShape = RoundedCornerShape(26.dp)
    // schwebende Glas-Kapsel: Hintergrund wird weichgezeichnet und leicht getönt (wie in der Vorschau)
    val glassTint = if (p.dark) Color(0x851E2028) else Color(0x8CFFFFFF)
    val glassFallback = if (p.dark) Color(0xE61E2028) else Color(0xEBFFFFFF)
    val rim = if (p.dark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.8f)
    val idle = if (p.dark) Color(0xBFEBEBF5) else Color(0xFF3C3C43)
    // Glas-Schieber: eine einzige Pille, die zum gewählten Tab gleitet (keine zwei Markierungen gleichzeitig)
    val pillColor = if (p.dark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.9f)
    val pillRim = if (p.dark) Color.White.copy(alpha = 0.12f) else Color.White
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 18.dp, end = 18.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .height(62.dp)
                .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.3f))
                .clip(shape)
                .hazeChild(
                    state = haze,
                    style = dev.chrisbanes.haze.HazeStyle(
                        backgroundColor = p.bg,
                        tints = listOf(dev.chrisbanes.haze.HazeTint(glassTint)),
                        blurRadius = 22.dp,
                        noiseFactor = 0.04f,
                        fallbackTint = dev.chrisbanes.haze.HazeTint(glassFallback)
                    )
                )
                .border(1.dp, rim, shape)
                .padding(5.dp)
        ) {
            val itemW = maxWidth / 3
            val x by androidx.compose.animation.core.animateDpAsState(
                itemW * tab,
                androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = 420f),
                label = "glasSchieber"
            )
            // offset spiegelt sich bei Rechts-nach-links automatisch – passt zur Reihenfolge der Tabs
            Box(
                Modifier
                    .offset(x = x)
                    .width(itemW)
                    .fillMaxHeight()
                    .then(if (p.dark) Modifier else Modifier.shadow(3.dp, pillShape, ambientColor = Color.Black.copy(alpha = 0.12f), spotColor = Color.Black.copy(alpha = 0.12f)))
                    .clip(pillShape)
                    .background(pillColor)
                    .border(0.5.dp, pillRim, pillShape)
            )
            Row(Modifier.fillMaxSize()) {
                listOf(t("tab_today"), t("tab_qibla"), t("tab_map")).forEachIndexed { i, label ->
                    val active = i == tab
                    val c by animateColorAsState(if (active) p.accentText else idle, label = "tabColor")
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .tap(scale = 0.92f, dim = false) { onTab(i) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(24.dp)) {
                            val s = size.minDimension
                            val sw = s * 0.075f
                            val st = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            when (i) {
                                0 -> {
                                    // Mond (Heute)
                                    val path = Path().apply {
                                        moveTo(s * 0.62f, s * 0.12f)
                                        cubicTo(s * 0.18f, s * 0.12f, s * 0.08f, s * 0.62f, s * 0.32f, s * 0.82f)
                                        cubicTo(s * 0.55f, s * 1.0f, s * 0.86f, s * 0.86f, s * 0.9f, s * 0.6f)
                                        cubicTo(s * 0.62f, s * 0.72f, s * 0.38f, s * 0.42f, s * 0.62f, s * 0.12f)
                                        close()
                                    }
                                    if (active) drawPath(path, c, style = Fill) else drawPath(path, c, style = st)
                                }
                                1 -> {
                                    // Kompass (Qibla)
                                    drawCircle(c, s * 0.42f, center, style = st)
                                    val needle = Path().apply {
                                        moveTo(s * 0.66f, s * 0.34f)
                                        lineTo(s * 0.56f, s * 0.56f)
                                        lineTo(s * 0.34f, s * 0.66f)
                                        lineTo(s * 0.44f, s * 0.44f)
                                        close()
                                    }
                                    drawPath(needle, c, style = if (active) Fill else st)
                                }
                                else -> {
                                    // Faltkarte (Karte)
                                    val map = Path().apply {
                                        moveTo(s * 0.1f, s * 0.24f)
                                        lineTo(s * 0.37f, s * 0.14f)
                                        lineTo(s * 0.63f, s * 0.24f)
                                        lineTo(s * 0.9f, s * 0.14f)
                                        lineTo(s * 0.9f, s * 0.76f)
                                        lineTo(s * 0.63f, s * 0.86f)
                                        lineTo(s * 0.37f, s * 0.76f)
                                        lineTo(s * 0.1f, s * 0.86f)
                                        close()
                                    }
                                    if (active) drawPath(map, c.copy(alpha = 0.25f), style = Fill)
                                    drawPath(map, c, style = st)
                                    drawLine(c, Offset(s * 0.37f, s * 0.14f), Offset(s * 0.37f, s * 0.76f), sw)
                                    drawLine(c, Offset(s * 0.63f, s * 0.24f), Offset(s * 0.63f, s * 0.86f), sw)
                                }
                            }
                        }
                    }
                        Txt(label, 11, FontWeight.SemiBold, c, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}


/** Navigationswunsch von außen (Mitteilung), beobachtbar für die Oberfläche. */
object NavRequest {
    var tab by androidx.compose.runtime.mutableIntStateOf(-1)
    var settings by androidx.compose.runtime.mutableStateOf(false)
}


/** Farbschema für Material-Bausteine passend zur App-Palette (hell/dunkel). */
internal fun materialScheme(p: Pal): androidx.compose.material3.ColorScheme =
    if (p.dark) androidx.compose.material3.darkColorScheme(
        primary = p.accentText, onPrimary = Color.Black, background = p.bg, onBackground = p.text,
        surface = p.card, onSurface = p.text, surfaceVariant = p.fill, onSurfaceVariant = p.sub,
        surfaceContainerHigh = p.card, surfaceContainerHighest = p.card, surfaceContainer = p.card, outline = p.line
    ) else androidx.compose.material3.lightColorScheme(
        primary = p.accent, onPrimary = Color.White, background = p.bg, onBackground = p.text,
        surface = p.card, onSurface = p.text, surfaceVariant = p.fill, onSurfaceVariant = p.sub,
        surfaceContainerHigh = p.card, surfaceContainerHighest = p.card, surfaceContainer = p.card, outline = p.line
    )
