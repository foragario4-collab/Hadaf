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
            Wecker.ACTION_RING -> Wecker.onRing(ctx)
            Wecker.ACTION_SNOOZE -> Wecker.snooze(ctx)
            Notifs.ACTION_MOSQUE -> Notifs.mosqueReminder(
                ctx,
                intent.getStringExtra("title") ?: t("prayer"),
                intent.getStringExtra("text") ?: ""
            )
            Notifs.ACTION_PRAYED -> {
                val at = intent.getLongExtra("at", 0L)
                Prefs.prayedAt = at
                // Gebetet → auch der Wecker dieses Gebets läutet nicht mehr
                Times.around(System.currentTimeMillis()).firstOrNull { it.at == at && it.kind in Wecker.KINDS }
                    ?.let { Wecker.setPrayed(ctx, it, true) }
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
        // vor dem Entsperren kommt nur der einfache Wecker an die Reihe; ab hier wieder der normale
        LockedWecker.handOver(ctx)
        Notifs.channels(ctx)
        Scheduler.reschedule(ctx)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Wecker.catchUp(ctx)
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
