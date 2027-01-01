package com.gebetszeiten.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf

object Prefs {
    private lateinit var store: SharedPreferences

    /** Wird bei jeder Änderung hochgezählt, damit die Oberfläche neu zeichnet. */
    val version = mutableIntStateOf(0)

    /**
     * Jeder Lesezugriff liest auch [version] mit. Dadurch zeichnet sich jede Stelle,
     * die eine Einstellung anzeigt, sofort neu, sobald sich etwas ändert.
     */
    private val sp: SharedPreferences
        get() {
            version.intValue
            return store
        }

    fun init(ctx: Context) {
        if (!::store.isInitialized) {
            store = ctx.applicationContext.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)
        }
        I18n.init(ctx)
        WebText.app = ctx.applicationContext
    }

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        val e = store.edit()
        e.block()
        e.apply()
        version.intValue = version.intValue + 1
    }

    var lang: Lang
        get() = Lang.of(sp.getString("lang", Lang.device().code)!!)
        set(v) = edit { putString("lang", v.code) }
    var setupDone: Boolean
        get() = sp.getBoolean("setupDone", false)
        set(v) = edit { putBoolean("setupDone", v) }

    var lat: Double
        get() = sp.getString("lat", "48.2082")!!.toDouble()
        set(v) = edit { putString("lat", v.toString()) }
    var lng: Double
        get() = sp.getString("lng", "16.3738")!!.toDouble()
        set(v) = edit { putString("lng", v.toString()) }
    var place: String
        get() = sp.getString("place", "Wien")!!
        set(v) = edit { putString("place", v) }
    var autoLoc: Boolean
        get() = sp.getBoolean("autoLoc", false)
        set(v) = edit { putBoolean("autoLoc", v) }

    var method: String
        get() = sp.getString("method", "isna")!!
        set(v) = edit { putString("method", v) }
    var customFajr: Float
        get() = sp.getFloat("customFajr", 18f)
        set(v) = edit { putFloat("customFajr", v) }
    var customIsha: Float
        get() = sp.getFloat("customIsha", 17f)
        set(v) = edit { putFloat("customIsha", v) }
    /** 1 = Standard (Schafii, Maliki, Hanbali), 2 = Hanafi */
    var asr: Int
        get() = sp.getInt("asr", 1)
        set(v) = edit { putInt("asr", v) }
    /** angle, middle, seventh */
    var highLat: String
        get() = sp.getString("highLat", "angle")!!
        set(v) = edit { putString("highLat", v) }
    /** fajr = Maghrib bis Fajr, sunrise = Maghrib bis Sonnenaufgang */
    var midnightMode: String
        get() = sp.getString("midnightMode", "fajr")!!
        set(v) = edit { putString("midnightMode", v) }

    fun offset(k: Kind): Int = sp.getInt("off_${k.name}", 0)
    fun setOffset(k: Kind, v: Int) = edit { putInt("off_${k.name}", v) }

    /** 0 = aus, 1 = Mitteilung mit Ton, 2 = Adhan */
    fun mode(k: Kind): Int = sp.getInt("mode_${k.name}", if (k.prayer) 1 else 0)
    fun setMode(k: Kind, v: Int) = edit { putInt("mode_${k.name}", v) }

    /** Neue Versionen automatisch im Hintergrund installieren */
    var autoUpdate: Boolean
        get() = sp.getBoolean("autoUpdate", true)
        set(v) = edit { putBoolean("autoUpdate", v) }

    /** Widgets „Nächste Moschee“ folgen dem Live-Standort (braucht „Standort immer erlauben“) */
    var widgetLiveLoc: Boolean
        get() = sp.getBoolean("widgetLiveLoc", true)
        set(v) = edit { putBoolean("widgetLiveLoc", v) }

    /** Live-Mitteilung mit großer Zeit (eigenes Layout, dafür kein Live-Chip) */
    var bigNotif: Boolean
        get() = sp.getBoolean("bigNotif", true)
        set(v) = edit { putBoolean("bigNotif", v) }

    /** Helligkeit der Always-on-Seite in Prozent (10–100): bis 50 % wird die Schrift dunkler, darüber der Bildschirm heller */
    var aodLevel: Int
        get() = sp.getInt("aodLevel", 40)
        set(v) = edit { putInt("aodLevel", v.coerceIn(5, 100)) }

    /** Eigene Always-on-Anzeige mit großer Zeit, wenn der Bildschirm ausgeht */
    var bigAod: Boolean
        get() = sp.getBoolean("bigAod", true)
        set(v) = edit { putBoolean("bigAod", v) }

    /** Stapel-Widget: zuletzt gezeigte Karte behalten (nicht beim Sperren auf die erste springen) */
    var stackKeep: Boolean
        get() = sp.getBoolean("stackKeep", true)
        set(v) = edit { putBoolean("stackKeep", v) }

    /** Statusleiste: 0 = Pille (Live-Update), 1 = Text-Symbol ohne Pille */
    var pillStyle: Int
        get() = sp.getInt("pillStyle", 1)
        set(v) = edit { putInt("pillStyle", v) }

    /** Zeitpunkt des zuletzt mit „Gebetet ✓“ abgehakten Gebets */
    var prayedAt: Long
        get() = sp.getLong("prayedAt", 0L)
        set(v) = edit { putLong("prayedAt", v) }

    /** Inhalt der Widget-Stapel (Widget-Arten, Reihenfolge wie Widgets.STACK_BIG / STACK_SLIM) */
    fun stackKinds(slim: Boolean): List<Int> {
        val all = if (slim) Widgets.STACK_SLIM else Widgets.STACK_BIG
        val def = if (slim) "9,3,7" else "8,5,4"
        val set = (sp.getString(if (slim) "stackSlim" else "stackBig", def) ?: def).split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        return all.filter { it in set }
    }

    fun setStackKind(slim: Boolean, kind: Int, on: Boolean) {
        val cur = stackKinds(slim).toMutableSet()
        if (on) cur += kind else cur -= kind
        edit { putString(if (slim) "stackSlim" else "stackBig", cur.joinToString(",")) }
    }

    /** „Meine Moschee“-Karte auf „Heute“ zeigen */
    var showFav: Boolean
        get() = sp.getBoolean("showFav", true)
        set(v) = edit { putBoolean("showFav", v) }

    var reminder: Int
        get() = sp.getInt("reminder", 15)
        set(v) = edit { putInt("reminder", v) }

    /** Eigene Erinnerung nur für dieses Gebet (Minuten, 0 = aus) oder -1 = wie bei allen. */
    fun reminderOwn(k: Kind): Int = sp.getInt("rem_${k.name}", -1)
    fun setReminderOwn(k: Kind, v: Int) = edit { if (v < 0) remove("rem_${k.name}") else putInt("rem_${k.name}", v) }

    /** Erinnerung, die für dieses Gebet wirklich gilt. Die allgemeine Erinnerung gilt nur für die 5 Gebete. */
    fun reminderFor(k: Kind): Int = reminderOwn(k).let { if (it >= 0) it else if (k.prayer) reminder else 0 }

    // ---------- Gebetswecker (je Gebet) ----------
    fun weckerOn(k: Kind): Boolean = sp.getBoolean("wk_on_${k.name}", false)
    fun setWeckerOn(k: Kind, v: Boolean) = edit { putBoolean("wk_on_${k.name}", v) }

    /** Weckzeiten als „Bezug:Minuten“, z. B. „2:50,1:10“ */
    fun weckerStarts(k: Kind): List<WeckStart> {
        val l = (sp.getString("wk_list_${k.name}", null) ?: "").split(',').mapNotNull { e ->
            val b = e.substringBefore(':').toIntOrNull()
            val m = e.substringAfter(':', "").toIntOrNull()
            if (b != null && b in 0..2 && m != null && m in 0..240) WeckStart(b, m) else null
        }
        return l.ifEmpty { listOf(WeckStart(2, if (k == Kind.FAJR) 50 else 30)) }
    }
    fun setWeckerStarts(k: Kind, l: List<WeckStart>) = edit { putString("wk_list_${k.name}", l.joinToString(",") { "${it.base}:${it.min}" }) }

    fun weckerStep(k: Kind): Int = sp.getInt("wk_step_${k.name}", 10)
    fun setWeckerStep(k: Kind, v: Int) = edit { putInt("wk_step_${k.name}", v) }
    fun weckerTone(k: Kind): String {
        return weckerToneOwn(k) ?: weckerToneAll
    }
    private fun usable(id: String) = if (id == "adhan" && adhanUri == null && fajrAdhanUri == null) "alarm" else id

    /** Allgemeiner Weckton; gilt für jedes Gebet ohne eigenen Ton. */
    var weckerToneAll: String
        get() = usable(sp.getString("wk_tone_all", null) ?: "adhan")
        set(v) = edit { putString("wk_tone_all", v) }

    /** Eigener Weckton dieses Gebets oder null = wie allgemein. */
    fun weckerToneOwn(k: Kind): String? = sp.getString("wk_tone_${k.name}", null)?.let { usable(it) }
    fun setWeckerToneOwn(k: Kind, v: String?) = edit { if (v == null) remove("wk_tone_${k.name}") else putString("wk_tone_${k.name}", v) }

    /** Eigene Lautstärke dieses Gebets oder -1 = wie allgemein. */
    fun weckerVolOwn(k: Kind): Int = sp.getInt("wk_volume_${k.name}", -1)
    fun setWeckerVolOwn(k: Kind, v: Int) = edit { if (v < 0) remove("wk_volume_${k.name}") else putInt("wk_volume_${k.name}", v.coerceIn(10, 100)) }
    fun weckerVolFor(k: Kind): Int = weckerVolOwn(k).let { if (it >= 0) it else weckerVol }
    fun weckerVib(k: Kind): Boolean = sp.getBoolean("wk_vib_${k.name}", true)
    fun setWeckerVib(k: Kind, v: Boolean) = edit { putBoolean("wk_vib_${k.name}", v) }

    /** Beginn des Gebets, für das zuletzt „Ich bin wach“ gedrückt wurde */
    fun weckerDone(k: Kind): Long = sp.getLong("wk_done_${k.name}", 0L)
    fun setWeckerDone(k: Kind, v: Long) = edit { putLong("wk_done_${k.name}", v) }

    /** Beginn des Gebets, das zuletzt als gebetet abgehakt wurde */
    fun prayedOf(k: Kind): Long = sp.getLong("prayed_${k.name}", 0L)
    fun setPrayedOf(k: Kind, v: Long) = edit { putLong("prayed_${k.name}", v) }

    /** Allgemeine Lautstärke der Gebetswecker in Prozent, unabhängig von der des Handys */
    var weckerVol: Int
        get() = sp.getInt("wk_volume", 80)
        set(v) = edit { putInt("wk_volume", v.coerceIn(10, 100)) }

    /** Geplante Läut-Zeiten (Zeit|Gebet), zum Abhaken */
    var weckerPlan: String
        get() = sp.getString("wk_plan", null) ?: ""
        set(v) = edit { putString("wk_plan", v) }

    /** Verlauf der letzten Läut-Zeiten (Zeit|Gebet|wodurch still) */
    var weckerLog: String
        get() = sp.getString("wk_log", null) ?: ""
        set(v) = edit { putString("wk_log", v) }

    /** Zuletzt geläutete Weckzeit */
    var weckerLast: Long
        get() = sp.getLong("wk_last", 0L)
        set(v) = edit { putLong("wk_last", v) }

    var live: Boolean
        get() = sp.getBoolean("live", true)
        set(v) = edit { putBoolean("live", v) }
    var liveMin: Int
        get() = sp.getInt("liveMin", 30)
        set(v) = edit { putInt("liveMin", v) }

    var adhanUri: String?
        get() = sp.getString("adhanUri", null)
        set(v) = edit { putString("adhanUri", v) }
    var adhanName: String?
        get() = sp.getString("adhanName", null)
        set(v) = edit { putString("adhanName", v) }
    var fajrAdhanUri: String?
        get() = sp.getString("fajrAdhanUri", null)
        set(v) = edit { putString("fajrAdhanUri", v) }
    var fajrAdhanName: String?
        get() = sp.getString("fajrAdhanName", null)
        set(v) = edit { putString("fajrAdhanName", v) }

    /** 0 = automatisch, 1 = hell, 2 = dunkel */
    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) = edit { putInt("theme", v) }
    var hijriAdj: Int
        get() = sp.getInt("hijriAdj", 0)
        set(v) = edit { putInt("hijriAdj", v) }
    var use24: Boolean
        get() = sp.getBoolean("use24", true)
        set(v) = edit { putBoolean("use24", v) }

    var wSunrise: Boolean
        get() = sp.getBoolean("wSunrise", true)
        set(v) = edit { putBoolean("wSunrise", v) }
    var wMidnight: Boolean
        get() = sp.getBoolean("wMidnight", true)
        set(v) = edit { putBoolean("wMidnight", v) }
    var wThird: Boolean
        get() = sp.getBoolean("wThird", true)
        set(v) = edit { putBoolean("wThird", v) }

    /** 0 = Hijri, 1 = Gregorianisch, 2 = beides */
    var dateMode: Int
        get() = sp.getInt("dateMode", 2)
        set(v) = edit { putInt("dateMode", v) }

    var radar: Boolean
        get() = sp.getBoolean("radar", false)
        set(v) = edit { putBoolean("radar", v) }
    /** Beim Fahren das Live-Radar automatisch ein- und danach wieder ausschalten */
    var radarAuto: Boolean
        get() = sp.getBoolean("radarAuto", true)
        set(v) = edit { putBoolean("radarAuto", v) }
    /** Läuft das Radar gerade, weil es automatisch eingeschaltet wurde? (dann schaltet es sich nach der Fahrt aus) */
    var radarByAuto: Boolean
        get() = store.getBoolean("radarByAuto", false)
        set(v) { store.edit().putBoolean("radarByAuto", v).apply() }
    var radarRadius: Int
        get() = sp.getInt("radarRadius", 1500)
        set(v) = edit { putInt("radarRadius", v) }
    var radarAlertKey: String
        get() = sp.getString("radarAlertKey", "")!!
        set(v) {
            store.edit().putString("radarAlertKey", v).apply()
        }

    /** 0 = Auto, 1 = zu Fuß */
    var travelMode: Int
        get() = sp.getInt("travelMode", 0)
        set(v) = edit { putInt("travelMode", v) }
    /** 0 = nach Nähe, 1 = nach Iqamah */
    var sortMode: Int
        get() = sp.getInt("sortMode", 0)
        set(v) = edit { putInt("sortMode", v) }

    /** „Nach Nähe“: 0 = nach Zeit (Fahr-/Gehzeit), 1 = nach km */
    var nearBy: Int
        get() = sp.getInt("nearBy", 0)
        set(v) = edit { putInt("nearBy", v) }

    /** 0 = runder Kompass, 1 = eckige Leiste mit Karte */
    var compassStyle: Int
        get() = sp.getInt("compassStyle", 0)
        set(v) = edit { putInt("compassStyle", v) }

    /** Live-Anzeige oben dauerhaft (bis zum nächsten Gebet), unabhängig vom Radar */
    var liveAlways: Boolean
        get() = sp.getBoolean("liveAlways", true)
        set(v) = edit { putBoolean("liveAlways", v) }
    /** 0 = Restzeit (1:12), 1 = Uhrzeit (14:01) */
    var chipMode: Int
        get() = sp.getInt("chipMode", 0)
        set(v) = edit { putInt("chipMode", v) }

    /** Ausgeblendete Moscheen/Orte (IDs) */
    var hiddenIds: Set<String>
        get() = sp.getStringSet("hiddenIds", emptySet())?.toSet() ?: emptySet()
        set(v) = edit { putStringSet("hiddenIds", HashSet(v)) }

    fun hide(id: String) {
        hiddenIds = hiddenIds + id
    }

    var showMosques: Boolean
        get() = sp.getBoolean("showMosques", true)
        set(v) = edit { putBoolean("showMosques", v) }
    var showPrayer: Boolean
        get() = sp.getBoolean("showPrayer", true)
        set(v) = edit { putBoolean("showPrayer", v) }
    var showWudu: Boolean
        get() = sp.getBoolean("showWudu", true)
        set(v) = edit { putBoolean("showWudu", v) }

    /** Gewählter Ton für Gebets-Mitteilungen */
    var tone: String
        get() = sp.getString("tone", "ton_gong") ?: "ton_gong"
        set(v) = edit { putString("tone", v) }

    /** Vereine aus der Islam-Landkarte zeigen (standardmäßig aus – enthält auch Orte ohne Gebetsmöglichkeit) */
    var useLandkarte: Boolean
        get() = sp.getBoolean("useLandkarte", false)
        set(v) = edit { putBoolean("useLandkarte", v) }

    var radarExplained: Boolean
        get() = sp.getBoolean("radarExplained", false)
        set(v) = edit { putBoolean("radarExplained", v) }

    /** „Meine Moschee“ (ID) für die Startseite */
    var favId: String
        get() = sp.getString("favId", "") ?: ""
        set(v) = edit { putString("favId", v) }

    /** Letzte echte GPS-Position (auch wenn „Automatisch“ aus ist) */
    var lastGpsLat: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong("lastGpsLat", java.lang.Double.doubleToRawLongBits(0.0)))
        set(v) = edit { putLong("lastGpsLat", java.lang.Double.doubleToRawLongBits(v)) }
    var lastGpsLng: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong("lastGpsLng", java.lang.Double.doubleToRawLongBits(0.0)))
        set(v) = edit { putLong("lastGpsLng", java.lang.Double.doubleToRawLongBits(v)) }
    var lastGpsAt: Long
        get() = sp.getLong("lastGpsAt", 0L)
        set(v) = edit { putLong("lastGpsAt", v) }

    /** Live-Radar-Mitteilung im eigenen Design (Kacheln, Route-Knopf) statt Standard mit Zeit in der Statusleiste */
    var notifDesign: Boolean
        get() = sp.getBoolean("notifDesign", true)
        set(v) = edit { putBoolean("notifDesign", v) }

    /** Lebender Himmel: 0 aus, 1 sparsam (Standard), 2 voll */
    var skyQuality: Int
        get() = sp.getInt("skyQuality", 2)
        set(v) = edit { putInt("skyQuality", v) }

    var lastHandled: Long
        get() = sp.getLong("lastHandled", 0L)
        set(v) {
            store.edit().putLong("lastHandled", v).apply()
        }
}
