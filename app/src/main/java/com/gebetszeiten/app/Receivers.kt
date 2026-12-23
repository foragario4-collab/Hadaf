package com.gebetszeiten.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx)
        Notifs.channels(ctx)
        when (intent.action) {
            Scheduler.ACTION_FIRE -> Scheduler.handle(ctx)
            Wecker.ACTION_RING -> Wecker.onRing(ctx, intent)
            Wecker.ACTION_SNOOZE -> Wecker.snooze(ctx)
            Wecker.ACTION_AWAKE -> Wecker.awake(
                ctx, Kind.entries.firstOrNull { it.name == intent.getStringExtra("kind") },
                intent.getLongExtra("at", 0L), intent.getBooleanExtra("test", false)
            )
            Notifs.ACTION_MOSQUE -> Notifs.mosqueReminder(
                ctx,
                intent.getStringExtra("title") ?: t("prayer"),
                intent.getStringExtra("text") ?: ""
            )
            Notifs.ACTION_PRAYED -> {
                Prefs.prayedAt = intent.getLongExtra("at", 0L)
                // Mitteilung sofort neu zeichnen
                if (Prefs.radar) RadarService.start(ctx) else LiveService.start(ctx)
            }
            Notifs.ACTION_DONE -> {
                val id = intent.getIntExtra("id", 0)
                ctx.getSystemService(NotificationManager::class.java)?.cancel(id)
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx)
        Notifs.channels(ctx)
        Scheduler.reschedule(ctx)
        Updater.scheduleAuto(ctx)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Updater.notifyUpdated(ctx)
            Widgets.refreshStacks(ctx)
        }
        // Moschee-Radar nach Neustart wieder aufnehmen (falls Android es erlaubt)
        if (Prefs.radar && hasLocPermission(ctx)) {
            if (!RadarService.start(ctx)) Prefs.radar = false
        }
    }
}
