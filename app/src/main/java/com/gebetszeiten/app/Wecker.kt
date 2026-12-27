package com.gebetszeiten.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Eine Weckzeit: [base] 0 = vor Beginn, 1 = nach Beginn, 2 = vor Ende des Gebets. */
data class WeckStart(val base: Int, val min: Int)

/** Ein Läuten für das Gebet [ev], das bei [end] endet; [next] = nächstes Läuten desselben Gebets. */
data class WeckRing(val at: Long, val ev: Ev, val end: Ev, val next: Long?, val test: Boolean = false)

/**
 * Gebetswecker: läutet ab der gewählten Weckzeit im eingestellten Abstand immer wieder bis zum Ende
 * der Gebetszeit (bzw. bei „vor Beginn“ bis zum Beginn). Alles wird jeden Tag neu aus den
 * Gebetszeiten berechnet. „Ich bin wach“ beendet nur das laufende Gebet.
 */
object Wecker {
    val KINDS = listOf(Kind.FAJR, Kind.DHUHR, Kind.ASR, Kind.MAGHRIB, Kind.ISHA)

    const val ACTION_RING = "com.gebetszeiten.app.WECKER_RING"
    const val ACTION_SNOOZE = "com.gebetszeiten.app.WECKER_SNOOZE"
    const val CHANNEL = "wecker"
    const val RING_ID = 61
    const val WAIT_ID = 62

    /** Läutet gerade (null = still). Oberfläche und Dienst schauen beide hierauf. */
    var ringing by mutableStateOf<WeckRing?>(null)

    private fun endKind(k: Kind): Kind = when (k) {
        Kind.FAJR -> Kind.SUNRISE
        Kind.DHUHR -> Kind.ASR
        Kind.ASR -> Kind.MAGHRIB
        Kind.MAGHRIB -> Kind.ISHA
        else -> Kind.MIDNIGHT
    }

    fun startAt(ev: Ev, end: Ev, s: WeckStart): Long = when (s.base) {
        0 -> ev.at - s.min * 60_000L
        1 -> ev.at + s.min * 60_000L
        else -> maxOf(ev.at, end.at - s.min * 60_000L)
    }

    /** Alle Läut-Zeiten eines Gebets. Beginnt eine spätere Weckzeit, löst sie die frühere Reihe ab. */
    private fun times(ev: Ev, end: Ev): List<Long> {
        val step = Prefs.weckerStep(ev.kind).coerceAtLeast(1) * 60_000L
        val starts = Prefs.weckerStarts(ev.kind).map { startAt(ev, end, it) to (if (it.base == 0) ev.at else end.at) }
            .sortedBy { it.first }
        val out = java.util.TreeSet<Long>()
        starts.forEachIndexed { i, (from, limit) ->
            val stop = minOf(limit, starts.getOrNull(i + 1)?.first?.takeIf { it > from } ?: limit)
            var x = from
            while (x < stop) {
                out.add(x)
                x += step
            }
        }
        return out.toList()
    }

    private fun done(ev: Ev): Boolean = Math.abs(Prefs.weckerDone(ev.kind) - ev.at) < 6 * 3600_000L

    /** Läuten für ein Gebet, von gestern bis übermorgen (ohne die mit „Ich bin wach“ beendeten). */
    fun rings(kind: Kind, now: Long): List<WeckRing> {
        val evs = Times.around(now)
        return evs.filter { it.kind == kind && !done(it) }.flatMap { ev ->
            val end = evs.firstOrNull { it.kind == endKind(kind) && it.at > ev.at } ?: return@flatMap emptyList<WeckRing>()
            val ts = times(ev, end)
            ts.mapIndexed { i, x -> WeckRing(x, ev, end, ts.getOrNull(i + 1)) }
        }
    }

    private fun all(now: Long): List<WeckRing> =
        KINDS.filter { Prefs.weckerOn(it) }.flatMap { rings(it, now) }.sortedBy { it.at }

    /** Die nächste Läut-Reihe eines Gebets (nur Zeiten, die noch kommen). */
    fun upcoming(kind: Kind, now: Long): List<WeckRing> {
        val r = rings(kind, now).filter { it.at > now }
        val first = r.minByOrNull { it.at } ?: return emptyList()
        return r.filter { it.ev == first.ev }
    }

    /** Laufendes oder nächstes Gebet dieser Art mit seinem Ende (für die Anzeige der Uhrzeiten). */
    fun window(kind: Kind, now: Long): Pair<Ev, Ev>? {
        val evs = Times.around(now)
        return evs.filter { it.kind == kind }.mapNotNull { ev ->
            evs.firstOrNull { it.kind == endKind(kind) && it.at > ev.at }?.let { ev to it }
        }.firstOrNull { it.second.at > now && !done(it.first) }
    }

    /**
     * Gebet dieser Art, das man jetzt abhaken kann: ab seinem Beginn bis zum Ende des Tages
     * (Isha auch nach Mitternacht, bis Fajr beginnt). Vorher null.
     */
    fun running(kind: Kind, now: Long): Ev? {
        if (kind !in KINDS) return null
        val evs = Times.around(now)
        val ev = evs.lastOrNull { it.kind == kind && it.at <= now } ?: return null
        val fajr = evs.firstOrNull { it.kind == Kind.FAJR && it.at > ev.at }?.at ?: 0L
        return ev.takeIf { fajr > now }
    }

    fun isPrayed(ev: Ev): Boolean = Math.abs(Prefs.prayedOf(ev.kind) - ev.at) < 6 * 3600_000L

    /** „Gebetet“: der Wecker dieses Gebets läutet heute nicht mehr; [on] = false macht es rückgängig. */
    fun setPrayed(ctx: Context, ev: Ev, on: Boolean) {
        Prefs.prayedAt = if (on) ev.at else 0L
        Prefs.setPrayedOf(ev.kind, Prefs.prayedAt)
        if (on) {
            // läutet gerade ein anderes Gebet, bleibt es an
            if (ringing == null || ringing?.ev?.kind == ev.kind) awake(ctx, ev.kind, ev.at, false)
            else Prefs.setWeckerDone(ev.kind, ev.at)
        } else {
            Prefs.setWeckerDone(ev.kind, 0L)
            changed(ctx)
        }
    }

    fun dayLabel(at: Long, now: Long): String = when (Times.today(at)) {
        Times.today(now) -> t("today_title")
        Times.today(now).plusDays(1) -> t("tomorrow")
        else -> ""
    }

    fun startLabel(s: WeckStart): String =
        if (s.base == 1 && s.min == 0) t("wk_b1z") else t("wk_b${s.base}", s.min)

    /** Kurztext für Listen: „ab 06:18 · alle 10 Min“ oder „Aus“. */
    fun summary(kind: Kind, now: Long): String {
        if (!Prefs.weckerOn(kind)) return t("mode_off")
        val r = upcoming(kind, now).firstOrNull() ?: return t("wk_none")
        return t("wk_from", Fmt.time(r.at)) + " · " + t("wk_every", Prefs.weckerStep(kind))
    }

    /** Eingestellte Weckzeit in Worten: „50 Min vor Ende“, bei mehreren die früheste und „+1“. Leer, wenn aus. */
    fun startText(kind: Kind, now: Long): String {
        if (!Prefs.weckerOn(kind)) return ""
        val l = Prefs.weckerStarts(kind)
        val first = window(kind, now)?.let { (ev, end) -> l.minByOrNull { startAt(ev, end, it) } } ?: l.first()
        return startLabel(first) + (if (l.size > 1) " +${l.size - 1}" else "")
    }

    // ---------- Planen ----------

    private fun ringIntent(ctx: Context, code: Int, i: Intent) = PendingIntent.getBroadcast(
        ctx, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun setClock(ctx: Context, at: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, Notifs.openApp(ctx)), pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    /** Nächstes Läuten als echten Wecker stellen (läuft auch im Energiesparmodus pünktlich). */
    fun schedule(ctx: Context) {
        val now = System.currentTimeMillis()
        if (Prefs.weckerLast > now + 60_000L) Prefs.weckerLast = now
        // Gerade fällige, noch nicht geläutete Zeit nicht überspringen (zeitgleich mit der Live-Anzeige)
        val from = maxOf(Prefs.weckerLast, now - 90_000L)
        val list = all(now)
        val r = list.firstOrNull { it.at > from }
        // dieselben Zeiten auch für den Fall, dass das Handy neu startet und noch nicht entsperrt ist
        LockedWecker.save(ctx, list.filter { it.at > now })
        val pi = ringIntent(ctx, 20, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_RING).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
        if (r == null) ctx.getSystemService(AlarmManager::class.java)?.cancel(pi)
        else setClock(ctx, r.at, pi)
    }

    /** Nach dem Ändern der Einstellungen: nichts Vergangenes nachholen. */
    fun changed(ctx: Context) {
        Prefs.weckerLast = System.currentTimeMillis()
        ctx.getSystemService(NotificationManager::class.java)?.cancel(WAIT_ID)
        schedule(ctx)
    }

    /** Probe: läutet sofort und öffnet gleich den Weckbildschirm. */
    fun test(ctx: Context, kind: Kind) {
        val now = System.currentTimeMillis()
        val (ev, end) = window(kind, now) ?: return
        WeckerService.start(ctx, WeckRing(now, ev, end, now + Prefs.weckerStep(kind) * 60_000L, test = true))
        try { ctx.startActivity(Intent(ctx, WeckerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
    }

    // ---------- Läuten ----------

    fun onRing(ctx: Context) {
        val now = System.currentTimeMillis()
        val r = all(now).lastOrNull { it.at <= now + 2_000L && it.at > Prefs.weckerLast && (it.at > now - 5 * 60_000L || it.end.at > now) }
        if (r != null) {
            Prefs.weckerLast = r.at
            WeckerService.start(ctx, r)
        }
        schedule(ctx)
    }

    /** Handy war aus oder die App wurde gerade aktualisiert: ein verpasstes Läuten gleich nachholen. */
    fun catchUp(ctx: Context) {
        val now = System.currentTimeMillis()
        if (Prefs.weckerLast > 0L && ringing == null &&
            all(now).any { it.at <= now && it.at > Prefs.weckerLast && it.end.at > now }
        ) // als Wecker in 3 s: direkt nach dem Neustart darf Android den Ton-Dienst nicht starten lassen
            setClock(ctx, now + 3_000L, ringIntent(ctx, 23, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_RING).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)))
    }

    /** Läutet es gerade oder in den nächsten Minuten? Dann nichts installieren. */
    fun soon(): Boolean = ringing != null || System.currentTimeMillis().let { n -> all(n).any { it.at > n - 60_000L && it.at < n + 5 * 60_000L } }

    // ---------- Verlauf: wann hat er geläutet und wodurch wurde er still ----------

    data class LogRow(val at: Long, val kind: Kind, val how: String)

    fun log(): List<LogRow> = Prefs.weckerLog.split('\n').mapNotNull { l ->
        val p = l.split('|')
        val k = Kind.entries.firstOrNull { it.name == p.getOrNull(1) }
        val at = p[0].toLongOrNull()
        if (k == null || at == null || p.size < 3) null else LogRow(at, k, p[2])
    }

    private fun saveLog(l: List<LogRow>) {
        Prefs.weckerLog = l.take(8).joinToString("\n") { "${it.at}|${it.kind.name}|${it.how}" }
    }

    internal fun logStart(r: WeckRing) {
        if (!r.test) saveLog(listOf(LogRow(System.currentTimeMillis(), r.ev.kind, "ring")) + log())
    }

    private fun logEnd(how: String) {
        if (ringing?.test != false) return
        val l = log()
        if (l.firstOrNull()?.how == "ring") saveLog(listOf(l[0].copy(how = how)) + l.drop(1))
    }

    /** Still bis zum nächsten Schritt (Schlummern oder keine Reaktion). */
    fun snooze(ctx: Context, how: String = "snooze") {
        val r = ringing
        logEnd(how)
        stop(ctx)
        if (r == null || r.test || r.next == null) return
        val n = Notification.Builder(ctx, Notifs.CH_LIVE)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(0xFFF2A33A.toInt())
            .setContentTitle(t("wk") + " · " + r.ev.title)
            .setContentText(t("wk_again", Fmt.time(r.next)))
            .setContentIntent(Notifs.openApp(ctx))
            .setOnlyAlertOnce(true)
            .setTimeoutAfter((r.next - System.currentTimeMillis()).coerceAtLeast(1_000L))
            .addAction(Notification.Action.Builder(null, t("wk_awake"), waitScreen(ctx, r)).build())
            .build()
        ctx.getSystemService(NotificationManager::class.java)?.notify(WAIT_ID, n)
    }

    /** „Ich bin wach“: für dieses Gebet ist Schluss, der nächste Tag bleibt gestellt. */
    fun awake(ctx: Context, kind: Kind?, at: Long, test: Boolean) {
        if (kind != null && !test) Prefs.setWeckerDone(kind, at)
        logEnd(if (kind != null && Math.abs(Prefs.prayedOf(kind) - at) < 1000L) "prayed" else "awake")
        stop(ctx)
        ctx.getSystemService(NotificationManager::class.java)?.cancel(WAIT_ID)
        schedule(ctx)
    }

    private fun stop(ctx: Context) {
        ringing = null
        ctx.stopService(Intent(ctx, WeckerService::class.java))
        ctx.getSystemService(NotificationManager::class.java)?.cancel(RING_ID)
    }

    fun snoozeIntent(ctx: Context): PendingIntent =
        ringIntent(ctx, 22, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_SNOOZE))

    /** Weckbildschirm zwischen zwei Läut-Zeiten: „Ich bin wach“ geht auch hier nur mit Gedrückthalten. */
    private fun waitScreen(ctx: Context, r: WeckRing): PendingIntent = PendingIntent.getActivity(
        ctx, 25,
        Intent(ctx, WeckerActivity::class.java).setAction("wait").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("kind", r.ev.kind.name).putExtra("at", r.ev.at),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** Töne zur Auswahl: Adhan (falls gewählt), Wecker-Ton des Handys, eingebaute Töne. */
    fun tones(): List<String> =
        listOfNotNull(if (Prefs.adhanUri != null || Prefs.fajrAdhanUri != null) "adhan" else null, "alarm") +
            Notifs.TONES.filter { it != "system" }

    fun toneLabel(id: String): String = when (id) {
        "adhan" -> t("mode_adhan")
        "alarm" -> t("wk_phone_tone")
        else -> t("tone_$id")
    }

    fun toneUri(ctx: Context, kind: Kind, id: String = Prefs.weckerTone(kind)): Uri? = when (id) {
        "adhan" -> (if (kind == Kind.FAJR) Prefs.fajrAdhanUri ?: Prefs.adhanUri else Prefs.adhanUri ?: Prefs.fajrAdhanUri)?.let { Uri.parse(it) }
        "alarm" -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        else -> Notifs.toneUri(ctx, id)
    }

    fun canFullScreen(ctx: Context): Boolean = Build.VERSION.SDK_INT < 34 ||
        ctx.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
}

/** Spielt den Weckton in Schleife (auch bei lautlos), vibriert und öffnet den Weckbildschirm. */
class WeckerService : Service() {
    companion object {
        private var wake: PowerManager.WakeLock? = null

        fun start(ctx: Context, r: WeckRing) {
            Wecker.ringing = r
            try {
                wake?.let { if (it.isHeld) it.release() }
                wake = ctx.applicationContext.getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hadaf:wecker")
                    ?.apply { setReferenceCounted(false); acquire(6 * 60_000L) }
            } catch (e: Exception) {
            }
            try {
                ctx.startForegroundService(Intent(ctx, WeckerService::class.java))
            } catch (e: Exception) {
                // Dienst nicht erlaubt: wenigstens den Weckbildschirm zeigen
                try {
                    ctx.getSystemService(NotificationManager::class.java)?.notify(Wecker.RING_ID, notification(ctx, r))
                } catch (e2: Exception) {
                }
            }
        }

        fun notification(ctx: Context, r: WeckRing): Notification {
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(Wecker.CHANNEL, t("wk"), NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
            val open = PendingIntent.getActivity(
                ctx, 24,
                Intent(ctx, WeckerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val b = Notification.Builder(ctx, Wecker.CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(0xFFF2A33A.toInt())
                .setContentTitle(t("wk") + " · " + r.ev.title)
                .setContentText(r.end.title + " " + Fmt.time(r.end.at))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(open)
                .setFullScreenIntent(open, true)
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            if (r.next != null) b.addAction(Notification.Action.Builder(null, t("wk_snooze"), Wecker.snoozeIntent(ctx)).build())
            // öffnet nur den Weckbildschirm: beenden geht erst dort auf dem Weckbildschirm mit Gedrückthalten
            b.addAction(Notification.Action.Builder(null, t("wk_awake"), open).build())
            // Probe: der Weckbildschirm ist schon offen, kein Banner darüber
            if (r.test) b.setGroup("wecker_test").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            return b.build()
        }
    }

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())
    // Geht der Bildschirm aus (von selbst, in der Tasche, Ein-/Aus-Taste), läutet er weiter
    private val timeout = Runnable { Wecker.snooze(this, "none") }
    private var volume: AlarmVolume? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        val r = Wecker.ringing
        if (r == null) {
            // inzwischen schon ausgeschaltet – Android verlangt trotzdem kurz eine Mitteilung
            try {
                foreground(Notification.Builder(this, Notifs.CH_LIVE).setSmallIcon(R.drawable.ic_notif).setContentTitle(t("wk")).build())
            } catch (e: Exception) {
            }
            stopSelf()
            return START_NOT_STICKY
        }
        Wecker.logStart(r)
        getSystemService(NotificationManager::class.java)?.cancel(Wecker.WAIT_ID)
        try {
            foreground(notification(this, r))
        } catch (e: Exception) {
        }
        // nicht gleichzeitig mit dem Adhan-Dienst spielen
        // (kurz warten: startet er in derselben Sekunde, darf er nicht vor seiner Mitteilung beendet werden)
        handler.postDelayed({ try { stopService(Intent(this, AdhanService::class.java)) } catch (e: Exception) { } }, 1_500L)
        // Gesperrt und „Über anderen Apps“ erlaubt: Weckbildschirm zusätzlich direkt öffnen (z. B. über der dunklen Seite)
        try {
            val locked = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
            if (locked && android.provider.Settings.canDrawOverlays(this)) startActivity(
                Intent(this, WeckerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            )
        } catch (e: Exception) {
        }
        // liegt die dunkle Seite offen, macht sie dem Weckbildschirm Platz
        AodActivity.toWecker()
        volume?.restore()
        volume = AlarmVolume(this, Prefs.weckerVolFor(r.ev.kind)).also { it.hold() }
        play(r.ev.kind)
        vibrator?.cancel()
        if (Prefs.weckerVib(r.ev.kind)) vibrate()
        val longest = if (Prefs.weckerTone(r.ev.kind) == "adhan") 5 * 60_000L else 3 * 60_000L
        val ms = minOf(longest, (Prefs.weckerStep(r.ev.kind) * 60_000L - 15_000L).coerceAtLeast(30_000L))
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, ms)
        return START_NOT_STICKY
    }

    private fun foreground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(Wecker.RING_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(Wecker.RING_ID, n)
    }

    private fun play(kind: Kind, onlyGong: Boolean = false) {
        player?.release()
        player = null
        // gewählter Ton; lässt er sich nicht öffnen (Datei gelöscht), der eingebaute Gong
        for (uri in listOfNotNull(if (onlyGong) null else Wecker.toneUri(this, kind), Notifs.toneUri(this, "ton_gong"))) {
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                mp.setDataSource(this, uri)
                mp.isLooping = true
                volume?.let { mp.setVolume(it.gain, it.gain) }
                // bricht der Ton mitten im Läuten ab: mit dem Gong weiter
                mp.setOnErrorListener { _, _, _ -> if (!onlyGong) play(kind, true); true }
                mp.prepare()
                mp.start()
                player = mp
                return
            } catch (e: Exception) {
                mp.release()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        try {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            vibrator = v
            v.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 700, 500), 0),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
        } catch (e: Exception) {
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        vibrator?.cancel()
        volume?.restore()
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        super.onDestroy()
    }
}
