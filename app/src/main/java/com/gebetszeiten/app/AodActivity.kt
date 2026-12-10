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
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowInsetsController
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
        @Volatile private var hiddenAt = 0L
        /** Nutzer hat die Anzeige mit der Ein-/Aus-Taste (oder Tasche) beendet → bis zum nächsten Einschalten nicht wieder öffnen */
        @Volatile private var suppressed = false

        fun allowed(ctx: Context): Boolean = Settings.canDrawOverlays(ctx) ||
            (Build.VERSION.SDK_INT < 34 || (ctx.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true))

        /** Wird von der Live-Anzeige/dem Radar bei Bildschirm an/aus aufgerufen */
        fun onScreen(ctx: Context, action: String?) {
            android.util.Log.i("HadafAod", "screen $action on=${Prefs.bigAod} vis=$visible sup=$suppressed")
            try {
                if (action == Intent.ACTION_SCREEN_ON) {
                    if (!visible) suppressed = false
                    return
                }
                if (action != Intent.ACTION_SCREEN_OFF || !Prefs.bigAod) return
                if (visible || SystemClock.elapsedRealtime() - hiddenAt < 1500L) {
                    suppressed = true
                    return
                }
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
            if (!fsi) {
                if (Settings.canDrawOverlays(ctx)) try { ctx.startActivity(i) } catch (e: Exception) { }
                return
            }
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
        override fun onReceive(c: Context, i: Intent) { finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        getSystemService(NotificationManager::class.java)?.cancel(FSI_ID)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = 0.01f
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val v = NightView(this)
        view = v
        v.setOnClickListener { suppressed = false; finish() }
        setContentView(v)
        try {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } catch (e: Exception) { }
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
        visible = false
        hiddenAt = SystemClock.elapsedRealtime()
        handler.removeCallbacks(tick)
        handler.removeCallbacks(nearOff)
        try { sm?.unregisterListener(prox) } catch (e: Exception) { }
        super.onPause()
    }

    override fun onStop() {
        hiddenAt = SystemClock.elapsedRealtime()
        super.onStop()
        // Bildschirm aus (Ein-/Aus-Taste) oder etwas anderes im Vordergrund → Seite schließen
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        try { unregisterReceiver(unlocked) } catch (e: Exception) { }
        view = null
        super.onDestroy()
    }
}
