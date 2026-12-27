package com.gebetszeiten.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle

object Notifs {
    const val CH_PRAYER = "gebet_ton"
    const val CH_QUIET = "gebet_leise"
    const val CH_REMIND = "erinnerung"
    const val CH_LIVE = "live"
    const val CH_BIG = "live_big"
    const val ACTION_DONE = "com.gebetszeiten.app.DONE"
    const val LIVE_ID = 50
    /** Zweite Mitteilung mit großer Zeit, wenn entsperrt (die erste bleibt Live-Mitteilung für die Pille oben) */
    const val BIG_ID = 51
    const val ADHAN_ID = 60

    private const val ACCENT = 0xFF0B6E5F.toInt()

    fun prayerId(k: Kind) = 100 + k.ordinal
    fun remindId(k: Kind) = 200 + k.ordinal

    /** Eingebaute Töne (res/raw). „system“ = Standard-Ton des Handys. */
    val TONES = listOf("system", "ton_gong", "ton_glocke", "ton_harfe", "ton_tropfen", "ton_morgen", "ton_kristall")

    fun toneUri(ctx: Context, id: String): android.net.Uri =
        if (id == "system") RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        else android.net.Uri.parse("android.resource://${ctx.packageName}/raw/$id")

    /** Kanal je Ton (Android erlaubt keinen Tonwechsel an einem bestehenden Kanal). */
    fun prayerChannel(): String = if (Prefs.tone == "system") CH_PRAYER else CH_PRAYER + "_" + Prefs.tone

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // alte Ton-Kanäle eines anderen Tons entfernen
        nm.notificationChannels.filter { it.id.startsWith(CH_PRAYER + "_") && it.id != prayerChannel() }
            .forEach { nm.deleteNotificationChannel(it.id) }
        val prayer = NotificationChannel(prayerChannel(), t("ch_prayer"), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                toneUri(ctx, Prefs.tone),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
            )
            enableLights(true)
            lightColor = Color.GREEN
        }
        val quiet = NotificationChannel(CH_QUIET, t("ch_quiet"), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
        }
        val remind = NotificationChannel(CH_REMIND, t("ch_remind"), NotificationManager.IMPORTANCE_DEFAULT).apply {
        }
        val live = NotificationChannel(CH_LIVE, t("ch_live"), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannels(listOf(prayer, quiet, remind, live))
    }

    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun donePi(ctx: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, 1000 + id,
        Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_DONE).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun prayerTitle(ev: Ev) = "${ev.title} · ${Fmt.time(ev.at)}"

    fun prayerText(ev: Ev): String = when (ev.kind) {
        Kind.SUNRISE -> t("n_sunrise")
        Kind.LAST_THIRD -> t("n_third")
        Kind.MIDNIGHT -> t("n_midnight")
        else -> t("n_time_for", ev.title)
    }

    fun buildPrayer(ctx: Context, ev: Ev, channel: String): Notification {
        val id = prayerId(ev.kind)
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(ACCENT)
            .setContentTitle(prayerTitle(ev))
            .setContentText(prayerText(ev))
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(ev.at)
            .setShowWhen(true)
        plain(
            ctx, b, Card(
                ev.title, prayerText(ev), clock = Fmt.time(ev.at), subInBig = true,
                buttons = if (ev.kind.prayer) listOf(prayedLabel() to donePi(ctx, id)) else emptyList()
            )
        )
        return b.build()
    }

    /** Zur Gebetszeit: Adhan (wenn gewählt und Datei vorhanden) oder Mitteilung mit Ton. */
    fun prayerAlert(ctx: Context, ev: Ev) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(remindId(ev.kind))
        val mode = Prefs.mode(ev.kind)
        val uri = if (ev.kind == Kind.FAJR) (Prefs.fajrAdhanUri ?: Prefs.adhanUri) else Prefs.adhanUri
        if (mode == 2 && uri != null && ev.kind.prayer) {
            if (AdhanService.start(ctx, uri, ev)) return
        }
        nm.notify(prayerId(ev.kind), buildPrayer(ctx, ev, prayerChannel()))
    }

    const val ACTION_MOSQUE = "com.gebetszeiten.app.MOSQUE_REMIND"

    fun mosqueReminder(ctx: Context, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val n = Notification.Builder(ctx, CH_REMIND)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(ACCENT)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
        nm.notify(90, n)
    }

    fun reminder(ctx: Context, ev: Ev) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val min = ((ev.at - System.currentTimeMillis() + 30_000L) / 60_000L).coerceAtLeast(1)
        val n = Notification.Builder(ctx, CH_REMIND)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(ACCENT)
            .setContentTitle(t("n_in_min", ev.title, min))
            .setContentText(t("n_begins", ev.title, Fmt.time(ev.at)))
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .setTimeoutAfter((ev.at - System.currentTimeMillis()).coerceAtLeast(60_000L))
            .also { plain(ctx, it, Card(ev.title, t("at_time", Fmt.time(ev.at)), until = ev.at, subInBig = true)) }
            .build()
        nm.notify(remindId(ev.kind), n)
    }

    /**
     * Laufender Countdown. Auf Android 16+ wird zusätzlich die Hervorhebung als
     * „Live-Update“ angefragt (Statusleisten-Chip, oben auf dem Sperrbildschirm).
     */
    /**
     * Ab Android 16: ProgressStyle (Balken auch eingeklappt / auf dem Sperrbildschirm)
     * + kurzer Text für den Statusleisten-Chip. Ältere Versionen: normaler Balken.
     */
    fun applyLiveStyle(b: Notification.Builder, pct: Int, chip: String, color: Int = 0xFF4FD6BC.toInt()) {
        val p = pct.coerceIn(0, 100)
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                val psCls = Class.forName("android.app.Notification\$ProgressStyle")
                val ps = psCls.getConstructor().newInstance()
                try {
                    val segCls = Class.forName("android.app.Notification\$ProgressStyle\$Segment")
                    val seg = segCls.getConstructor(Int::class.javaPrimitiveType).newInstance(100)
                    try {
                        segCls.getMethod("setColor", Int::class.javaPrimitiveType).invoke(seg, color)
                    } catch (e: Throwable) {
                    }
                    psCls.getMethod("setProgressSegments", java.util.List::class.java).invoke(ps, listOf(seg))
                } catch (e: Throwable) {
                }
                psCls.getMethod("setProgress", Int::class.javaPrimitiveType).invoke(ps, p)
                b.setStyle(ps as Notification.Style)
                try {
                    Notification.Builder::class.java.methods
                        .firstOrNull { it.name == "setShortCriticalText" }
                        ?.invoke(b, fitChip(chip))
                } catch (e: Throwable) {
                }
                return
            } catch (e: Throwable) {
            }
        }
        b.setProgress(100, p, false)
    }

    /** Kurzer Text für den Chip in der Statusleiste, z. B. „Mit. 2:32“ oder „Asr 18m“. */
    fun chipText(ev: Ev, msLeft: Long): String {
        val name = when (ev.kind) {
            Kind.MIDNIGHT, Kind.LAST_THIRD, Kind.MAGHRIB, Kind.SUNRISE -> t("c_${ev.kind.name}")
            Kind.DHUHR -> if (ev.isJumuah) t("c_JUMUAH") else t("c_DHUHR")
            else -> ev.kind.short
        }
        if (Prefs.chipMode == 1) return "$name ${Fmt.time(ev.at)}"
        val mins = ((msLeft + 59_999L) / 60_000L).coerceAtLeast(0)
        val t = if (mins >= 60) "${mins / 60}:${"%02d".format(mins % 60)}" else "${mins}m"
        return "$name $t"
    }

    // ---------- Live-Mitteilung (Android 16 ProgressStyle: Abschnitte, Punkte, wanderndes Symbol) ----------

    class Seg(val len: Int, val color: Int)
    class Pt(val pos: Int, val color: Int)

    /**
     * Balken mit farbigen Abschnitten, Punkten, wanderndem Symbol und Symbolen links/rechts (ab Android 16).
     * Ältere Versionen: normaler Balken.
     */
    fun applyRich(
        b: Notification.Builder, segs: List<Seg>, pts: List<Pt>, progress: Int,
        tracker: android.graphics.drawable.Icon?, start: android.graphics.drawable.Icon?, end: android.graphics.drawable.Icon?, chip: String
    ) {
        val clean = segs.filter { it.len > 0 }.ifEmpty { listOf(Seg(100, ACCENT)) }
        val total = clean.sumOf { it.len }
        val p = progress.coerceIn(0, total)
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                val psCls = Class.forName("android.app.Notification\$ProgressStyle")
                val ps = psCls.getConstructor().newInstance()
                val segCls = Class.forName("android.app.Notification\$ProgressStyle\$Segment")
                val segList = clean.map { sg ->
                    segCls.getConstructor(Int::class.javaPrimitiveType).newInstance(sg.len).also {
                        try { segCls.getMethod("setColor", Int::class.javaPrimitiveType).invoke(it, sg.color) } catch (e: Throwable) { }
                    }
                }
                psCls.getMethod("setProgressSegments", java.util.List::class.java).invoke(ps, segList)
                try {
                    val ptCls = Class.forName("android.app.Notification\$ProgressStyle\$Point")
                    val ptList = pts.filter { it.pos in 1 until total }.map { pt ->
                        ptCls.getConstructor(Int::class.javaPrimitiveType).newInstance(pt.pos).also {
                            try { ptCls.getMethod("setColor", Int::class.javaPrimitiveType).invoke(it, pt.color) } catch (e: Throwable) { }
                        }
                    }
                    if (ptList.isNotEmpty()) psCls.getMethod("setProgressPoints", java.util.List::class.java).invoke(ps, ptList)
                } catch (e: Throwable) {
                }
                val iconCls = android.graphics.drawable.Icon::class.java
                fun icon(name: String, i: android.graphics.drawable.Icon?) {
                    if (i == null) return
                    try { psCls.getMethod(name, iconCls).invoke(ps, i) } catch (e: Throwable) { }
                }
                icon("setProgressTrackerIcon", tracker)
                icon("setProgressStartIcon", start)
                icon("setProgressEndIcon", end)
                psCls.getMethod("setProgress", Int::class.javaPrimitiveType).invoke(ps, p)
                b.setStyle(ps as Notification.Style)
                try {
                    Notification.Builder::class.java.methods.firstOrNull { it.name == "setShortCriticalText" }?.invoke(b, fitChip(chip))
                } catch (e: Throwable) {
                }
                return
            } catch (e: Throwable) {
            }
        }
        b.setProgress(total, p, false)
    }

    /** Kleine runde Symbole für den Balken (Buchstabe oder Zeichen). */
    object Ic {
        private const val S = 96
        private fun path(d: String) = androidx.core.graphics.PathParser.createPathFromPathData(d)
        private fun canvas(bg: Int, ring: Int? = null): Pair<android.graphics.Bitmap, android.graphics.Canvas> {
            val bm = android.graphics.Bitmap.createBitmap(S, S, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bm)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            p.color = bg
            c.drawCircle(S / 2f, S / 2f, S / 2f - 1f, p)
            return bm to c
        }
        fun letter(ch: String, bg: Int, fg: Int): android.graphics.drawable.Icon {
            val (bm, c) = canvas(bg)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = fg; textSize = S * 0.5f; textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false)
            }
            val y = S / 2f - (p.descent() + p.ascent()) / 2f
            c.drawText(ch.take(1).uppercase(), S / 2f, y, p)
            return android.graphics.drawable.Icon.createWithBitmap(bm)
        }
        fun glyph(kind: String, bg: Int, fg: Int): android.graphics.drawable.Icon {
            val (bm, c) = canvas(bg)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = fg }
            c.save()
            val k = S * 0.62f / 24f
            c.translate(S / 2f - 12f * k, S / 2f - 12f * k)
            c.scale(k, k)
            when (kind) {
                "mosque" -> c.drawPath(path("M12 4c-2.6 2-5 3.6-5 6.5V19h10v-8.5C17 7.6 14.6 6 12 4z"), p)
                "moon" -> c.drawPath(path("M15.5 3.2a8.5 8.5 0 1 0 5.3 15.1A7 7 0 0 1 15.5 3.2z"), p)
                "car" -> c.drawPath(path("M5 11l1.5-4.5A2 2 0 0 1 8.4 5h7.2a2 2 0 0 1 1.9 1.5L19 11v6a1 1 0 0 1-1 1h-1a1 1 0 0 1-1-1v-1H8v1a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1zm2.2-.5h9.6l-1-3.2H8.2zM7.5 13a1.2 1.2 0 1 0 0 2.4 1.2 1.2 0 0 0 0-2.4zm9 0a1.2 1.2 0 1 0 0 2.4 1.2 1.2 0 0 0 0-2.4z"), p)
                "sun" -> {
                    c.drawCircle(12f, 12f, 5f, p)
                    p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 2f; p.strokeCap = android.graphics.Paint.Cap.ROUND
                    c.drawPath(path("M12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"), p)
                }
            }
            c.restore()
            return android.graphics.drawable.Icon.createWithBitmap(bm)
        }
    }

    /**
     * Großes rundes Symbol links in der Mitteilung: der Countdown selbst mit Ring (wie im Entwurf B).
     * So steht die Zeit auch auf dem Always-on-Display so groß wie Android es erlaubt.
     */
    fun countdownIcon(name: String, msLeft: Long, prog: Float, ring: Int): android.graphics.drawable.Icon {
        val s = 192
        val bm = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bm)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.RadialGradient(s / 2f, s * 0.35f, s * 0.6f, 0xFF2B3A7A.toInt(), 0xFF141A3D.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.shader = null
        p.style = android.graphics.Paint.Style.STROKE
        p.strokeWidth = s * 0.07f
        p.strokeCap = android.graphics.Paint.Cap.ROUND
        val inset = s * 0.06f
        val r = android.graphics.RectF(inset, inset, s - inset, s - inset)
        p.color = 0x33FFFFFF
        c.drawArc(r, 0f, 360f, false, p)
        p.color = ring
        c.drawArc(r, -90f, 360f * prog.coerceIn(0.02f, 1f), false, p)
        p.style = android.graphics.Paint.Style.FILL
        val mins = ((msLeft + 59_999L) / 60_000L).coerceAtLeast(0)
        val big = if (mins >= 60) "${mins / 60}:${"%02d".format(mins % 60)}" else "$mins"
        val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt(); textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false)
            textSize = s * (if (big.length >= 4) 0.34f else 0.44f)
        }
        val sp = android.graphics.Paint(tp).apply {
            textSize = s * 0.13f; color = 0xFFA9E9DA.toInt(); letterSpacing = 0.08f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false)
        }
        val top = name.uppercase().take(7)
        val total = sp.textSize + s * 0.02f + tp.textSize * 0.74f
        var y = s / 2f - total / 2f
        c.drawText(top, s / 2f, y + sp.textSize * 0.8f, sp)
        y += sp.textSize + s * 0.02f
        c.drawText(big, s / 2f, y + tp.textSize * 0.74f, tp)
        if (mins < 60) {
            val mp = android.graphics.Paint(sp).apply { textSize = s * 0.1f; color = 0xCCFFFFFF.toInt() }
            c.drawText("MIN", s / 2f, y + tp.textSize * 0.74f + s * 0.12f, mp)
        }
        return android.graphics.drawable.Icon.createWithBitmap(bm)
    }

    /** Farbe je Gebet (für die Buchstaben links/rechts am Balken). */
    fun kindColor(k: Kind): Int = when (k) {
        Kind.FAJR -> 0xFF4A63B8.toInt()
        Kind.SUNRISE -> 0xFFE0A11B.toInt()
        Kind.DHUHR -> 0xFF6FA2E6.toInt()
        Kind.ASR -> 0xFFE3B56C.toInt()
        Kind.MAGHRIB -> 0xFFE8875E.toInt()
        Kind.ISHA -> 0xFF4B3F86.toInt()
        else -> 0xFF3A3F86.toInt()
    }

    fun letterFor(ev: Ev): android.graphics.drawable.Icon {
        val bg = kindColor(ev.kind)
        val fg = if (ev.kind == Kind.ASR || ev.kind == Kind.SUNRISE) 0xFF3B2310.toInt() else 0xFFFFFFFF.toInt()
        return Ic.letter(WidgetPainter.short(ev), bg, fg)
    }

    const val ACTION_PRAYED = "com.gebetszeiten.app.PRAYED"

    /** Knopf „Gebetet ✓“: hakt das laufende Gebet ab (bis zum nächsten Gebet). */
    fun prayedAction(ctx: Context, at: Long): Notification.Action =
        Notification.Action.Builder(null, t("n_prayed_check"), prayedPi(ctx, at)).build()

    fun prayedPi(ctx: Context, at: Long): PendingIntent = PendingIntent.getBroadcast(
        ctx, 1300, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_PRAYED).putExtra("at", at),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** „✓  Gebetet“ für den runden Knopf */
    fun prayedLabel(): String = "✓  " + t("n_prayed").replace("✓", "").trim()

    // ---------- Eigenes Aussehen der Mitteilungen (Entwurf A „Klar“) ----------

    /**
     * Inhalt einer Mitteilung im Hadaf-Aussehen. [until] = laufender Countdown bis dahin, sonst steht rechts [clock].
     * [from] > 0: Balken von dort bis [until] mit [left] und [right] darunter.
     */
    class Card(
        val name: String, val sub: String, val until: Long = 0L, val clock: String = "", val from: Long = 0L,
        val color: Int = ACCENT, val left: String = "", val right: String = "",
        val buttons: List<Pair<String, PendingIntent>> = emptyList(), val subInBig: Boolean = false
    )

    private fun fill(ctx: Context, c: Card, big: Boolean, timeSp: Float): android.widget.RemoteViews {
        val now = System.currentTimeMillis()
        val show = android.view.View.VISIBLE
        val gone = android.view.View.GONE
        val rv = android.widget.RemoteViews(ctx.packageName, if (big) R.layout.notif_a_big else R.layout.notif_a_small)
        rv.setTextViewText(R.id.a_name, c.name)
        rv.setTextViewText(R.id.a_sub, c.sub)
        rv.setViewVisibility(R.id.a_sub, if (c.sub.isNotEmpty() && (!big || c.subInBig)) show else gone)
        if (c.until > 0L) {
            // zählt von selbst jede Sekunde herunter
            rv.setChronometer(R.id.a_time, android.os.SystemClock.elapsedRealtime() + (c.until - now), null, true)
            rv.setChronometerCountDown(R.id.a_time, true)
        }
        rv.setViewVisibility(R.id.a_time, if (c.until > 0L) show else gone)
        rv.setTextViewText(R.id.a_clock, c.clock)
        rv.setViewVisibility(R.id.a_clock, if (c.until <= 0L && c.clock.isNotEmpty()) show else gone)
        rv.setTextViewTextSize(R.id.a_time, android.util.TypedValue.COMPLEX_UNIT_SP, timeSp)
        rv.setTextViewTextSize(R.id.a_clock, android.util.TypedValue.COMPLEX_UNIT_SP, timeSp)
        if (!big) return rv
        val bar = c.from > 0L && c.until > c.from
        rv.setViewVisibility(R.id.a_track, if (bar) show else gone)
        if (bar) {
            rv.setProgressBar(R.id.a_bar, 1000, ((now - c.from) * 1000 / (c.until - c.from)).toInt().coerceIn(20, 1000), false)
            if (Build.VERSION.SDK_INT >= 31) rv.setColorStateList(R.id.a_bar, "setProgressTintList", android.content.res.ColorStateList.valueOf(c.color))
            rv.setTextViewText(R.id.a_left, c.left)
            rv.setTextViewText(R.id.a_right, c.right)
        }
        rv.setViewVisibility(R.id.a_btns, if (c.buttons.isEmpty()) gone else show)
        listOf(R.id.a_b1, R.id.a_b2).forEachIndexed { i, id ->
            val x = c.buttons.getOrNull(i)
            rv.setViewVisibility(id, if (x == null) gone else show)
            if (x != null) {
                rv.setTextViewText(id, x.first)
                rv.setOnClickPendingIntent(id, x.second)
            }
        }
        return rv
    }

    private fun dress(ctx: Context, b: Notification.Builder, c: Card, smallSp: Float) {
        b.setStyle(Notification.DecoratedCustomViewStyle())
        b.setCustomContentView(fill(ctx, c, false, smallSp))
        b.setCustomBigContentView(fill(ctx, c, true, 42f))
        b.setCustomHeadsUpContentView(fill(ctx, c, false, smallSp))
        // Zeit und Knöpfe stehen schon im eigenen Aussehen
        b.setUsesChronometer(false).setShowWhen(false)
        b.setActions()
    }

    /** Einmalige Mitteilung (Gebetszeit, Erinnerung, Adhan). */
    fun plain(ctx: Context, b: Notification.Builder, c: Card) = dress(ctx, b, c, 27f)

    /**
     * Laufende Mitteilung. Mit der Pille in der Statusleiste erlaubt Android kein eigenes Aussehen –
     * dann gilt es nur am Sperrbildschirm (große Zeit) und sonst die Android-Darstellung.
     */
    fun card(ctx: Context, b: Notification.Builder, c: Card) {
        bigOff(ctx)
        val on = try { ctx.getSystemService(android.os.PowerManager::class.java)?.isInteractive != false } catch (e: Exception) { true }
        val locked = try { ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != false } catch (e: Exception) { true }
        val bigLock = Prefs.bigNotif && locked
        if (Prefs.pillStyle == 0 && !(bigLock && on)) return
        dress(ctx, b, c, if (bigLock) 38f else 27f)
        b.addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", false) })
    }

    /** Ramadan heute? Liefert den Fastentag (1–30) oder null. */
    fun ramadanDay(now: Long): Int? = Hijri.dayMonth(now)?.let { (d, m) -> if (m == 9) d else null }

    /**
     * Baut die Live-Mitteilung.
     * Normal („Nur das Jetzt“): Balken vom laufenden bis zum nächsten Gebet, links/rechts deren Buchstaben,
     * die Moschee wandert mit; Knopf „Gebetet ✓“. Im Ramadan vor Maghrib: Fasten-Countdown bis Iftar.
     */
    fun buildLive(ctx: Context, ev: Ev, prevAt: Long? = null): Notification {
        val now = System.currentTimeMillis()
        val chn = WidgetPainter.chain(now)
        val cur = chn.ch.lastOrNull { it.at <= now && it.at < ev.at }
        val after = chn.ch.firstOrNull { it.at > ev.at }
        val start = cur?.at ?: prevAt ?: (ev.at - Prefs.liveMin * 60_000L)
        val extras = Bundle().apply { putBoolean("android.requestPromotedOngoing", true) }
        val night = ev.kind == Kind.MIDNIGHT || ev.kind == Kind.LAST_THIRD || (ev.kind == Kind.FAJR && cur?.kind != Kind.SUNRISE)
        val rDay = ramadanDay(now)
        val fajrToday = chn.ch.lastOrNull { it.kind == Kind.FAJR && it.at <= now }
        val iftar = rDay != null && ev.kind == Kind.MAGHRIB && fajrToday != null
        val b = Notification.Builder(ctx, CH_LIVE)
            .setSmallIcon(R.drawable.ic_live_dot)
            .setContentIntent(openApp(ctx))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(ev.at)
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setTimeoutAfter((ev.at - now + 60_000L).coerceAtLeast(60_000L))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addExtras(extras)
        if (iftar) {
            // Ramadan: von Suhur (Fajr) bis Iftar (Maghrib), Dhuhr und Asr als Punkte
            val f0 = fajrToday!!.at
            val mins = ((ev.at - f0) / 60_000L).toInt().coerceAtLeast(1)
            val pts = chn.ch.filter { (it.kind == Kind.DHUHR || it.kind == Kind.ASR) && it.at in (f0 + 1)..(ev.at - 1) }
                .map { Pt(((it.at - f0) / 60_000L).toInt(), 0xFFFFFFFF.toInt()) }
            b.setColor(0xFFE8875E.toInt())
                .setContentTitle(t("w_x_in", t("c_IFTAR")) + " " + WidgetPainter.cd(ev.at - now))
                .setContentText(t("at_time", Fmt.time(ev.at)) + " · " + t("n_fast_day", rDay!!) + " · " + t("n_suhur_was", Fmt.time(f0)))
            applyRich(
                b, listOf(Seg(mins, 0xFFFFB38A.toInt())), pts, ((now - f0) / 60_000L).toInt(),
                null, null, null,
                t("c_IFTAR") + " " + chipTime(ev.at - now)
            )
            textIcon(ctx, b, t("c_IFTAR") + " " + chipTime(ev.at - now))
            card(
                ctx, b, Card(
                    t("c_IFTAR"), t("at_time", Fmt.time(ev.at)) + " · " + t("n_fast_day", rDay), until = ev.at, from = f0, color = 0xFFFFB38A.toInt(),
                    left = t("n_suhur_was", Fmt.time(f0)), right = t("c_IFTAR") + " " + Fmt.time(ev.at)
                )
            )
            return b.build()
        }
        val col = if (night) 0xFF8F8BF0.toInt() else if (ev.kind == Kind.SUNRISE) 0xFFFFC94D.toInt() else 0xFF4FD6BC.toInt()
        val prayed = cur != null && Prefs.prayedAt == cur.at
        val curTxt = cur?.let {
            if (prayed) t("n_prayed_done", it.title) else t("w_since_at", it.title, Fmt.time(it.at))
        }
        val thenTxt = after?.let { t("n_then", it.title, Fmt.time(it.at)) }
        // Groß und auf einen Blick (auch auf dem Always-on-Display): „Fajr in 2:02“, darunter die Uhrzeit
        b.setColor(col)
            .setContentTitle(t("w_x_in", ev.title) + " " + WidgetPainter.cd(ev.at - now))
            .setContentText(listOfNotNull(t("at_time", Fmt.time(ev.at)), curTxt, thenTxt).joinToString(" · "))
        val mins = ((ev.at - start) / 60_000L).toInt().coerceAtLeast(1)
        applyRich(
            b, listOf(Seg(mins, col)), emptyList(), ((now - start) / 60_000L).toInt(),
            null, null, null,
            chipText(ev, ev.at - now)
        )
        if (cur != null && cur.kind.prayer && !prayed) b.addAction(prayedAction(ctx, cur.at))
        textIcon(ctx, b, chipText(ev, ev.at - now))
        card(
            ctx, b, Card(
                ev.title, t("at_time", Fmt.time(ev.at)), until = ev.at, from = start, color = col,
                left = cur?.let { if (prayed) t("n_prayed_done", it.title) else it.title + " " + Fmt.time(it.at) } ?: "",
                right = ev.title + " " + Fmt.time(ev.at),
                buttons = if (cur != null && cur.kind.prayer && !prayed) listOf(prayedLabel() to prayedPi(ctx, cur.at)) else emptyList()
            )
        )
        return b.build()
    }

    /** „Asr in 1:39“ – die Zeit groß und fett (Std:Min). */
    fun bigTitle(label: String, msLeft: Long): CharSequence {
        val mins = ((msLeft + 59_999L) / 60_000L).coerceAtLeast(0)
        val time = if (mins >= 60) "${mins / 60}:${"%02d".format(mins % 60)}" else "$mins Min"
        val sb = android.text.SpannableStringBuilder(label).append("  ")
        val st = sb.length
        sb.append(time)
        sb.setSpan(android.text.style.RelativeSizeSpan(2.2f), st, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    /** Kurzer Text für den Chip in der Statusleiste (Android 16). */
    /** (darf Hadaf Live-Updates zeigen?, wird die laufende Mitteilung gerade als Live-Update gezeigt?) */
    fun pillState(ctx: Context): Pair<Boolean?, Boolean?> {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return null to null
        val allowed = try {
            NotificationManager::class.java.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean
        } catch (e: Throwable) { null }
        val shown = try {
            val n = nm.activeNotifications.firstOrNull { it.id == LIVE_ID }?.notification
            if (n == null) null else (n.flags and 0x00040000) != 0  // FLAG_PROMOTED_ONGOING
        } catch (e: Throwable) { null }
        return allowed to shown
    }

    fun openPillSettings(ctx: Context) {
        val pk = ctx.packageName
        val tries = listOf(
            Intent("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS").putExtra("android.provider.extra.APP_PACKAGE", pk),
            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, pk)
        )
        for (i in tries) {
            try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (e: Exception) { }
        }
    }

    fun bigOff(ctx: Context) {
        try { ctx.getSystemService(NotificationManager::class.java)?.cancel(BIG_ID) } catch (e: Exception) { }
    }

    /** Symbol in der Pille: Anfangsbuchstabe des Gebets (F, S, D, A, M, I), weiß auf durchsichtig. */
    fun pillIcon(b: Notification.Builder, ch: String) {
        if (Build.VERSION.SDK_INT < 36) return
        try {
            val s = 96
            val bm = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bm)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt(); textSize = s * 0.86f; textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 800, false)
            }
            val y = s / 2f - (p.descent() + p.ascent()) / 2f
            c.drawText(ch.take(1).uppercase(), s / 2f, y, p)
            b.setSmallIcon(android.graphics.drawable.Icon.createWithBitmap(bm))
        } catch (e: Throwable) {
        }
    }

    /**
     * Android zeigt in der Pille höchstens ca. 7 Zeichen – ist der Text länger, kommt nur der Punkt
     * (am Handy getestet: „P6 4:10“ geht, „Dhuhr 4:10“ nicht). Darum den Namen passend kürzen:
     * „Asr 12m“, „Dh 4:10“, „Fajr 9m“.
     */
    fun fitChip(chip: String, max: Int = 7): String {
        val sp = chip.lastIndexOf(' ')
        if (chip.length <= max || sp <= 0) return chip.take(max)
        val name = chip.substring(0, sp).trim()
        val time = chip.substring(sp + 1)
        val room = max - 1 - time.length
        return if (room <= 0) time.take(max) else name.take(room) + " " + time
    }

    // ---------- Text-Symbol statt Pille ----------
    private var font: android.graphics.Typeface? = null
    private fun font(ctx: Context): android.graphics.Typeface {
        font?.let { return it }
        val f = try {
            ctx.resources.getFont(R.font.gsans_bold)
        } catch (e: Throwable) { null } ?: android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        font = f
        return f
    }

    /**
     * Statt der Pille: weißer Text direkt als Symbol in der Statusleiste („Asr“ über „12m“), kein Punkt, kein Hintergrund.
     * Die Mitteilung wird dann nicht als Live-Update angefragt (sonst macht Android wieder eine Pille daraus).
     */
    fun textIcon(ctx: Context, b: Notification.Builder, chip: String) {
        if (Prefs.pillStyle == 0) return
        try {
            val sp = chip.lastIndexOf(' ')
            val name = if (sp > 0) chip.substring(0, sp).trim() else ""
            val time = if (sp > 0) chip.substring(sp + 1) else chip
            // 2 = nur die Zeit, so groß wie möglich; 1 = Name über Zeit
            val lines = if (Prefs.pillStyle == 2 || name.isEmpty()) listOf(time) else listOf(name, time)
            val s = 96
            val bm = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bm)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt(); typeface = font(ctx)
            }
            val r = android.graphics.Rect()
            val gap = 6f
            val boxH = (s - gap * (lines.size - 1)) / lines.size
            var y = 0f
            for (ln in lines) {
                // so groß, dass die Zeile die ganze Breite bzw. ihre Höhe genau ausfüllt
                p.textSize = 100f
                p.getTextBounds(ln, 0, ln.length, r)
                val k = minOf(s / r.width().toFloat().coerceAtLeast(1f), boxH / r.height().toFloat().coerceAtLeast(1f))
                p.textSize = 100f * k
                p.getTextBounds(ln, 0, ln.length, r)
                val x = (s - r.width()) / 2f - r.left
                val by = y + (boxH - r.height()) / 2f - r.top
                c.drawText(ln, x, by, p)
                y += boxH + gap
            }
            b.setSmallIcon(android.graphics.drawable.Icon.createWithBitmap(bm))
            b.addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", false) })
        } catch (e: Throwable) {
        }
    }

    fun setChip(b: Notification.Builder, chip0: String) {
        if (Build.VERSION.SDK_INT < 36) return
        val chip = fitChip(chip0)
        try {
            Notification.Builder::class.java.methods.firstOrNull { it.name == "setShortCriticalText" }?.invoke(b, chip)
        } catch (e: Throwable) {
        }
    }

    private fun chipTime(ms: Long): String {
        val mins = ((ms + 59_999L) / 60_000L).coerceAtLeast(0)
        return if (mins >= 60) "${mins / 60}:${"%02d".format(mins % 60)}" else "${mins}m"
    }

    /** Live-Anzeige zeigen: bevorzugt über den Dienst (aktualisiert den Balken laufend). */
    fun live(ctx: Context, ev: Ev, prevAt: Long? = null) {
        if (Prefs.radar) return  // der Live-Radar zeigt alles in einer Mitteilung
        if (!LiveService.start(ctx)) {
            ctx.getSystemService(NotificationManager::class.java)?.notify(LIVE_ID, buildLive(ctx, ev, prevAt))
        }
    }
}
