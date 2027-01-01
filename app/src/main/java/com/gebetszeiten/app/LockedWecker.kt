package com.gebetszeiten.app

import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Eigene Lautstärke des Weckers ([percent], in der App eingestellt), egal wie laut das Handy steht:
 * gilt nur solange er läutet, bleibt dabei auch bei den Lautstärketasten fest und wird danach zurückgestellt.
 */
internal class AlarmVolume(private val ctx: Context, private val percent: Int) {
    companion object {
        /** Lautstärke des Handys vorher; gemeinsam, falls Hörprobe und Wecker sich überschneiden */
        private var original = -1
        private var holders = 0
    }

    private var held = false
    private val handler = Handler(Looper.getMainLooper())
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val max = (am?.getStreamMaxVolume(AudioManager.STREAM_ALARM) ?: 7).coerceAtLeast(1)
    private val exact = max * percent.coerceIn(1, 100) / 100f
    private val step = Math.ceil(exact.toDouble()).toInt().coerceIn(1, max)

    /** Feinabstimmung zwischen zwei Stufen des Handys. */
    val gain: Float = (exact / step).coerceIn(0.1f, 1f)

    private val keep = object : Runnable {
        override fun run() {
            set(step)
            handler.postDelayed(this, 700L)
        }
    }

    private fun set(v: Int) {
        try {
            if (am != null && am.getStreamVolume(AudioManager.STREAM_ALARM) != v) am.setStreamVolume(AudioManager.STREAM_ALARM, v, 0)
        } catch (e: Exception) {
        }
    }

    fun hold() {
        if (!held) {
            held = true
            if (holders++ == 0) original = am?.getStreamVolume(AudioManager.STREAM_ALARM) ?: -1
        }
        handler.removeCallbacks(keep)
        keep.run()
    }

    fun restore() {
        handler.removeCallbacks(keep)
        if (!held) return
        held = false
        if (--holders == 0 && original >= 0) set(original)
    }
}

/**
 * Nach einem Neustart sind die Daten der App verschlüsselt, bis der PIN einmal eingegeben wurde – der
 * normale Wecker kann dann nicht laufen (GrapheneOS startet nachts von selbst neu). Darum liegen die
 * nächsten Läut-Zeiten zusätzlich im Speicher, den Android schon vor dem Entsperren freigibt.
 */
object LockedWecker {
    const val ACTION = "com.gebetszeiten.app.WECKER_LOCKED"
    const val ACTION_QUIET = "com.gebetszeiten.app.WECKER_LOCKED_QUIET"
    const val ID = 63

    internal fun store(ctx: Context) =
        ctx.applicationContext.createDeviceProtectedStorageContext().getSharedPreferences("wecker_gesperrt", Context.MODE_PRIVATE)

    fun unlocked(ctx: Context): Boolean = ctx.getSystemService(UserManager::class.java)?.isUserUnlocked != false

    /** Zeiten für später merken (nur schreiben, wenn sich etwas geändert hat). */
    fun save(ctx: Context, rings: List<WeckRing>) {
        try {
            val text = rings.take(80).joinToString("\n") { "${it.at}|${it.ev.title}|${it.end.title} ${Fmt.time(it.end.at)}|${Prefs.weckerVolFor(it.ev.kind)}|${it.ev.kind.name}" }
            val sp = store(ctx)
            val snooze = t("wk_snooze")
            if (sp.getString("rings", "") == text && sp.getString("snooze", "") == snooze) return
            sp.edit().putString("rings", text).putString("wk", t("wk")).putString("snooze", snooze)
                .putBoolean("h24", Prefs.use24).apply()
        } catch (e: Exception) {
        }
    }

    internal fun rings(ctx: Context): List<List<String>> =
        (store(ctx).getString("rings", "") ?: "").split('\n').map { it.split('|') }.filter { it.size == 5 && it[0].toLongOrNull() != null }

    /** Vor dem Entsperren geläutete Zeiten abholen (für den Verlauf). */
    fun takeRung(ctx: Context): List<Pair<Long, Kind>> {
        val sp = store(ctx)
        val text = sp.getString("rung", "") ?: ""
        if (text.isEmpty()) return emptyList()
        sp.edit().remove("rung").apply()
        return text.split('\n').mapNotNull { l ->
            val at = l.substringBefore('|').toLongOrNull()
            val k = Kind.entries.firstOrNull { it.name == l.substringAfter('|', "") }
            if (at == null || k == null) null else at to k
        }
    }

    private fun intent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 26, Intent(ctx, LockedReceiver::class.java).setAction(ACTION).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun schedule(ctx: Context) {
        val last = maxOf(store(ctx).getLong("last", 0L), System.currentTimeMillis() - 90_000L)
        val at = rings(ctx).map { it[0].toLong() }.firstOrNull { it > last } ?: return
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, null), intent(ctx))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(ctx))
        }
    }

    /** Handy wurde entsperrt: ab jetzt übernimmt der normale Wecker. */
    fun handOver(ctx: Context) {
        try {
            ctx.getSystemService(AlarmManager::class.java)?.cancel(intent(ctx))
            ctx.stopService(Intent(ctx, LockedWeckerService::class.java))
            val sp = store(ctx)
            val last = sp.getLong("last", 0L)
            if (last > Prefs.weckerLast) Prefs.weckerLast = last
        } catch (e: Exception) {
        }
    }
}

class LockedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == LockedWecker.ACTION_QUIET) {
            ctx.stopService(Intent(ctx, LockedWeckerService::class.java))
            return
        }
        // schon entsperrt: das macht der normale Wecker
        if (LockedWecker.unlocked(ctx)) return
        if (intent.action == LockedWecker.ACTION) {
            val now = System.currentTimeMillis()
            val sp = LockedWecker.store(ctx)
            val r = LockedWecker.rings(ctx).lastOrNull {
                val at = it[0].toLong()
                at <= now + 2_000L && at > now - 5 * 60_000L && at > sp.getLong("last", 0L)
            }
            if (r != null) {
                sp.edit().putLong("last", r[0].toLong()).putString("rung", (sp.getString("rung", "") ?: "") + r[0] + "|" + r[4] + "\n").commit()
                try {
                    ctx.startForegroundService(
                        Intent(ctx, LockedWeckerService::class.java).putExtra("title", r[1]).putExtra("end", r[2])
                            .putExtra("vol", r[3].toIntOrNull() ?: 80)
                    )
                } catch (e: Exception) {
                }
            }
        }
        LockedWecker.schedule(ctx)
    }
}

/** Läutet vor dem ersten Entsperren: eingebauter Gong, Vibration und einfacher Weckbildschirm. */
class LockedWeckerService : Service() {
    companion object {
        /** Schließt den Weckbildschirm, sobald es still ist. */
        @Volatile var screen: LockedWeckerActivity? = null
        private var current: LockedWeckerService? = null

        /** Weckbildschirm ist zu sehen: Ton frisch starten (Android 17 kann ihn vorher stummschalten). */
        fun onShown() { current?.play() }
    }

    private var player: MediaPlayer? = null
    private var vib: Vibrator? = null
    private var wake: PowerManager.WakeLock? = null
    private var volume: AlarmVolume? = null
    private val handler = Handler(Looper.getMainLooper())
    private val quiet = Runnable { stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sp = LockedWecker.store(this)
        val name = sp.getString("wk", null) ?: "Hadaf"
        val title = name + " · " + (intent?.getStringExtra("title") ?: "")
        val end = intent?.getStringExtra("end") ?: ""
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(Wecker.CHANNEL, name, NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false); setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        val open = PendingIntent.getActivity(
            this, 27,
            Intent(this, LockedWeckerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("title", title).putExtra("end", end),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            this, 28, Intent(this, LockedReceiver::class.java).setAction(LockedWecker.ACTION_QUIET),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, Wecker.CHANNEL)
            .setSmallIcon(R.drawable.ic_notif).setColor(0xFFF2A33A.toInt())
            .setContentTitle(title).setContentText(end)
            .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true).setContentIntent(open).setFullScreenIntent(open, true)
            .addAction(Notification.Action.Builder(null, sp.getString("snooze", null) ?: "OK", stop).build())
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (Build.VERSION.SDK_INT >= 29) startForeground(LockedWecker.ID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(LockedWecker.ID, b.build())
        try {
            if (wake == null) wake = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hadaf:wecker2")?.apply { setReferenceCounted(false) }
            wake?.acquire(4 * 60_000L)
        } catch (e: Exception) {
        }
        volume?.restore()
        volume = AlarmVolume(this, intent?.getIntExtra("vol", 80) ?: 80).also { it.hold() }
        current = this
        play()
        try {
            vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vib?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 700, 500), 0),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
        } catch (e: Exception) {
        }
        handler.removeCallbacks(quiet)
        handler.postDelayed(quiet, 3 * 60_000L)
        return START_NOT_STICKY
    }

    private fun play() {
        val aa = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        player?.release()
        player = null
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(aa)
            mp.setDataSource(this, Uri.parse("android.resource://$packageName/raw/ton_gong"))
            mp.isLooping = true
            volume?.let { mp.setVolume(it.gain, it.gain) }
            mp.prepare()
            mp.start()
            player = mp
        } catch (e: Exception) {
            mp.release()
        }
    }

    override fun onDestroy() {
        current = null
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        vib?.cancel()
        volume?.restore()
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        screen?.finish()
        super.onDestroy()
    }
}

/** Einfacher Weckbildschirm vor dem ersten Entsperren: Uhrzeit, Gebet, Schlummern. */
class LockedWeckerActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        LockedWeckerService.screen = this
        val sp = LockedWecker.store(this)
        val d = resources.displayMetrics.density
        fun text(size: Float, color: Long) = TextView(this).apply {
            textSize = size
            setTextColor(color.toInt())
            gravity = Gravity.CENTER
        }
        val clock = text(84f, 0xFFFFFFFF)
        val fmt = DateTimeFormatter.ofPattern(if (sp.getBoolean("h24", true)) "HH:mm" else "h:mm")
        val tick = object : Runnable {
            override fun run() {
                clock.text = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault()).format(fmt)
                handler.postDelayed(this, 1000L)
            }
        }
        tick.run()
        val button = text(20f, 0xFF3A2200).apply {
            text = sp.getString("snooze", null) ?: "OK"
            background = GradientDrawable().apply { cornerRadius = 36 * d; setColor(0xFFF2A33A.toInt()) }
            setOnClickListener { stopService(Intent(this@LockedWeckerActivity, LockedWeckerService::class.java)); finish() }
        }
        val pad = (26 * d).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xFF0B0E16.toInt())
            setPadding(pad, (90 * d).toInt(), pad, (70 * d).toInt())
            addView(text(17f, 0xFF8A93A6).apply { text = intent.getStringExtra("title") ?: "" })
            addView(clock)
            addView(text(18f, 0xFFC9D0DC).apply { text = intent.getStringExtra("end") ?: "" })
            addView(View(this@LockedWeckerActivity), LinearLayout.LayoutParams(1, 0, 1f))
            addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (72 * d).toInt()))
        })
    }

    override fun onStart() {
        super.onStart()
        LockedWeckerService.onShown()
    }

    @Deprecated("Zurück beendet das Läuten nicht aus Versehen")
    override fun onBackPressed() {
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (LockedWeckerService.screen === this) LockedWeckerService.screen = null
        super.onDestroy()
    }
}
