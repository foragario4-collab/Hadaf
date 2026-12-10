package com.gebetszeiten.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Interne Seite (nicht von außen startbar): zeigt alle Widgets als Bilder untereinander.
 * Nur für die automatischen Screenshots auf dem virtuellen Handy gedacht.
 * Extra „kinds“ (z. B. "8,5") wählt die Widgets aus.
 */
class WidgetPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val kinds = (intent.getStringExtra("kinds") ?: "8,9,5,4,1,2,3,7,6").split(",").mapNotNull { it.trim().toIntOrNull() }
        val stack = intent.getBooleanExtra("stack", false)
        if (intent.getBooleanExtra("host", false)) { hostTest(); return }
        if (intent.getBooleanExtra("aodtest", false)) {
            // Test: Live-Anzeige dauerhaft an, damit beim Ausschalten die große Always-on-Seite kommt
            Prefs.bigAod = true
            Prefs.live = true
            Prefs.liveAlways = true
            LiveService.start(this)
            finish()
            return
        }
        if (intent.getBooleanExtra("notif", false)) {
            // Live-Mitteilung zum Ansehen in der Benachrichtigungsleiste (automatische Screenshots)
            Notifs.channels(this)
            val ev = WidgetPainter.chain(System.currentTimeMillis()).next
            getSystemService(android.app.NotificationManager::class.java)?.notify(Notifs.LIVE_ID, Notifs.buildLive(this, ev, null))
            finish()
            return
        }
        if (intent.getBooleanExtra("night", false)) {
            // Nachtanzeige wie im Bildschirmschoner (für die automatischen Screenshots)
            val v = NightView(this)
            setContentView(v)
            val tick = object : Runnable { override fun run() { v.invalidate(); v.postDelayed(this, 10_000L) } }
            v.post(tick)
            return
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 140, 24, 40) }
        val d = resources.displayMetrics.density
        Thread {
            val bmps = kinds.map { k ->
                val (w, h) = when (k) { 1, 2 -> 170 to 170; 3, 7, 9 -> 360 to 80; 6 -> 360 to 380; 8 -> 360 to 190; else -> 360 to 170 }
                Triple(k, w, Widgets.render(this, k, w, h, if (stack) (kinds.indexOf(k) to kinds.size) else null)) to h
            }
            runOnUiThread {
                for ((t, h) in bmps) {
                    val iv = ImageView(this)
                    iv.setImageBitmap(t.third)
                    val lp = LinearLayout.LayoutParams((t.second * d).toInt(), (h * d).toInt())
                    lp.bottomMargin = (14 * d).toInt()
                    col.addView(iv, lp)
                }
            }
        }.start()
        val sv = ScrollView(this)
        sv.setBackgroundColor(Color.rgb(90, 120, 175))
        sv.addView(col)
        setContentView(sv)
    }

    private var host: android.appwidget.AppWidgetHost? = null

    /** Echte Widgets wie auf dem Startbildschirm einbetten (zeigt auch „Widget kann nicht geladen werden“). */
    private fun hostTest() {
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 140, 24, 40) }
        val sv = ScrollView(this)
        sv.setBackgroundColor(Color.rgb(90, 120, 175))
        sv.addView(col)
        setContentView(sv)
        val h = android.appwidget.AppWidgetHost(this, 4711)
        host = h
        h.startListening()
        val mgr = android.appwidget.AppWidgetManager.getInstance(this)
        val want = listOf("StackBigWidget", "StackSlimWidget", "NearSlimWidget", "NearWidget")
        val infos = mgr.installedProviders.filter { it.provider.packageName == packageName }
            .sortedBy { want.indexOf(it.provider.shortClassName.removePrefix(".")).let { i -> if (i < 0) 99 else i } }
            .filter { it.provider.shortClassName.removePrefix(".") in want }
        for (info in infos) {
            val id = h.allocateAppWidgetId()
            if (!mgr.bindAppWidgetIdIfAllowed(id, info.provider)) continue
            val slim = info.provider.shortClassName.contains("Slim")
            val wDp = 360; val hDp = if (slim) 80 else 190
            val o = android.os.Bundle()
            o.putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp)
            o.putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp)
            o.putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp)
            o.putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
            mgr.updateAppWidgetOptions(id, o)
            val v = h.createView(this, id, info)
            v.setPadding(0, 0, 0, 0)   // wie der Startbildschirm ab Android 12: kein Rand um das Widget
            val lp = LinearLayout.LayoutParams((wDp * d).toInt(), (hDp * d).toInt())
            lp.bottomMargin = (14 * d).toInt()
            col.addView(v, lp)
            sendBroadcast(android.content.Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .setComponent(info.provider)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id)))
        }
    }

    override fun onDestroy() {
        try { host?.deleteHost() } catch (e: Exception) { }
        super.onDestroy()
    }
}
