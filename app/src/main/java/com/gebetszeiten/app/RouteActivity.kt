package com.gebetszeiten.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import java.util.Locale

/**
 * Unsichtbare Zwischenseite für Widget-Klicks: mit Ziel startet sie die Route in der Navi-App,
 * ohne Ziel öffnet sie Hadaf.
 */
class RouteActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        try {
            if (i != null && i.hasExtra("lat")) {
                Nav.start(this, i.getDoubleExtra("lat", 0.0), i.getDoubleExtra("lng", 0.0), i.getStringExtra("name") ?: "")
            } else {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            }
        } catch (e: Exception) {
        }
        finish()
    }
}

/** Route mit dem Auto starten – direkt in der Navi-App, die der Nutzer verwendet. */
object Nav {
    private const val GMAPS = "com.google.android.apps.maps"
    private const val WAZE = "com.waze"
    private const val MAGIC = "com.generalmagic.magicearth"
    private val OSMAND = listOf("net.osmand.plus", "net.osmand")
    private val ORGANIC = listOf("app.organicmaps", "app.organicmaps.web", "app.comaps", "app.comaps.fdroid")
    private val KNOWN = listOf(GMAPS, WAZE, MAGIC) + OSMAND + ORGANIC

    fun start(ctx: Context, lat: Double, lng: Double, name: String) {
        val ll = String.format(Locale.US, "%.6f,%.6f", lat, lng)
        val label = Uri.encode(name.ifBlank { "Moschee" })
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$ll?q=$ll($label)"))
        val pm = ctx.packageManager
        val def = try { pm.resolveActivity(geo, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName } catch (e: Exception) { null }
        val installed = KNOWN.filter { installed(pm, it) }
        // Standard-App (vom Nutzer festgelegt) oder die einzige bekannte Navi-App
        val pkg = when {
            def != null && def != "android" && !def.contains("resolver") -> def
            installed.size == 1 -> installed[0]
            else -> null
        }
        if (pkg == null) {
            // Mehrere Apps ohne Standard: Android fragt („Immer“ merkt sich die Wahl)
            launch(ctx, geo)
            return
        }
        val src = srcLatLng(ctx)
        val tries = buildList {
            when {
                pkg == GMAPS -> add("google.navigation:q=$ll&mode=d")
                pkg == WAZE -> add("https://waze.com/ul?ll=$ll&navigate=yes")
                pkg == MAGIC -> add("magicearth://?drive_to&lat=${ll.substringBefore(',')}&lon=${ll.substringAfter(',')}&name=$label")
                pkg in OSMAND -> {
                    // OsmAnd: Navigation sofort starten (force=true)
                    add("osmand.api://navigate?dest_lat=${ll.substringBefore(',')}&dest_lon=${ll.substringAfter(',')}&dest_name=$label&profile=car&force=true")
                    add("google.navigation:q=$ll")
                }
                pkg in ORGANIC -> {
                    // Organic Maps: ohne Startpunkt startet die Navigation vom aktuellen Standort, sobald die Route steht
                    add("om://v2/nav?destination=$ll&mode=drive")
                    if (src != null) add("om://route?sll=$src&saddr=&dll=$ll&daddr=$label&type=vehicle")
                    add("google.navigation:q=$ll")
                }
                else -> add("google.navigation:q=$ll")
            }
        }
        for (u in tries) {
            val it = Intent(Intent.ACTION_VIEW, Uri.parse(u)).setPackage(pkg)
            if (resolves(pm, it)) { launch(ctx, it); return }
        }
        // allgemeiner Navigations-Befehl (von vielen Navi-Apps verstanden)
        val navi = Intent("android.intent.action.NAVIGATE", Uri.parse("geo:$ll?q=$ll($label)&mode=d&intent=navigation")).setPackage(pkg)
        if (resolves(pm, navi)) { launch(ctx, navi); return }
        val g = Intent(geo).setPackage(pkg)
        launch(ctx, if (resolves(pm, g)) g else geo)
    }

    private fun srcLatLng(ctx: Context): String? {
        val sp = ctx.getSharedPreferences("radarfix", Context.MODE_PRIVATE)
        val fresh = System.currentTimeMillis() - sp.getLong("at", 0L) < 20 * 60_000L
        val lat = if (fresh) sp.getFloat("lat", 0f).toDouble() else Prefs.lat
        val lng = if (fresh) sp.getFloat("lng", 0f).toDouble() else Prefs.lng
        if (lat == 0.0 && lng == 0.0) return null
        return String.format(Locale.US, "%.6f,%.6f", lat, lng)
    }

    private fun installed(pm: PackageManager, p: String) =
        try { pm.getPackageInfo(p, 0); true } catch (e: Exception) { false }

    private fun resolves(pm: PackageManager, i: Intent) =
        try { pm.resolveActivity(i, 0) != null } catch (e: Exception) { false }

    private fun launch(ctx: Context, i: Intent) {
        try {
            ctx.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
        }
    }
}
