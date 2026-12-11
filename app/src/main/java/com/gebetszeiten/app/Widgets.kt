package com.gebetszeiten.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Alle Widgets: von der App selbst gezeichnet, exakt nach der Widget-Vorschau. */
open class SkyWidget(private val kind: Int) : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        Prefs.init(ctx)
        val pr = goAsync()
        Widgets.run {
            try {
                ids.forEach { Widgets.push(ctx, mgr, it, kind) }
                Widgets.scheduleTick(ctx)
            } finally {
                pr.finish()
            }
        }
        Scheduler.schedule(ctx)
        Widgets.refreshWeather(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) {
        Prefs.init(ctx)
        val pr = goAsync()
        Widgets.run {
            try { Widgets.push(ctx, mgr, id, kind) } finally { pr.finish() }
        }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) {
        ids.forEach { Widgets.forget(it) }
    }
}

class SmallWidget : SkyWidget(1)   // W1 Countdown
class RingWidget : SkyWidget(2)    // W2 Ring
class BarWidget : SkyWidget(3)     // W3 Laufendes Gebet
class MediumWidget : SkyWidget(4)  // W4 Gebetszeiten
class MosqueWidget : SkyWidget(5)  // W5 Meine Moschee
class DayWidget : SkyWidget(6)     // W6 Ganzer Tag
class BandWidget : SkyWidget(7)    // W7 Gebets-Band
class NearWidget : SkyWidget(8)    // W8 Nächste Moschee
class NearSlimWidget : SkyWidget(9) // W9 Nächste Moschee schmal (4×1)
class SunWidget : SkyWidget(12)     // W12 Sonnenbahn 4×2 (auch Sperrbildschirm)
class SunNearWidget : SkyWidget(13) // W13 Sonnenbahn + nächste Moschee 4×2

/** Widget-Stapel (groß 10, schmal 11): mehrere Widgets auf einem Platz, durchwischen. */
open class StackWidget(private val slim: Boolean) : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        Prefs.init(ctx)
        val app = ctx.applicationContext
        Widgets.run { ids.forEach { Widgets.pushStack(app, mgr, it, slim) } }
        Widgets.scheduleTick(ctx)
        Scheduler.schedule(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) {
        Prefs.init(ctx)
        Widgets.run { Widgets.pushStack(ctx.applicationContext, mgr, id, slim) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Widgets.ACTION_NEXT) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
            Prefs.init(ctx)
            val n = Prefs.stackKinds(slim).size.coerceAtLeast(1)
            val sp = ctx.getSharedPreferences("stackpos", Context.MODE_PRIVATE)
            val idx = (sp.getInt("p$id", 0) + 1) % n
            sp.edit().putInt("p$id", idx).apply()
            val v = RemoteViews(ctx.packageName, R.layout.widget_stack)
            v.setDisplayedChild(R.id.stack, idx)
            AppWidgetManager.getInstance(ctx).partiallyUpdateAppWidget(id, v)
            return
        }
        super.onReceive(ctx, intent)
    }
}
class StackBigWidget : StackWidget(false)
class StackSlimWidget : StackWidget(true)

/** Wächter-Job (alle 15 Min): falls der Minutentakt von Android gestoppt wurde. */
class WidgetWatchJob : android.app.job.JobService() {
    override fun onStartJob(params: android.app.job.JobParameters?): Boolean {
        Prefs.init(this)
        Widgets.mark(this, "watch")
        Widgets.run {
            try { Widgets.updateAllNow(applicationContext) } finally { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: android.app.job.JobParameters?): Boolean = false
}

/** Minutentakt: Countdowns springen jede Minute weiter (weckt das Handy nicht auf). */
class WidgetTick : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx)
        Widgets.mark(ctx, "tick")
        val pr = goAsync()
        Widgets.run {
            try { Widgets.updateAllNow(ctx) } finally { pr.finish() }
        }
    }
}

object Widgets {
    private val classes = mapOf(
        1 to SmallWidget::class.java, 2 to RingWidget::class.java, 3 to BarWidget::class.java,
        4 to MediumWidget::class.java, 5 to MosqueWidget::class.java, 6 to DayWidget::class.java,
        7 to BandWidget::class.java, 8 to NearWidget::class.java, 9 to NearSlimWidget::class.java,
        12 to SunWidget::class.java, 13 to SunNearWidget::class.java
    )

    /** Was in den Stapeln liegen darf (in dieser Reihenfolge). */
    val STACK_BIG = listOf(8, 5, 4, 12, 13, 1, 2)
    val STACK_SLIM = listOf(9, 3, 7)

    /** Nur „Nächste Moschee“ neu zeichnen (vom Radar bei jedem neuen Standort). */
    fun updateNear(ctx: Context) {
        val app = ctx.applicationContext
        run {
            val m = AppWidgetManager.getInstance(app)
            m.getAppWidgetIds(ComponentName(app, NearWidget::class.java)).forEach { push(app, m, it, 8) }
            m.getAppWidgetIds(ComponentName(app, NearSlimWidget::class.java)).forEach { push(app, m, it, 9) }
            m.getAppWidgetIds(ComponentName(app, SunNearWidget::class.java)).forEach { push(app, m, it, 13) }
            updateStacks(app, m)
        }
    }
    private val exec = Executors.newSingleThreadExecutor()
    private val bases = HashMap<Int, WidgetPainter.Base>()
    @Volatile private var favCache: Pair<Long, Mosque?>? = null

    fun run(block: () -> Unit) {
        exec.execute { try { block() } catch (e: Throwable) { mark(app0, "err", e.toString()) } }
    }

    @Volatile private var app0: Context? = null

    /** Diagnose: wann zuletzt getickt / gezeichnet wurde, letzter Fehler. */
    fun mark(ctx: Context?, what: String, err: String? = null) {
        val c = ctx?.applicationContext ?: return
        app0 = c
        try {
            val e = c.getSharedPreferences("wdiag", Context.MODE_PRIVATE).edit().putLong(what, System.currentTimeMillis())
            if (err != null) e.putString("errText", err.take(160))
            e.apply()
        } catch (x: Exception) {
        }
    }

    fun diag(ctx: Context): android.content.SharedPreferences = ctx.getSharedPreferences("wdiag", Context.MODE_PRIVATE)

    /** Von laufenden Diensten (Live-Countdown, Radar): Widgets neu zeichnen, falls der Minutentakt hängt. */
    fun updateIfStale(ctx: Context) {
        val last = diag(ctx).getLong("push", 0L)
        if (System.currentTimeMillis() - last > 55_000L) updateAll(ctx)
    }

    /** Wächter: alle 15 Min von Android geweckt, zeichnet neu und stellt den Minutentakt wieder an. */
    fun scheduleWatch(ctx: Context) {
        val js = ctx.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        if (js.getPendingJob(WATCH_JOB) != null) return
        val job = android.app.job.JobInfo.Builder(WATCH_JOB, ComponentName(ctx, WidgetWatchJob::class.java))
            .setPeriodic(15 * 60_000L)
            .setPersisted(false)
            .build()
        try { js.schedule(job) } catch (e: Exception) { }
    }
    const val WATCH_JOB = 4712

    fun forget(id: Int) {
        run { synchronized(bases) { bases.remove(id) } }
    }

    /** Von überall aufrufbar (Gebetswechsel, Einstellungen, Wetter): zeichnet alle Widgets neu. */
    fun updateAll(ctx: Context) {
        val app = ctx.applicationContext
        run { updateAllNow(app) }
    }

    fun updateAllNow(ctx: Context) {
        val m = AppWidgetManager.getInstance(ctx)
        maybeLocate(ctx, m)
        var any = false
        for ((kind, cls) in classes) {
            m.getAppWidgetIds(ComponentName(ctx, cls)).forEach {
                any = true
                push(ctx, m, it, kind)
            }
        }
        if (stackIds(ctx, m).isNotEmpty()) {
            any = true
            updateStacks(ctx, m)
        }
        if (any) {
            scheduleTick(ctx)
            scheduleWatch(ctx)
            refreshWeather(ctx)
        } else {
            cancelTick(ctx)
        }
    }

    /** Darf die App den Standort auch im Hintergrund lesen („Immer erlauben“)? */
    fun bgLocOk(ctx: Context): Boolean {
        fun has(p: String) = ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val fg = has(android.Manifest.permission.ACCESS_FINE_LOCATION) || has(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        return fg && (Build.VERSION.SDK_INT < 29 || has(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    @Volatile private var locating = 0L

    /** Live-Radar beim Fahren automatisch einschalten (geht nur mit „Akku frei“, sonst verbietet Android den Start). */
    fun autoRadar(ctx: Context) {
        if (!Prefs.radarAuto || Prefs.radar || !hasLocPermission(ctx)) return
        try {
            Prefs.radar = true
            Prefs.radarByAuto = true
            if (!RadarService.start(ctx)) { Prefs.radar = false; Prefs.radarByAuto = false }
        } catch (e: Exception) {
            Prefs.radar = false; Prefs.radarByAuto = false
        }
    }

    /**
     * Live-Standort für „Nächste Moschee“: höchstens alle 4 Minuten, nur wenn ein solches Widget (oder ein Stapel) liegt.
     * Nimmt zuerst einen frischen Standort, den das Handy schon kennt; sonst kurz über Netzwerk (spart Akku), sonst GPS.
     */
    @android.annotation.SuppressLint("MissingPermission")
    private fun maybeLocate(ctx: Context, m: AppWidgetManager) {
        if (!Prefs.widgetLiveLoc || !bgLocOk(ctx)) return
        val needs = m.getAppWidgetIds(ComponentName(ctx, NearWidget::class.java)).isNotEmpty() ||
            m.getAppWidgetIds(ComponentName(ctx, NearSlimWidget::class.java)).isNotEmpty() ||
            m.getAppWidgetIds(ComponentName(ctx, SunNearWidget::class.java)).isNotEmpty() ||
            stackIds(ctx, m).isNotEmpty()
        if (!needs) return
        val now = System.currentTimeMillis()
        val sp = ctx.getSharedPreferences("radarfix", Context.MODE_PRIVATE)
        if (now - sp.getLong("at", 0L) < 4 * 60_000L || now - locating < 60_000L) return
        val lm = ctx.getSystemService(android.location.LocationManager::class.java) ?: return
        fun save(l: android.location.Location) {
            val pLat = sp.getFloat("lat", 0f).toDouble(); val pLng = sp.getFloat("lng", 0f).toDouble()
            val pAt = sp.getLong("at", 0L)
            sp.edit().putFloat("lat", l.latitude.toFloat()).putFloat("lng", l.longitude.toFloat()).putLong("at", System.currentTimeMillis()).apply()
            updateNear(ctx)
            // Fährt man (schneller als ~20 km/h)? → Live-Radar automatisch an, damit das Widget laufend mitgeht
            val dt = (System.currentTimeMillis() - pAt) / 1000f
            val v = when {
                l.hasSpeed() && l.speed > 0f -> l.speed
                pAt > 0 && dt in 20f..900f -> Mosques.distance(pLat, pLng, l.latitude, l.longitude) / dt
                else -> 0f
            }
            if (v > 5.5f) autoRadar(ctx)
        }
        try {
            val known = listOf(android.location.LocationManager.PASSIVE_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.GPS_PROVIDER)
                .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
            if (known != null && now - known.time < 3 * 60_000L) { save(known); return }
            if (Build.VERSION.SDK_INT < 30) { known?.let { save(it) }; return }
            val prov = listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.GPS_PROVIDER)
                .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return
            locating = now
            val cancel = android.os.CancellationSignal()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ cancel.cancel() }, 30_000L)
            lm.getCurrentLocation(prov, cancel, ctx.mainExecutor) { l ->
                locating = 0L
                if (l != null) save(l) else if (known != null && now - known.time < 30 * 60_000L) save(known)
            }
        } catch (e: Exception) {
            locating = 0L
        }
    }

    /** Wetter aktuell halten (höchstens alle 30 Min), danach neu zeichnen. */
    fun refreshWeather(ctx: Context) {
        val app = ctx.applicationContext
        Weather.refreshIfNeeded(app, Prefs.lat, Prefs.lng) { updateAll(app) }
    }

    private fun tickIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 77, Intent(ctx, WidgetTick::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun scheduleTick(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val next = (System.currentTimeMillis() / 60_000L + 1) * 60_000L + 200L
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.set(AlarmManager.RTC, next, tickIntent(ctx))
            else am.setExact(AlarmManager.RTC, next, tickIntent(ctx))
        } catch (e: Exception) {
            am.set(AlarmManager.RTC, next, tickIntent(ctx))
        }
    }

    private fun cancelTick(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java)?.cancel(tickIntent(ctx))
    }

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    const val ACTION_NEXT = "com.gebetszeiten.app.STACK_NEXT"

    /** Androids Kartenstapel: Karten sind 90 % groß, die vordere ist um 10 % nach unten verschoben. */
    const val STACK_SHIFT = 0.1f
    /** Rahmen, den der Kartenstapel um jede Karte lässt (dp) */
    const val STACK_FRAME = 4f
    /** Reserve, damit an den Rändern sicher nichts von den Karten dahinter durchblitzt (dp) */
    const val STACK_BLEED = 1.5f

    /**
     * Maße für den Stapel in dp: [Breite, Höhe] des Kartenstapels und [Breite, Höhe] der vorderen Karte.
     * Der Stapel ist größer als das Widget, damit die vordere Karte es ganz ausfüllt (+4 dp Reserve gegen Ränder).
     */
    fun stackGeom(mgr: AppWidgetManager, id: Int, slim: Boolean): FloatArray {
        val (w, h) = sizeDp(mgr, id, if (slim) 11 else 10)
        if (Build.VERSION.SDK_INT < 31) return floatArrayOf(w.toFloat(), h.toFloat(), w * 0.9f, h * 0.9f)
        val cw = w + 2f * STACK_BLEED
        val ch = h + 2f * STACK_BLEED
        val sw = (cw + 2f * STACK_FRAME) / (1f - STACK_SHIFT)
        val sh = (ch + 2f * STACK_FRAME) / (1f - STACK_SHIFT)
        return floatArrayOf(sw, sh, cw, ch)
    }

    /** Stapel komplett neu aufbauen (nach Update der App oder wenn sich ihr Inhalt ändert). */
    fun refreshStacks(ctx: Context) {
        val app = ctx.applicationContext
        val m = AppWidgetManager.getInstance(app)
        run {
            m.getAppWidgetIds(ComponentName(app, StackBigWidget::class.java)).forEach { pushStack(app, m, it, false) }
            m.getAppWidgetIds(ComponentName(app, StackSlimWidget::class.java)).forEach { pushStack(app, m, it, true) }
        }
    }

    fun stackIds(ctx: Context, m: AppWidgetManager): IntArray =
        m.getAppWidgetIds(ComponentName(ctx, StackBigWidget::class.java)) + m.getAppWidgetIds(ComponentName(ctx, StackSlimWidget::class.java))

    /**
     * Karten für den Stapel: jedes Widget fertig gezeichnet. Für Endlos-Wischen braucht der Kartenstapel
     * mindestens 6 Karten, darum wird bei Bedarf wiederholt (1, 2, 3, 1, 2, 3); Hochwischen = nächstes Widget.
     */
    fun stackItems(ctx: Context, mgr: AppWidgetManager, id: Int, slim: Boolean): List<RemoteViews> {
        val g = stackGeom(mgr, id, slim)
        val now = System.currentTimeMillis()
        val kinds = Prefs.stackKinds(slim)
        // Karten in voller Bildschirmschärfe zeichnen: der Kartenstapel richtet sich nach der Bildgröße –
        // ein kleineres Bild verschiebt die Karten (dann schauen die dahinter wieder heraus).
        val cards = kinds.mapIndexedNotNull { i, k ->
            try {
                val (bmp, fav, hit) = paint(ctx, k, g[2].toInt(), g[3].toInt(), null, now, null, square = Build.VERSION.SDK_INT >= 31, maxScale = 4f)
                val v = RemoteViews(ctx.packageName, R.layout.widget_stack_item)
                v.setImageViewBitmap(R.id.item_img, bmp)
                v.setContentDescription(R.id.item_img, describe(k, now))
                v.setOnClickFillInIntent(R.id.item_root, Intent())
                placeHit(v, R.id.item_hit, hit)
                if (hit != null && fav != null) {
                    v.setOnClickFillInIntent(R.id.item_hit, Intent()
                        .putExtra("lat", fav.lat ?: 0.0).putExtra("lng", fav.lng ?: 0.0).putExtra("name", fav.name))
                }
                v
            } catch (e: Throwable) {
                mark(ctx, "err", "stack $k: $e"); null
            }
        }
        val n = cards.size
        if (n < 2) return cards
        val count = ((6 + n - 1) / n) * n
        return List(count) { p -> cards[((-p) % n + n) % n] }
    }

    /**
     * Stapel zeichnen. Ab Android 12 liegen die Karten direkt im Widget (jede Minute komplett neu, bleibt auf der
     * aktuellen Karte); davor liefert sie StackService.
     */
    fun pushStack(ctx: Context, mgr: AppWidgetManager, id: Int, slim: Boolean, fresh: Boolean = false) {
        try {
            // „fresh“: Stapel komplett neu aufbauen (anderes, gleich aussehendes Layout) – richtet eine Karte,
            // die beim schnellen Wischen schief hängen geblieben ist, wieder gerade (startet bei der ersten Karte).
            val sp = ctx.getSharedPreferences("stackpos", Context.MODE_PRIVATE)
            var alt = sp.getBoolean("alt$id", false)
            if (fresh) { alt = !alt; sp.edit().putBoolean("alt$id", alt).apply() }
            val v = RemoteViews(ctx.packageName, if (alt) R.layout.widget_stack_b else R.layout.widget_stack)
            if (Build.VERSION.SDK_INT >= 31) {
                val items = stackItems(ctx, mgr, id, slim)
                val b = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
                items.forEachIndexed { p, it -> b.addItem(p.toLong(), it) }
                v.setRemoteAdapter(R.id.stack, b.build())
            } else {
                val svc = Intent(ctx, StackService::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra("slim", slim)
                svc.data = android.net.Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
                @Suppress("DEPRECATION")
                v.setRemoteAdapter(R.id.stack, svc)
            }
            v.setEmptyView(R.id.stack, R.id.empty)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            v.setPendingIntentTemplate(R.id.stack, PendingIntent.getActivity(ctx, 5000 + id, Intent(ctx, RouteActivity::class.java), flags))
            // Kartenstapel so vergrößern und verschieben, dass die vordere Karte genau den Widget-Platz füllt
            // und die Karten dahinter außerhalb liegen (werden abgeschnitten): gerade, mittig, mit Wischen + Einrasten.
            if (Build.VERSION.SDK_INT >= 31) {
                val g = stackGeom(mgr, id, slim)
                val dip = android.util.TypedValue.COMPLEX_UNIT_DIP
                // Fester Rahmen wie beim iPhone: der Himmel bleibt stehen, die Karten gleiten darin (runde Ecken)
                val (wDp, hDp) = sizeDp(mgr, id, if (slim) 11 else 10)
                val k = min(wDp / 360f, hDp / (if (slim) 80f else 170f)).coerceIn(0.78f, 1.12f)
                val rad = 26f * k
                v.setImageViewBitmap(R.id.stack_bg, frameBitmap(ctx, wDp, hDp, rad))
                v.setViewOutlinePreferredRadius(R.id.stack_clip, rad, dip)
                v.setViewLayoutWidth(R.id.stack, g[0], dip)
                v.setViewLayoutHeight(R.id.stack, g[1], dip)
                v.setViewLayoutMargin(R.id.stack, RemoteViews.MARGIN_LEFT, -(STACK_FRAME + STACK_BLEED), dip)
                v.setViewLayoutMargin(R.id.stack, RemoteViews.MARGIN_TOP, -(STACK_FRAME + STACK_SHIFT * g[1] + STACK_BLEED), dip)
            }
            mgr.updateAppWidget(id, v)
            if (Build.VERSION.SDK_INT < 31) mgr.notifyAppWidgetViewDataChanged(intArrayOf(id), R.id.stack)
            mark(ctx, "stack")
        } catch (e: Throwable) {
            mark(ctx, "err", "stack: $e")
        }
    }

    /** Hintergrund (Himmel) des Stapel-Rahmens, mit runden Ecken. */
    private fun frameBitmap(ctx: Context, wDp: Int, hDp: Int, radDp: Float): android.graphics.Bitmap {
        val s = min(2f, ctx.resources.displayMetrics.density)
        val w = max(1, (wDp * s).toInt()); val h = max(1, (hDp * s).toInt())
        val now = System.currentTimeMillis()
        val base = WidgetPainter.base(ctx, w, h, s, now, "frame-$w-$h-${now / 900_000L}")
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Path().apply { addRoundRect(android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), radDp * s, radDp * s, android.graphics.Path.Direction.CW) }
        c.clipPath(p)
        c.drawBitmap(base.sky, 0f, 0f, null)
        return out
    }

    /** Alle Stapel neu zeichnen (ab Android 12 komplett, davor über StackService). */
    private fun updateStacks(ctx: Context, m: AppWidgetManager) {
        if (Build.VERSION.SDK_INT >= 31) {
            // Bildschirm aus oder gesperrt: niemand sieht hin → Stapel frisch aufbauen (behebt hängende Karten)
            val locked = try {
                ctx.getSystemService(android.os.PowerManager::class.java)?.isInteractive == false ||
                    ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
            } catch (e: Exception) { false }
            val sp = ctx.getSharedPreferences("stackpos", Context.MODE_PRIVATE)
            val fresh = !Prefs.stackKeep && locked && !sp.getBoolean("lockedFresh", false)
            sp.edit().putBoolean("lockedFresh", locked).apply()
            m.getAppWidgetIds(ComponentName(ctx, StackBigWidget::class.java)).forEach { pushStack(ctx, m, it, false, fresh) }
            m.getAppWidgetIds(ComponentName(ctx, StackSlimWidget::class.java)).forEach { pushStack(ctx, m, it, true, fresh) }
        } else {
            stackIds(ctx, m).takeIf { it.isNotEmpty() }?.let { m.notifyAppWidgetViewDataChanged(it, R.id.stack) }
        }
    }

    /** Daten für Widgets mit Moschee (5, 8, 9). */
    internal fun dataFor(ctx: Context, kind: Int, now: Long): WidgetPainter.Fav? = when (kind) {
        5 -> favData(ctx, now); 8, 9, 13 -> nearData(ctx, now); else -> null
    }

    /** Ein Widget als Bild in Pixeln zeichnen; liefert Bild, Moschee-Daten und die Route-Tippfläche (in dp). */
    internal fun paint(ctx: Context, kind: Int, wDp: Int, hDp: Int, cacheId: Int?, now: Long, dots: Pair<Int, Int>? = null, square: Boolean = false, maxScale: Float = 3f): Triple<android.graphics.Bitmap, WidgetPainter.Fav?, android.graphics.RectF?> {
        val s = min(maxScale, ctx.resources.displayMetrics.density)
        val w = max(1, (wDp * s).toInt())
        val h = max(1, (hDp * s).toInt())
        val wx = Weather.current(ctx)
        val key = "$kind-$w-$h-${wx?.at ?: 0}-${now / 900_000L}"
        var base = cacheId?.let { synchronized(bases) { bases[it] } }
        if (base == null || base.key != key) {
            val u = s * min(w / (170f * s), h / (170f * s)).coerceIn(0.78f, 1.12f)
            base = WidgetPainter.base(ctx, w, h, u, now, key)
            if (cacheId != null) synchronized(bases) { bases[cacheId] = base }
        }
        val fav = dataFor(ctx, kind, now)
        synchronized(WidgetPainter) {
            val bmp = WidgetPainter.draw(ctx, kind, base, s, now, fav, dots, square)
            val hr = WidgetPainter.hit?.let { android.graphics.RectF(it.left / s, it.top / s, it.right / s, it.bottom / s) }
            return Triple(bmp, fav, if (fav?.lat != null) hr else null)
        }
    }

    /** Öffnet Route (mit Ziel) oder die App. */
    internal fun routeIntent(ctx: Context, fav: WidgetPainter.Fav): Intent =
        Intent(ctx, RouteActivity::class.java).putExtra("lat", fav.lat ?: 0.0).putExtra("lng", fav.lng ?: 0.0).putExtra("name", fav.name)

    /** Tippfläche „Route“ über dem Bild platzieren (Android 12+). */
    fun placeHit(v: RemoteViews, hitId: Int, r: android.graphics.RectF?) {
        if (r == null || Build.VERSION.SDK_INT < 31) {
            v.setViewVisibility(hitId, android.view.View.GONE)
            return
        }
        val dip = android.util.TypedValue.COMPLEX_UNIT_DIP
        val m = 3f
        v.setViewVisibility(hitId, android.view.View.VISIBLE)
        v.setViewLayoutMargin(hitId, RemoteViews.MARGIN_LEFT, max(0f, r.left - m), dip)
        v.setViewLayoutMargin(hitId, RemoteViews.MARGIN_TOP, max(0f, r.top - m), dip)
        v.setViewLayoutWidth(hitId, r.width() + 2 * m, dip)
        v.setViewLayoutHeight(hitId, r.height() + 2 * m, dip)
    }

    /** Größe des Widgets in dp (Hochformat: Breite = min, Höhe = max). */
    fun sizeDp(mgr: AppWidgetManager, id: Int, kind: Int): Pair<Int, Int> {
        val (dw, dh) = when (kind) { 1, 2 -> 170 to 170; 3, 7, 9, 11 -> 360 to 80; 6 -> 360 to 380; 8 -> 360 to 190; else -> 360 to 170 }
        val o = mgr.getAppWidgetOptions(id)
        val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: dw
        val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: dh
        return w to h
    }

    private fun favMosque(ctx: Context): Mosque? {
        val id = Prefs.favId
        if (id.isBlank()) return null
        val now = System.currentTimeMillis()
        favCache?.let { (at, m) -> if (now - at < 10 * 60_000L && m?.id == id) return m }
        val m = try { Mosques.listAll(ctx).firstOrNull { it.id == id } } catch (e: Exception) { null }
        favCache = now to m
        return m
    }

    /** Nächste Moschee: Standort vom Live-Radar (wenn frisch), sonst der eingestellte Ort. */
    private fun nearData(ctx: Context, now: Long): WidgetPainter.Fav? {
        val sp = ctx.getSharedPreferences("radarfix", Context.MODE_PRIVATE)
        val fresh = now - sp.getLong("at", 0L) < 20 * 60_000L
        val lat = if (fresh) sp.getFloat("lat", 0f).toDouble() else Prefs.lat
        val lng = if (fresh) sp.getFloat("lng", 0f).toDouble() else Prefs.lng
        val m = try {
            // dieselben Filter wie auf der Karte (Moscheen / Gebetsplätze / Wudu)
            allPlaces(ctx).filter {
                when (it.category) {
                    "Moschee" -> Prefs.showMosques
                    Places.CAT_WUDU -> Prefs.showWudu
                    else -> Prefs.showPrayer
                }
            }.minByOrNull { Mosques.distance(lat, lng, it.lat, it.lng) }
        } catch (e: Exception) { null } ?: return null
        return favFor(m, lat, lng, now, withDist = true)
    }

    private fun favData(ctx: Context, now: Long): WidgetPainter.Fav? {
        val m = favMosque(ctx) ?: return null
        return favFor(m, Prefs.lat, Prefs.lng, now, withDist = false)
    }

    private fun favFor(m: Mosque, lat: Double, lng: Double, now: Long, withDist: Boolean): WidgetPainter.Fav {
        val evs = Times.around(now)
        val dist = Mosques.distance(lat, lng, m.lat, m.lng)
        val travel = travelMin(dist, Prefs.travelMode)
        val distLine = if (!withDist) null else Mosques.fmtDist(dist) + " · " +
            t(if (Prefs.travelMode == 1) "w_dist_walk" else "w_dist_car", Fmt.duration(travel * 60_000L))
        val f = mosqueFocus(m, evs, now) ?: return WidgetPainter.Fav(NameFmt.name(m.name), "", "–", null, null, travel, distLine = distLine, lat = m.lat, lng = m.lng)
        val after = if (f.phase == 2 && f.nextTitle != null && f.nextAdhanMs != null)
            f.nextTitle + " · " + t("mq_adhan_in", WidgetPainter.cd(f.nextAdhanMs - now)) else null
        return WidgetPainter.Fav(
            NameFmt.name(m.name), "${WidgetPainter.short(f.ev)} · ${t("adhan")}".uppercase(),
            f.adhanTxt, f.adhanMs, f.iqMs, travel, f.phase, after, distLine,
            prayer = WidgetPainter.short(f.ev), lat = m.lat, lng = m.lng
        )
    }

    fun push(ctx: Context, mgr: AppWidgetManager, id: Int, kind: Int) {
        try {
            val now = System.currentTimeMillis()
            val (wDp, hDp) = sizeDp(mgr, id, kind)
            val (bmp, fav, hr) = paint(ctx, kind, wDp, hDp, id, now)
            val v = RemoteViews(ctx.packageName, R.layout.widget_img)
            v.setImageViewBitmap(R.id.bg, bmp)
            v.setContentDescription(R.id.bg, describe(kind, now))
            v.setOnClickPendingIntent(R.id.root, openApp(ctx))
            placeHit(v, R.id.hit, hr)
            if (hr != null && fav != null) {
                v.setOnClickPendingIntent(R.id.hit, PendingIntent.getActivity(ctx, 3000 + id, routeIntent(ctx, fav),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                v.setContentDescription(R.id.hit, t("w_route") + " · " + fav.name)
            }
            mgr.updateAppWidget(id, v)
            mark(ctx, "push")
        } catch (e: Throwable) {
            mark(ctx, "err", "push $kind: $e")
        }
    }

    /** Widget als Bild in fester Größe (für die interne Vorschau-Seite der automatischen Screenshots). */
    fun render(ctx: Context, kind: Int, wDp: Int, hDp: Int, dots: Pair<Int, Int>? = null): android.graphics.Bitmap =
        paint(ctx, kind, wDp, hDp, null, System.currentTimeMillis(), dots).first

    /** Vorlese-Text für Bedienungshilfen (das Widget ist ein Bild). */
    fun describe(kind: Int, now: Long): String {
        val c = WidgetPainter.chain(now)
        return "${c.next.title} ${t("at_time", Fmt.time(c.next.at))}, ${WidgetPainter.cd(c.next.at - now)}"
    }
}
