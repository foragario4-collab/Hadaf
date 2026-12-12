package com.gebetszeiten.app

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan

/**
 * Test direkt am Handy: warum zeigt Android die Pille oben (Live-Update) nicht?
 * Postet kurz mehrere Probe-Mitteilungen und liest aus, welche Android als Live-Update annimmt.
 */
object PillTest {
    private const val TEST_ID = 59
    private const val FLAG_PROMOTED = 0x00040000

    private fun flagsOf(nm: NotificationManager, id: Int): Int? =
        try { nm.activeNotifications.firstOrNull { it.id == id }?.notification?.flags } catch (e: Exception) { null }

    private fun describe(n: Notification?): String {
        if (n == null) return "–"
        val ex = n.extras
        val style = ex.getString("android.template")?.substringAfterLast('$')?.substringAfterLast('.') ?: "keiner"
        val parts = mutableListOf<String>()
        parts += if ((n.flags and FLAG_PROMOTED) != 0) "PILLE JA" else "PILLE NEIN"
        parts += "flags=0x" + Integer.toHexString(n.flags)
        parts += "Kanal=" + (n.channelId ?: "?")
        parts += "Stil=$style"
        if (n.contentView != null || n.bigContentView != null) parts += "eigenes Layout"
        if (ex.getBoolean("android.requestPromotedOngoing", false)) parts += "angefragt" else parts += "NICHT angefragt"
        if (n.timeoutAfter > 0) parts += "Ablauf"
        if (n.group != null) parts += "Gruppe=" + n.group
        parts += "Kat=" + (n.category ?: "-")
        val crit = ex.getCharSequence("android.shortCriticalText")
        parts += "Pillentext=" + (crit ?: "-")
        return parts.joinToString(" · ")
    }

    /** Läuft im Hintergrund; [done] bekommt den Bericht (Haupt-Thread). */
    fun run(ctx: Context, done: (String) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val sb = StringBuilder()
            val nm = app.getSystemService(NotificationManager::class.java)
            sb.append("Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            val allowed = try { NotificationManager::class.java.getMethod("canPostPromotedNotifications").invoke(nm) } catch (e: Throwable) { "?" }
            sb.append("Live-Updates erlaubt: ").append(allowed).append('\n')
            try {
                val ch = nm.getNotificationChannel(Notifs.CH_LIVE)
                sb.append("Kanal live: Wichtigkeit ").append(ch?.importance).append('\n')
            } catch (e: Exception) { }
            sb.append("Radar an: ").append(Prefs.radar).append(" · Große Zeit: ").append(Prefs.bigNotif).append('\n')
            sb.append("\nLAUFENDE MITTEILUNGEN\n")
            try {
                for (s in nm.activeNotifications) sb.append("#").append(s.id).append(": ").append(describe(s.notification)).append('\n')
            } catch (e: Exception) { sb.append("Fehler: ").append(e.message).append('\n') }

            sb.append("\nPROBEN\n")
            data class V(val name: String, val crit: Boolean, val span: Int, val color: Boolean, val cat: Boolean, val big: Boolean, val text: Boolean, val chrono: Boolean)
            val vs = listOf(
                V("1 nur Titel", false, 0, false, false, false, false, false),
                V("2 + Pillentext", true, 0, false, false, false, false, false),
                V("3 + fett", true, 1, false, false, false, false, false),
                V("4 + große Schrift", true, 2, false, false, false, false, false),
                V("5 + Farbe+Kategorie", true, 0, true, true, false, false, false),
                V("6 + Text+Textstil", true, 0, true, true, true, true, false),
                V("7 + Countdown-Uhr", true, 0, true, true, true, true, true)
            )
            for (v in vs) {
                try {
                    val title: CharSequence = when (v.span) {
                        1 -> SpannableString("Test 1:23").apply { setSpan(StyleSpan(android.graphics.Typeface.BOLD), 5, 9, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                        2 -> SpannableString("Test 1:23").apply { setSpan(RelativeSizeSpan(2f), 5, 9, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                        else -> "Test 1:23"
                    }
                    val b = Notification.Builder(app, Notifs.CH_LIVE)
                        .setSmallIcon(R.drawable.ic_live_dot)
                        .setContentTitle(title)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                        .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
                    if (v.color) b.setColor(0xFF0B6E5F.toInt())
                    if (v.cat) b.setCategory(Notification.CATEGORY_PROGRESS)
                    if (v.text) b.setContentText("um 12:00")
                    if (v.big) b.setStyle(Notification.BigTextStyle().bigText("um 12:00"))
                    if (v.chrono) b.setUsesChronometer(true).setChronometerCountDown(true).setWhen(System.currentTimeMillis() + 83_000L).setShowWhen(true)
                    if (v.crit) Notifs.setChip(b, "1:23")
                    nm.notify(TEST_ID, b.build())
                    Thread.sleep(900)
                    val f = flagsOf(nm, TEST_ID)
                    sb.append(v.name).append(": ").append(if (f == null) "nicht gepostet" else if ((f and FLAG_PROMOTED) != 0) "PILLE JA" else "PILLE NEIN").append('\n')
                } catch (e: Throwable) {
                    sb.append(v.name).append(": Fehler ").append(e.javaClass.simpleName).append('\n')
                }
            }
            try { nm.cancel(TEST_ID) } catch (e: Exception) { }
            val r = sb.toString()
            android.os.Handler(android.os.Looper.getMainLooper()).post { done(r) }
        }.start()
    }

    /**
     * Sicht-Test: die normale Live-Anzeige kurz weg, dann 6 Proben je 5 Sekunden.
     * In der Pille steht „P1 …“ bis „P6 …“ – der Nutzer sagt, welche Nummern mit Text erschienen.
     */
    fun visual(ctx: Context, step: (String) -> Unit, done: () -> Unit) {
        val app = ctx.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        try { app.stopService(android.content.Intent(app, LiveService::class.java)) } catch (e: Exception) { }
        try { nm.cancel(Notifs.LIVE_ID) } catch (e: Exception) { }
        val names = listOf(
            "P1 einfach", "P2 + Ablaufzeit", "P3 wie Radar", "P4 Balken (alt)", "P5 Balken + Ablaufzeit", "P6 alt komplett"
        )
        fun build(k: Int): Notification {
            val now = System.currentTimeMillis()
            val b = Notification.Builder(app, Notifs.CH_LIVE)
                .setSmallIcon(R.drawable.ic_live_dot)
                .setContentTitle(names[k] + " – Pille ansehen")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
            if (k == 1 || k == 4 || k == 5) b.setTimeoutAfter(10 * 60_000L)
            if (k >= 2) {
                b.setColor(0xFF0B6E5F.toInt()).setCategory(Notification.CATEGORY_PROGRESS)
                    .setUsesChronometer(true).setChronometerCountDown(true).setWhen(now + 250_000L).setShowWhen(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
            }
            if (k == 2) b.setContentText("um 12:00").setStyle(Notification.BigTextStyle().bigText("um 12:00"))
            if (k >= 3) {
                b.setContentText("um 12:00")
                Notifs.applyRich(b, listOf(Notifs.Seg(60, 0xFF4FD6BC.toInt())), emptyList(), 20, null, null, null, "P${k + 1} 4:10")
            } else Notifs.setChip(b, "P${k + 1} 4:10")
            if (k == 5) b.setLargeIcon(Notifs.countdownIcon("D", 250_000L, 0.3f, 0xFF4FD6BC.toInt()))
            return b.build()
        }
        for (k in 0 until 6) {
            h.postDelayed({
                try { nm.notify(TEST_ID, build(k)) } catch (e: Exception) { }
                step(names[k])
            }, 800L + k * 5000L)
        }
        h.postDelayed({
            try { nm.cancel(TEST_ID) } catch (e: Exception) { }
            try { Scheduler.showCurrentLive(app) } catch (e: Exception) { }
            done()
        }, 800L + 6 * 5000L)
    }

    /** Zweiter Sicht-Test mit der ECHTEN Live-Mitteilung: Q1 normal gepostet, Q2 mit Nr. 50, Q3 nach Sperr-Layout, Q4 über den Dienst. */
    fun visual2(ctx: Context, step: (String) -> Unit, done: () -> Unit) {
        val app = ctx.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val a = Scheduler.currentLive(System.currentTimeMillis())
        if (a?.ev == null) { step("keine Live-Anzeige aktiv"); done(); return }
        try { app.stopService(android.content.Intent(app, LiveService::class.java)) } catch (e: Exception) { }
        try { nm.cancel(Notifs.LIVE_ID) } catch (e: Exception) { }
        fun real(tag: String): Notification {
            val n = Notifs.buildLive(app, a.ev!!, a.start)
            try { n.extras.putCharSequence("android.shortCriticalText", tag + " " + (n.extras.getCharSequence("android.shortCriticalText") ?: "")) } catch (e: Exception) { }
            return n
        }
        val steps = listOf<Pair<String, () -> Unit>>(
            "Q1 echt, normal gepostet" to { nm.notify(TEST_ID, real("Q1")) },
            "Q2 echt, Nummer 50" to { nm.cancel(TEST_ID); nm.notify(Notifs.LIVE_ID, real("Q2")) },
            "Q3 nach Sperr-Layout" to {
                nm.cancel(Notifs.LIVE_ID)
                val b = Notification.Builder(app, Notifs.CH_LIVE).setSmallIcon(R.drawable.ic_live_dot).setOngoing(true)
                    .setContentTitle("Q3").setStyle(Notification.DecoratedCustomViewStyle())
                    .setCustomContentView(android.widget.RemoteViews(app.packageName, R.layout.notif_live_big))
                nm.notify(TEST_ID, b.build())
                h.postDelayed({ nm.notify(TEST_ID, real("Q3")) }, 1200L)
            },
            "Q4 über den Dienst (wie immer)" to { nm.cancel(TEST_ID); Scheduler.showCurrentLive(app) }
        )
        for ((k, st) in steps.withIndex()) {
            h.postDelayed({ try { st.second() } catch (e: Exception) { }; step(st.first) }, 800L + k * 6000L)
        }
        h.postDelayed({
            try { nm.cancel(TEST_ID) } catch (e: Exception) { }
            try { Scheduler.showCurrentLive(app) } catch (e: Exception) { }
            done()
        }, 800L + 4 * 6000L)
    }
}
