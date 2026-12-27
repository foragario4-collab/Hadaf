package com.gebetszeiten.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import kotlin.math.max
import android.os.Bundle
import android.os.IBinder
import android.os.Looper

/**
 * Moschee-Radar: läuft im Vordergrund, solange er eingeschaltet ist.
 * Zeigt live die nächste Moschee + nächstes Gebet (auch auf dem Sperrbildschirm)
 * und meldet sich, wenn man nah an einer Moschee ist und bald gebetet wird.
 */
class RadarService : Service(), LocationListener {

    private var lm: LocationManager? = null
    private var lastLoc: Location? = null
    private val handler = android.os.Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            lastLoc?.let { update(it) }
                ?: getSystemService(NotificationManager::class.java)?.notify(ID, build(null))
            Widgets.updateIfStale(this@RadarService)
            if (Prefs.radarByAuto && System.currentTimeMillis() - lastMove > 10 * 60_000L) {
                Prefs.radar = false
                Prefs.radarByAuto = false
                stopSelf()
                return
            }
            handler.postDelayed(this, 30_000L)
        }
    }

    companion object {
        const val ACTION_STOP = "com.gebetszeiten.app.STOP_RADAR"
        const val ID = 70
        const val ALERT_ID = 80

        fun start(ctx: Context): Boolean = try {
            ctx.startForegroundService(Intent(ctx, RadarService::class.java))
            true
        } catch (e: Exception) {
            false
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, RadarService::class.java))
        }
    }

    private var screenReg = false
    private val screen = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            AodActivity.onScreen(c, i.action)
            if (i.action == Intent.ACTION_USER_PRESENT) Updater.quickCheck(c)
            handler.removeCallbacks(tick)
            tick.run()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        Notifs.channels(this)
        if (intent?.action != ACTION_STOP) {
            try { stopService(Intent(this, LiveService::class.java)) } catch (e: Exception) { }
        }
        if (intent?.action == ACTION_STOP) {
            Prefs.radarByAuto = false
            Prefs.radar = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (!hasLocPermission(this)) {
            Prefs.radar = false
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, build(null), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(ID, build(null))
            }
        } catch (e: Exception) {
            Prefs.radar = false
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java)?.cancel(ALERT_ID)
        startUpdates()
        if (!screenReg) {
            screenReg = true
            try {
                registerReceiver(screen, android.content.IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
                })
            } catch (e: Exception) { }
        }
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 60_000L)
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startUpdates() {
        if (lm != null) return
        val m = getSystemService(LocationManager::class.java) ?: return
        lm = m
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).forEach { p ->
            try {
                // auch ausgeschaltete Quellen anmelden – sie liefern, sobald GPS wieder an ist
                m.requestLocationUpdates(p, 30_000L, 50f, this, Looper.getMainLooper())
            } catch (e: Exception) {
            }
        }
        val last = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (last != null) onLocationChanged(last)
    }

    override fun onProviderEnabled(provider: String) {
        getSystemService(NotificationManager::class.java)?.notify(ID, build(lastLoc?.let { Mosques.nearest(this, it.latitude, it.longitude) }))
    }

    override fun onProviderDisabled(provider: String) {
        getSystemService(NotificationManager::class.java)?.notify(ID, build(null))
    }

    // Automatisch gestartet: nach 10 Min ohne Fahrt wieder aus
    private var anchor: Location? = null
    private var lastMove = System.currentTimeMillis()

    override fun onLocationChanged(loc: Location) {
        lastLoc = loc
        val a = anchor
        if (a == null || (loc.hasSpeed() && loc.speed > 2.5f) || a.distanceTo(loc) > 200f) {
            anchor = loc
            lastMove = System.currentTimeMillis()
        }
        if (Mosques.needsRefresh(this, loc.latitude, loc.longitude) && !Mosques.loading) {
            Mosques.refresh(this, loc.latitude, loc.longitude) { lastLoc?.let { update(it) } }
        }
        if (Mosques.mawaqitNeedsRefresh(this, loc.latitude, loc.longitude) && !Mosques.mwLoading) {
            Mosques.refreshMawaqit(this, loc.latitude, loc.longitude) { lastLoc?.let { update(it) } }
        }
        update(loc)
    }

    private fun update(loc: Location) {
        // Immer dieselbe Mitteilung aktualisieren (nächste Moschee wechselt einfach mit) – keine zusätzlichen Meldungen
        val near = Mosques.nearest(this, loc.latitude, loc.longitude)
        getSystemService(NotificationManager::class.java)?.notify(ID, build(near))
        // für das Widget „Nächste Moschee“
        getSharedPreferences("radarfix", MODE_PRIVATE).edit()
            .putFloat("lat", loc.latitude.toFloat()).putFloat("lng", loc.longitude.toFloat()).putLong("at", System.currentTimeMillis()).apply()
        Widgets.updateNear(this)
    }

    private fun nextPrayer(): Ev {
        val now = System.currentTimeMillis()
        return Times.around(now).first { it.at > now && it.kind.prayer }
    }

    /**
     * Eine Mitteilung für alles: laufendes Zeitfenster mit Balken (Fajr bis Shuruq, Dhuhr bis Asr …),
     * nächstes Gebet der nächsten Moschee mit Adhan, Iqamah, Fahrzeit und „ca. vor/nach Iqamah“.
     * Hauptknopf „Route“; ausgeschaltet wird der Radar in der App.
     */
    private fun build(near: Pair<Mosque, Float>?): Notification {
        val now = System.currentTimeMillis()
        val evs = Times.around(now)
        // Zeitfenster mit Balken: auch nachts Isha → Mitternacht → Letztes Drittel → Fajr
        val chain = evs.filter { it.kind.prayer || it.kind == Kind.SUNRISE || it.kind == Kind.MIDNIGHT || it.kind == Kind.LAST_THIRD }
        val next = chain.firstOrNull { it.at > now } ?: nextPrayer()
        val prev = chain.lastOrNull { it.at <= now }
        val prevAt = prev?.at ?: (next.at - 3_600_000L)
        val pct = ((now - prevAt) * 100 / (next.at - prevAt).coerceAtLeast(1)).toInt().coerceIn(0, 100)
        val gpsOff = !Loc.isOn(this)
        val period = t("period_running", prev?.title ?: next.title, next.title, Fmt.time(next.at))

        var title = t("n_radar_active")
        var nameTxt = ""
        var metaTxt = ""
        var line1 = period
        val big = StringBuilder()
        var routeUri: android.net.Uri? = null
        // Für die Live-Mitteilung „Iqamah & Losfahren“ (Android 16)
        var eTarget = 0L; var eIsIq = false; var eTravel = 0L; var eName = ""; var eDist = ""; var eLat = 0.0; var eLng = 0.0
        var eMissed = true
        // Werte für das Design aus dem Entwurf (Kacheln)
        var aLabel = ""; var aTime = ""; var aIn = ""
        var iLabel = ""; var iTime = "–"; var iIn = ""
        var arrText = ""; var diffText = ""; var late = false
        if (gpsOff) {
            title = t("gps_off_title")
            line1 = t("gps_off_text")
            big.append(line1)
        } else if (near != null) {
            val (m, d) = near
            val travel = travelMin(d, Prefs.travelMode)
            title = "${NameFmt.name(m.name)} · ${Mosques.fmtDist(d)} · ${Fmt.duration(travel * 60_000L)}"
            // im Umkreis und Gebet beginnt bald → Hinweis direkt in dieser einen Mitteilung
            val np = nextPrayer()
            val soonMin = (np.at - now) / 60_000L
            if (d <= Prefs.radarRadius && soonMin in 0..30) title = t("n_away", NameFmt.name(m.name), Mosques.fmtDist(d))
            nameTxt = NameFmt.name(m.name)
            metaTxt = "${Mosques.fmtDist(d)} · ${Fmt.duration(travel * 60_000L)}"
            val arr = now + travel * 60_000L
            // gleiche Phasen wie „Meine Moschee“: Adhan in … → Iqamah in … → Iqamah verpasst (bis 30 Min vor dem nächsten Adhan)
            val f = mosqueFocus(m, evs, now)
            val p = f?.ev ?: next
            val adhanTxt = f?.adhanTxt ?: Fmt.time(p.at)
            val adhanMs = f?.adhanMs ?: p.at
            val iqMs = f?.iqMs
            val missed = f?.phase == 2
            val after = if (f != null && f.nextTitle != null && f.nextAdhanMs != null)
                f.nextTitle + " · " + t("mq_adhan_in", WidgetPainter.cd(f.nextAdhanMs - now)) else null
            line1 = if (f != null) "${p.title} · ${f.statusText(now)}" else "${p.title} $adhanTxt"
            aLabel = "${p.title} · ADHAN".uppercase()
            aTime = adhanTxt
            aIn = if (adhanMs > now) t("in_time", Fmt.duration(adhanMs - now)) else t("started")
            iLabel = t("iqamah").uppercase()
            arrText = t("arrival", Fmt.time(arr))
            if (iqMs != null) {
                iTime = Fmt.time(iqMs)
                iIn = if (iqMs > now) t("in_time", Fmt.duration(iqMs - now)) else t("w_missed")
                if (missed) {
                    late = true
                    arrText = f!!.statusText(now)
                    diffText = after ?: ""
                } else {
                    val df = (iqMs - arr) / 60_000L
                    late = df < 0
                    diffText = if (df >= 0) t("diff_before", Fmt.duration(df * 60_000L)) else t("diff_after", Fmt.duration(-df * 60_000L))
                }
            }
            big.append(period).append('\n')
            if (iqMs != null && !missed) {
                big.append(
                    t(
                        "radar_next_line", p.title, adhanTxt, Fmt.duration((adhanMs - now).coerceAtLeast(0)),
                        Fmt.time(iqMs), Fmt.duration((iqMs - now).coerceAtLeast(0))
                    )
                ).append('\n')
                val diff = (iqMs - arr) / 60_000L
                big.append(t("arrival", Fmt.time(arr))).append(" · ")
                    .append(if (diff >= 0) t("diff_before", Fmt.duration(diff * 60_000L)) else t("diff_after", Fmt.duration(-diff * 60_000L)))
            } else if (missed) {
                big.append("${p.title} · ${f!!.statusText(now)}")
                after?.let { big.append('\n').append(it) }
            } else {
                big.append("${p.title} $adhanTxt · ${t("in_time", Fmt.duration((adhanMs - now).coerceAtLeast(0)))}").append('\n')
                    .append(t("arrival", Fmt.time(arr)))
            }
            routeUri = android.net.Uri.parse("geo:${m.lat},${m.lng}?q=${m.lat},${m.lng}(${android.net.Uri.encode(NameFmt.name(m.name))})")
            eTarget = iqMs ?: adhanMs; eIsIq = iqMs != null; eTravel = travel * 60_000L
            eName = NameFmt.name(m.name); eDist = Mosques.fmtDist(d); eLat = m.lat; eLng = m.lng
            eMissed = missed || eTarget <= now
        } else {
            big.append(period)
        }

        // Ab Android 16 bleibt die Gebetszeit oben in der Statusleiste – das geht nur ohne eigenes Design,
        // deshalb dort immer die Android-Darstellung mit Balken. Das Hadaf-Design nur auf älteren Geräten.
        val custom = Prefs.notifDesign && near != null && !gpsOff && Build.VERSION.SDK_INT < 36
        val extras = Bundle().apply { putBoolean("android.requestPromotedOngoing", !custom) }
        val b = Notification.Builder(this, Notifs.CH_LIVE)
            .setSmallIcon(R.drawable.ic_live_dot)
            .setColor(0xFF0B6E5F.toInt())
            .setContentTitle(title)
            .setContentText(line1)
            .setStyle(Notification.BigTextStyle().bigText(big.toString()))
            .setContentIntent(
                if (gpsOff) PendingIntent.getActivity(
                    this, 11, Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ) else Notifs.openApp(this)
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(next.at)
            .setShowWhen(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_PROGRESS)  // wie die Live-Anzeige, die in der Statusleiste erscheint
            .addExtras(extras)
        val live16 = !custom && Build.VERSION.SDK_INT >= 36
        var routeStart: PendingIntent? = null
        routeUri?.let { uri ->
            // Ab Android 16 startet „Route starten“ die Navigation direkt (wie im Widget)
            val routePi = if (live16) PendingIntent.getActivity(
                this, 12, Intent(this, RouteActivity::class.java).putExtra("lat", eLat).putExtra("lng", eLng).putExtra("name", eName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ) else PendingIntent.getActivity(
                this, 12, Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            routeStart = routePi
            // Im Hadaf-Design sind die Knöpfe Teil der Gestaltung – keine zusätzlichen Android-Knöpfe darunter
            if (!custom) b.addAction(Notification.Action.Builder(null, if (live16) t("n_route_start") else t("route"), routePi).build())
        }
        val mapPi = PendingIntent.getActivity(
            this, 13,
            Intent(this, MainActivity::class.java).putExtra("openTab", 2)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val curPrayer = evs.lastOrNull { it.kind.prayer && it.at <= now }
        val done = curPrayer?.takeIf { Prefs.prayedAt != it.at }?.let { Notifs.prayedLabel() to Notifs.prayedPi(this, it.at) }
        if (live16) {
            if (curPrayer != null && Prefs.prayedAt != curPrayer.at) b.addAction(Notifs.prayedAction(this, curPrayer.at))
        } else if (!custom) b.addAction(Notification.Action.Builder(null, t("other_mosque"), mapPi).build())
        if (custom) {
            val rv = android.widget.RemoteViews(packageName, R.layout.notif_radar_big)
            rv.setTextViewText(R.id.n_title, nameTxt)
            rv.setTextViewText(R.id.n_meta, metaTxt)
            rv.setTextViewText(R.id.n_period, period)
            rv.setProgressBar(R.id.n_bar, 100, pct, false)
            rv.setTextViewText(R.id.n_a_label, aLabel)
            rv.setTextViewText(R.id.n_a_time, aTime)
            rv.setTextViewText(R.id.n_a_in, aIn)
            rv.setTextViewText(R.id.n_i_label, iLabel)
            rv.setTextViewText(R.id.n_i_time, iTime)
            rv.setTextViewText(R.id.n_i_in, iIn)
            rv.setTextViewText(R.id.n_arr, arrText)
            rv.setTextViewText(R.id.n_diff, diffText)
            val c = if (late) 0xFFD70015.toInt() else 0xFF2DA44E.toInt()
            rv.setTextColor(R.id.n_arr, c)
            rv.setTextColor(R.id.n_diff, c)
            rv.setInt(R.id.n_arr_box, "setBackgroundResource", if (late) R.drawable.notif_late else R.drawable.notif_ok)
            rv.setTextViewText(R.id.n_route, t("route"))
            rv.setTextViewText(R.id.n_other, t("other_mosque"))
            routeUri?.let { uri ->
                rv.setOnClickPendingIntent(
                    R.id.n_route,
                    PendingIntent.getActivity(
                        this, 14, Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            rv.setOnClickPendingIntent(R.id.n_other, mapPi)
            b.setStyle(Notification.DecoratedCustomViewStyle())
            b.setCustomBigContentView(rv)
        } else if (live16 && !gpsOff && near != null && !eMissed) {
            // „Iqamah & Losfahren“: Balken bis zur Iqamah, orange ab „Losfahren“, das Auto wandert mit
            val leave = eTarget - eTravel
            val startAt = max(prevAt, eTarget - 90 * 60_000L).coerceAtMost(now)
            val green = ((leave - startAt) / 60_000L).toInt().coerceAtLeast(0)
            val orange = ((eTarget - max(leave, startAt)) / 60_000L).toInt().coerceAtLeast(1)
            val tLabel = if (eIsIq) t("iqamah") else t("adhan")
            // Schlicht: nur „Losfahren in“ bzw. „Iqamah in“ und daneben der laufende Timer
            if (leave > now) b.setContentTitle(Notifs.bigTitle(t("n_leave_in", "").trim(), leave - now)).setWhen(leave)
            else b.setContentTitle(Notifs.bigTitle(t("w_x_in", tLabel), eTarget - now)).setWhen(eTarget)
            b.setShowWhen(false).setUsesChronometer(false)
            b.setContentText(null)
            b.setStyle(null)
            Notifs.setChip(b, if (leave > now) t("c_leave") + " " + Fmt.time(leave) else Notifs.chipText(next, next.at - now))
            Notifs.textIcon(this, b, if (leave > now) t("c_leave") + " " + Fmt.time(leave) else Notifs.chipText(next, next.at - now))
            Notifs.card(
                this, b, Notifs.Card(
                    if (leave > now) t("n_leave_in", "").trim() else t("w_x_in", tLabel), eName,
                    until = if (leave > now) leave else eTarget, from = startAt,
                    color = if (leave > now) 0xFF4FD6BC.toInt() else 0xFFFFA94D.toInt(),
                    left = eName, right = tLabel + " " + Fmt.time(eTarget),
                    buttons = listOfNotNull(routeStart?.let { t("n_route_start") to it }, done)
                )
            )
        } else if (live16 && !gpsOff) {
            // Keine Moschee in der Nähe oder Gebet verpasst: gleich schlicht wie die normale Live-Anzeige –
            // „Asr in 1:39“, am Sperrbildschirm groß, im Always-on-Display als Live-Balken
            val label = t("w_x_in", next.title)
            b.setContentTitle(Notifs.bigTitle(label, next.at - now)).setWhen(next.at)
            b.setShowWhen(false).setUsesChronometer(false)
            b.setContentText(null)
            b.setStyle(null)
            Notifs.setChip(b, Notifs.chipText(next, next.at - now))
            Notifs.textIcon(this, b, Notifs.chipText(next, next.at - now))
            Notifs.card(
                this, b, Notifs.Card(
                    next.title, t("at_time", Fmt.time(next.at)), until = next.at, from = prevAt,
                    color = when (next.kind) {
                        Kind.MIDNIGHT, Kind.LAST_THIRD, Kind.FAJR -> 0xFF8F8BF0.toInt()
                        Kind.SUNRISE -> 0xFFFFC94D.toInt()
                        else -> 0xFF4FD6BC.toInt()
                    },
                    left = prev?.let { it.title + " " + Fmt.time(it.at) } ?: "", right = next.title + " " + Fmt.time(next.at),
                    buttons = listOfNotNull(done)
                )
            )
        } else {
            Notifs.bigOff(this)
            Notifs.applyLiveStyle(b, pct, Notifs.chipText(next, next.at - now))
        }
        return b.build()
    }

    @Deprecated("Für alte Android-Versionen")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        Notifs.bigOff(this)
        if (screenReg) try { unregisterReceiver(screen) } catch (e: Exception) { }
        try {
            lm?.removeUpdates(this)
        } catch (e: Exception) {
        }
        lm = null
        getSystemService(NotificationManager::class.java)?.cancel(ID)
        // Radar aus → normale Live-Anzeige übernimmt wieder
        try { Scheduler.showCurrentLive(this) } catch (e: Exception) { }
        super.onDestroy()
    }
}
