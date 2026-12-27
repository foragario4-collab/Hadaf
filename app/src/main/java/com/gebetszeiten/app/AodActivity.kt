package com.gebetszeiten.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager

/**
 * Eigene „Always-on“-Anzeige: Android zeigt im echten AOD nur kleine Schrift.
 * Geht der Bildschirm aus, öffnet Hadaf stattdessen diese schwarze, stark gedimmte Seite
 * mit der großen Zeit (wie die Nachtanzeige) über dem Sperrbildschirm.
 * Antippen → Sperrbildschirm. Ein-/Aus-Taste darauf → Bildschirm wirklich aus.
 * In der Tasche (Näherungssensor) geht sie von selbst weg.
 */
class AodActivity : Activity() {

    companion object {
        const val CH_AOD = "aod"
        const val FSI_ID = 95
        @Volatile private var visible = false
        /** Nutzer hat die Anzeige mit der Ein-/Aus-Taste (oder Tasche) beendet → bis zum nächsten Einschalten nicht wieder öffnen */
        @Volatile private var suppressed = false
        /** Die gerade offene Seite (höchstens eine) */
        @Volatile private var current: AodActivity? = null

        fun allowed(ctx: Context): Boolean = Settings.canDrawOverlays(ctx) ||
            (Build.VERSION.SDK_INT < 34 || (ctx.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true))

        /** Der Wecker läutet: Weckbildschirm von hier aus öffnen (die Seite ist sichtbar, darf das also) und zugehen. */
        fun toWecker() {
            val a = current ?: return
            try {
                a.startActivity(Intent(a, WeckerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
            } catch (e: Exception) {
            }
            a.finish()
        }

        /** Wird von der Live-Anzeige/dem Radar bei Bildschirm an/aus aufgerufen */
        fun onScreen(ctx: Context, action: String?) {
            android.util.Log.i("HadafAod", "screen $action on=${Prefs.bigAod} vis=$visible sup=$suppressed")
            try {
                if (action == Intent.ACTION_SCREEN_ON) {
                    if (current == null) suppressed = false
                    return
                }
                if (action != Intent.ACTION_SCREEN_OFF) return
                // Ein-/Aus-Taste, während die Seite offen ist → Seite zu, Bildschirm bleibt wirklich aus
                current?.let { a ->
                    suppressed = true
                    a.finish()
                    return
                }
                if (!Prefs.bigAod || Wecker.ringing != null) return
                if (suppressed) return
                show(ctx)
            } catch (e: Exception) {
            }
        }

        private fun show(ctx: Context) {
            val i = Intent(ctx, AodActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            val fsi = Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()
            android.util.Log.i("HadafAod", "show fsi=$fsi overlay=${Settings.canDrawOverlays(ctx)}")
            if (Settings.canDrawOverlays(ctx)) try { ctx.startActivity(i) } catch (e: Exception) { }
            if (!fsi) return
            // wie ein Wecker: Vollbild-Mitteilung öffnet die Seite bei ausgeschaltetem Bildschirm
            nm.createNotificationChannel(NotificationChannel(CH_AOD, t("big_aod"), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false); setShowBadge(false)
            })
            val pi = PendingIntent.getActivity(ctx, 95, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, CH_AOD)
                .setSmallIcon(R.drawable.ic_live_dot)
                .setContentTitle(t("big_aod"))
                .setCategory(Notification.CATEGORY_ALARM)
                .setFullScreenIntent(pi, true)
                .setTimeoutAfter(10_000L)
                .build()
            nm.notify(FSI_ID, n)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var view: NightView? = null
    private val tick = object : Runnable {
        override fun run() {
            view?.invalidate()
            handler.postDelayed(this, 10_000L)
        }
    }
    private var born = 0L
    private var sm: SensorManager? = null
    private val nearOff = Runnable { suppressed = true; finish() }
    private val prox = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val s = e.sensor
            val near = e.values.isNotEmpty() && e.values[0] < minOf(s.maximumRange, 3f)
            handler.removeCallbacks(nearOff)
            if (near) handler.postDelayed(nearOff, 3000L)
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // Ohne Sperre meldet Android „entsperrt“ schon beim Einschalten – die ersten 2 s nicht beachten
            if (android.os.SystemClock.elapsedRealtime() - born > 2000L) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        current = this
        born = android.os.SystemClock.elapsedRealtime()
        getSystemService(NotificationManager::class.java)?.cancel(FSI_ID)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lv = Prefs.aodLevel
        window.attributes = window.attributes.apply {
            screenBrightness = if (lv <= 50) 0.01f else 0.01f + (lv - 50) / 50f * 0.4f
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val v = NightView(this)
        v.alpha = 0.1f + 0.9f * (minOf(lv, 50) / 50f)
        view = v
        v.setOnClickListener { suppressed = false; finish() }
        setContentView(v)
        // Schwarze Leisten statt Vollbild-Modus – sonst blendet Android „Vollbildmodus wird aktiviert“ ein
        window.statusBarColor = 0xFF000000.toInt()
        window.navigationBarColor = 0xFF000000.toInt()
        try { registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT)) } catch (e: Exception) { }
    }

    override fun onResume() {
        super.onResume()
        getSystemService(NotificationManager::class.java)?.cancel(FSI_ID)
        visible = true
        handler.post(tick)
        sm = getSystemService(SensorManager::class.java)
        sm?.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm?.registerListener(prox, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onPause() {
        android.util.Log.i("HadafAod", "pause")
        visible = false
        handler.removeCallbacks(tick)
        handler.removeCallbacks(nearOff)
        try { sm?.unregisterListener(prox) } catch (e: Exception) { }
        super.onPause()
    }


    override fun finish() {
        android.util.Log.i("HadafAod", "finish", Throwable())
        super.finish()
    }

    override fun onStop() {
        android.util.Log.i("HadafAod", "stop finishing=$isFinishing")
        super.onStop()
    }

    override fun onDestroy() {
        android.util.Log.i("HadafAod", "destroy finishing=$isFinishing")
        if (current === this) current = null
        try { unregisterReceiver(unlocked) } catch (e: Exception) { }
        view = null
        super.onDestroy()
    }
}
