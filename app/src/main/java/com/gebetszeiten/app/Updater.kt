package com.gebetszeiten.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-App-Update: prüft bei GitHub, ob es eine neuere Version gibt (Release „build-N“),
 * lädt die APK und übergibt sie dem Android-Installer. Android fragt vor dem Installieren immer nach.
 */
object Updater {
    private const val REPO = "foragario4-collab/Hadaf"
    private const val CH_UPDATE = "app_update"
    private const val NOTIF_ID = 4711
    const val ACTION_INSTALLED = "com.gebetszeiten.app.UPDATE_STATUS"

    /** Eine Version auf GitHub. */
    class Release(val build: Int, val url: String, val size: Long)

    @Volatile var latest: Release? = null
        private set
    @Volatile var lastError: String? = null
        private set

    /** Build-Nummer dieser App (vom GitHub-Build eingetragen; 0 = unbekannt). */
    val currentBuild: Int get() = BuildConfig.BUILD_RUN

    fun isNewer(r: Release?): Boolean = r != null && r.build > currentBuild

    private val main = Handler(Looper.getMainLooper())

    /**
     * Ohne GitHub-API (die erlaubt nur 60 Abfragen pro Stunde je Internet-Adresse – im Handynetz teilen sich
     * viele eine Adresse, dann kommt „keine Verbindung“): die Seite „neueste Version“ leitet auf den Namen
     * der Version weiter, z. B. v6.26-build-122. Die APK liegt immer unter …/download/<Name>/Gebetszeiten.apk.
     */
    private fun checkViaWeb(): Release? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL("https://github.com/$REPO/releases/latest").openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 12_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "Hadaf-Gebetszeiten")
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location") ?: return null
            if (code !in 300..399) return null
            val tag = loc.substringAfterLast("/tag/", "").substringBefore('?').trim()
            val build = tag.substringAfter("build-", "").toIntOrNull() ?: return null
            Release(build, "https://github.com/$REPO/releases/download/$tag/Gebetszeiten.apk", 0L)
        } catch (e: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /** Neueste Version abfragen; Ergebnis kommt im Haupt-Thread zurück. */
    fun check(done: (Release?, String?) -> Unit) {
        Thread {
            var rel: Release? = checkViaWeb()
            var err: String? = null
            if (rel == null) try {
                val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                conn.connectTimeout = 12_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "Hadaf-Gebetszeiten")
                val code = conn.responseCode
                if (code != 200) {
                    err = t("update_error")
                } else {
                    val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val build = o.optString("tag_name").substringAfter("build-", "").toIntOrNull()
                    val assets = o.optJSONArray("assets")
                    var url: String? = null
                    var size = 0L
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            if (a.optString("name").endsWith(".apk")) {
                                url = a.optString("browser_download_url")
                                size = a.optLong("size", 0L)
                                break
                            }
                        }
                    }
                    if (build != null && !url.isNullOrBlank()) rel = Release(build, url, size)
                    else err = t("update_error")
                }
                conn.disconnect()
            } catch (e: Exception) {
                err = t("update_error")
            }
            if (rel != null) err = null
            latest = rel ?: latest
            lastError = err
            main.post { done(rel, err) }
        }.start()
    }

    /** Einmal am Tag beim Öffnen der App still prüfen; bei neuer Version eine Mitteilung zeigen. */
    fun autoCheck(ctx: Context) {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences("update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - sp.getLong("lastCheck", 0L) < 20 * 3600_000L) return
        sp.edit().putLong("lastCheck", now).apply()
        check { rel, _ ->
            if (rel != null && isNewer(rel) && currentBuild > 0 && sp.getInt("notified", 0) != rel.build) {
                sp.edit().putInt("notified", rel.build).apply()
                notifyNew(app, rel)
            }
        }
    }

    private const val JOB_ID = 4712

    private const val PERIOD = 15 * 60_000L

    /** Alle 15 Minuten (öfter erlaubt Android nicht) im Hintergrund nach einer neuen Version schauen. */
    fun scheduleAuto(ctx: Context) {
        val js = ctx.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        if (!Prefs.autoUpdate) { js.cancel(JOB_ID); return }
        val pend = js.getPendingJob(JOB_ID)
        if (pend != null && pend.intervalMillis == PERIOD) return
        val job = android.app.job.JobInfo.Builder(JOB_ID, android.content.ComponentName(ctx, AutoUpdateJob::class.java))
            .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(PERIOD)
            .build()
        try { js.schedule(job) } catch (e: Exception) { }
    }

    @Volatile private var busy = false

    /** Beim Entsperren nachschauen (höchstens alle 5 Minuten) – so kommt ein Update fast sofort. */
    fun quickCheck(ctx: Context) {
        if (!Prefs.autoUpdate || busy) return
        val sp = ctx.applicationContext.getSharedPreferences("update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - sp.getLong("quick", 0L) < 5 * 60_000L) return
        sp.edit().putLong("quick", now).apply()
        autoInstall(ctx) { }
    }

    /** Neue Version gefunden: sofort Mitteilung, laden und installieren (still, wenn Android es erlaubt). */
    fun autoInstall(ctx: Context, done: () -> Unit) {
        val app = ctx.applicationContext
        if (busy || Wecker.ringing != null) { done(); return }
        busy = true
        val end = { busy = false; done() }
        check { rel, _ ->
            if (rel == null || !isNewer(rel) || currentBuild <= 0) { end(); return@check }
            if (!Prefs.autoUpdate || !canInstall(app)) { notifyNew(app, rel); end(); return@check }
            app.getSharedPreferences("update", Context.MODE_PRIVATE).edit().putInt("autoBuild", rel.build).apply()
            notifyLoading(app, rel)
            install(app, rel, { }) { err ->
                if (err != null) notifyNew(app, rel)
                end()
            }
        }
    }

    /** Nach einem Update: kurz Bescheid geben, auf welche Version aktualisiert wurde. */
    fun notifyUpdated(ctx: Context) {
        val sp = ctx.getSharedPreferences("update", Context.MODE_PRIVATE)
        val b = sp.getInt("autoBuild", 0)
        if (b <= 0 || b != currentBuild) return
        sp.edit().remove("autoBuild").apply()
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH_UPDATE, t("ch_update"), NotificationManager.IMPORTANCE_DEFAULT))
        val verName = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
        val n = Notification.Builder(ctx, CH_UPDATE)
            .setSmallIcon(R.drawable.ic_live_dot)
            .setContentTitle(t("n_updated", verName))
            .setAutoCancel(true)
            .setTimeoutAfter(6 * 3600_000L)
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (e: SecurityException) { }
    }

    /** Android will doch eine Bestätigung (z. B. beim ersten Mal): Mitteilung zum Antippen. */
    fun notifyConfirm(ctx: Context, confirm: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH_UPDATE, t("ch_update"), NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 32, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CH_UPDATE)
            .setSmallIcon(R.drawable.ic_live_dot)
            .setContentTitle(t("n_update_ready"))
            .setContentText(t("n_update_ready_sub"))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (e: SecurityException) { }
    }

    /** Sofort beim Finden: „Update wird installiert“ */
    private fun notifyLoading(ctx: Context, rel: Release) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH_UPDATE, t("ch_update"), NotificationManager.IMPORTANCE_DEFAULT))
        val n = Notification.Builder(ctx, CH_UPDATE)
            .setSmallIcon(R.drawable.ic_live_dot)
            .setContentTitle(t("n_update_title"))
            .setContentText(t("n_update_loading", rel.build))
            .setProgress(0, 0, true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(10 * 60_000L)
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (e: SecurityException) { }
    }

    private fun notifyNew(ctx: Context, rel: Release) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH_UPDATE, t("ch_update"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 31,
            Intent(ctx, MainActivity::class.java).putExtra("openSettings", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, CH_UPDATE)
            .setSmallIcon(R.drawable.ic_live_dot)
            .setContentTitle(t("n_update_title"))
            .setContentText(t("n_update_text", rel.build))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (e: SecurityException) { }
    }

    /** Darf die App Updates installieren? Sonst muss der Nutzer es einmal erlauben. */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
        }
    }

    /** Ladefortschritt in Prozent (-1 = es wird gerade nichts geladen). Überdauert das Verlassen der Seite. */
    val loadPct = androidx.compose.runtime.mutableIntStateOf(-1)
    /** Version, deren APK fertig geladen bereitliegt (0 = keine). */
    val readyBuild = androidx.compose.runtime.mutableIntStateOf(0)

    private fun apkFile(ctx: Context, build: Int) = java.io.File(ctx.applicationContext.cacheDir, "update-$build.apk")

    /** Liegt die APK dieser Version schon fertig geladen bereit? */
    fun isReady(ctx: Context, rel: Release?): Boolean {
        if (rel == null) return false
        val f = apkFile(ctx, rel.build)
        val ok = f.exists() && f.length() > 0 && (rel.size <= 0 || f.length() == rel.size)
        if (ok && readyBuild.intValue != rel.build) main.post { readyBuild.intValue = rel.build }
        return ok
    }

    /** Alte Update-Dateien löschen (Version ist schon installiert). */
    fun cleanup(ctx: Context) {
        try {
            ctx.applicationContext.cacheDir.listFiles()?.forEach { f ->
                val b = Regex("update-(\\d+)\\.apk(\\.part)?").matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull()
                if (b != null && b <= currentBuild) f.delete()
            }
        } catch (e: Exception) {
        }
    }

    /**
     * APK laden (mit Fortschritt in Prozent) und an den Installer übergeben. Die geladene Datei bleibt liegen:
     * Wird die Installation abgebrochen oder die App verlassen, muss beim nächsten Mal nicht neu geladen werden.
     */
    fun install(ctx: Context, rel: Release, progress: (Int) -> Unit, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        if (loadPct.intValue in 0..99) { done(null); return }   // lädt schon
        Thread {
            var err: String? = null
            try {
                val f = apkFile(app, rel.build)
                if (!isReady(app, rel)) {
                    main.post { loadPct.intValue = 0; progress(0) }
                    val part = java.io.File(f.path + ".part")
                    val conn = URL(rel.url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 30_000
                    conn.instanceFollowRedirects = true
                    conn.setRequestProperty("User-Agent", "Hadaf-Gebetszeiten")
                    val total = if (rel.size > 0) rel.size else conn.contentLengthLong
                    conn.inputStream.use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                read += n
                                if (total > 0) {
                                    val pct = (read * 100 / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        main.post { loadPct.intValue = pct; progress(pct) }
                                    }
                                }
                            }
                        }
                    }
                    conn.disconnect()
                    if (total > 0 && part.length() != total) throw java.io.IOException("unvollständig")
                    f.delete()
                    if (!part.renameTo(f)) throw java.io.IOException("umbenennen")
                }
                main.post { loadPct.intValue = -1; readyBuild.intValue = rel.build; progress(100) }
                // fertig geladene Datei an den Android-Installer übergeben
                val pi = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                // Ohne Rückfrage installieren, sobald die App selbst ihr Installer ist (ab dem ersten Update aus der App)
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                if (Build.VERSION.SDK_INT >= 34) params.setRequestUpdateOwnership(true)
                params.setSize(f.length())
                val sid = pi.createSession(params)
                val session = pi.openSession(sid)
                try {
                    f.inputStream().use { input ->
                        session.openWrite("hadaf.apk", 0, f.length()).use { out ->
                            input.copyTo(out, 64 * 1024)
                            session.fsync(out)
                        }
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val status = PendingIntent.getBroadcast(
                        app, sid, Intent(app, UpdateReceiver::class.java).setAction(ACTION_INSTALLED), flags
                    )
                    session.commit(status.intentSender)
                } finally {
                    session.close()
                }
            } catch (e: Exception) {
                err = t("update_error")
                main.post { loadPct.intValue = -1 }
            }
            main.post { done(err) }
        }.start()
    }
}

/** Rückmeldung des Android-Installers: Bestätigung anzeigen oder Ergebnis melden. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // im Hintergrund darf Android kein Fenster öffnen → zusätzlich eine Mitteilung zum Antippen
                if (confirm != null) {
                    try { ctx.startActivity(confirm) } catch (e: Exception) { }
                    Updater.notifyConfirm(ctx, confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> { }
            else -> {
                android.widget.Toast.makeText(ctx, t("update_failed"), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Hintergrund-Prüfung auf neue Versionen (alle 6 Stunden, durch Android geplant). */
class AutoUpdateJob : android.app.job.JobService() {
    override fun onStartJob(params: android.app.job.JobParameters?): Boolean {
        Prefs.init(this)
        if (!Prefs.autoUpdate) return false
        Updater.autoInstall(this) { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: android.app.job.JobParameters?): Boolean = true
}
