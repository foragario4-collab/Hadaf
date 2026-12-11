package com.gebetszeiten.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Ruhiger Himmel „Ambient + Glas“: dunkler Farbverlauf nach Tageszeit und Wetter,
 * ein weiches Licht (Sonne/Mond), langsam wandernde Helligkeit.
 * Nur wenn es wirklich regnet/schneit/gewittert: Tropfen am Glas, wenige Flocken, sanftes Aufhellen.
 * Gemeinsam für App (jedes Bild) und Widgets (Standbild).
 */
internal object Ambient {
    private val pBase = Paint()
    private val pGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }

    // feste Zufallswerte (gleiches Muster bei jedem Bild)
    private val rnd = java.util.Random(11)
    private val stars = Array(46) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat() * 0.62f, 0.5f + rnd.nextFloat() * 0.9f, rnd.nextFloat() * 6.28f) }
    private val drops = Array(64) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat()) }
    private val flakes = Array(60) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat() * 6.28f, rnd.nextFloat()) }

    private fun c(a: FloatArray, alpha: Float = 1f) = Color.argb(
        (alpha * 255).toInt().coerceIn(0, 255),
        (a[0] * 255).toInt().coerceIn(0, 255), (a[1] * 255).toInt().coerceIn(0, 255), (a[2] * 255).toInt().coerceIn(0, 255)
    )

    /**
     * Zeichnet den Himmel. [t] Sekunden (Animation), [u] Pixel pro dp, [flash] 0..1 Gewitter-Aufhellen.
     * [glassFx] = Tropfen/Flocken zeichnen (in der App animiert, im Widget als Standbild).
     */
    fun draw(cv: Canvas, w: Float, h: Float, st: SkyState, t: Float, u: Float, flash: Float = 0f, glassFx: Boolean = true) {
        if (w <= 0f || h <= 0f) return
        // 1) Grundverlauf
        pBase.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(c(st.top), c(st.mid), c(st.hor)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, pBase)

        val big = max(w, h)
        // 2) Licht: Sonne (warm) oder Mond (kühl), weich und gedämpft
        if (st.sunVis > 0.02f) {
            val x = (st.sunX * w).coerceIn(-0.1f * w, 1.1f * w)
            val y = ((1f - st.sunY) * h * 0.55f).coerceIn(-0.2f * h, 0.7f * h)
            val a = 0.30f * st.sunVis * (0.6f + 0.4f * st.sunLow)
            glow(cv, w, h, x, y, big * 0.75f, st.sunCol, a)
        }
        if (st.moonVis > 0.02f) {
            val x = st.moonX * w
            val y = ((1f - st.moonY) * h * 0.5f).coerceIn(0f, 0.6f * h)
            glow(cv, w, h, x, y, big * 0.55f, floatArrayOf(0.62f, 0.68f, 0.9f), 0.16f * st.moonVis)
        }
        // 3) langsam wandernde Helligkeit (ein großer, weicher Fleck, ca. 2 Minuten pro Runde)
        val ph = (t / 120f) * 2f * PI.toFloat()
        val bx = w * (0.75f + 0.18f * sin(ph))
        val by = h * (0.82f + 0.08f * cos(ph * 0.7f))
        val blob = if (st.night) floatArrayOf(0.30f, 0.24f, 0.50f) else mixC(st.mid, floatArrayOf(0.8f, 0.82f, 0.9f), 0.3f)
        glow(cv, w, h, bx, by, big * 0.6f, blob, if (st.cloud > 0.5f) 0.16f else 0.22f)
        if (st.cloud > 0.5f) {
            val cx = w * (0.3f + 0.2f * sin(ph * 0.6f + 1.3f)); val cy = h * (0.18f + 0.05f * sin(ph))
            glow(cv, w, h, cx, cy, big * 0.55f, floatArrayOf(0.62f, 0.66f, 0.74f), 0.12f * st.cloud)
        }
        // 4) Nebel: heller Schleier von unten
        if (st.fog > 0.05f) {
            pGlow.shader = LinearGradient(0f, h * 0.35f, 0f, h, Color.argb(0, 170, 176, 188), Color.argb((70 * st.fog).toInt(), 170, 176, 188), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, pGlow)
        }
        // 5) Sterne (nur klar und dunkel)
        if (st.stars > 0.03f) {
            for (s in stars) {
                val tw = 0.6f + 0.4f * sin(t * (0.8f + s[2]) + s[3])
                pDot.shader = null
                pDot.color = Color.argb((st.stars * tw * 150).toInt().coerceIn(0, 255), 255, 255, 255)
                cv.drawCircle(s[0] * w, s[1] * h, s[2] * 0.9f * u, pDot)
            }
        }
        if (glassFx) {
            if (st.rain > 0.02f) drops(cv, w, h, st.rain, t, u)
            if (st.snow > 0.02f) flakes(cv, w, h, st.snow, t, u)
        }
        // 6) Gewitter: sanftes Aufhellen (kein greller Blitz)
        if (flash > 0.02f) cv.drawColor(Color.argb((flash * 38).toInt().coerceIn(0, 255), 196, 186, 255))
    }

    private fun glow(cv: Canvas, w: Float, h: Float, x: Float, y: Float, r: Float, col: FloatArray, a: Float) {
        if (a <= 0.005f || r <= 1f) return
        pGlow.shader = RadialGradient(x, y, r, intArrayOf(c(col, a), c(col, a * 0.35f), c(col, 0f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, pGlow)
    }

    /** Tropfen am Glas: Menge nach Regenstärke, einige rinnen langsam herunter. */
    private fun drops(cv: Canvas, w: Float, h: Float, rain: Float, t: Float, u: Float) {
        val n = (8 + 56 * min(1f, rain)).toInt().coerceAtMost(drops.size)
        for (i in 0 until n) {
            val d = drops[i]
            val r = (1.4f + d[2] * d[2] * 3.6f) * u
            val x = d[0] * w
            var y = d[1] * h
            val runs = d[3] > 0.78f
            if (runs) {
                val speed = (10f + d[2] * 26f) * u
                val trail = h + 40f * u
                y = ((d[1] * h + t * speed) % trail) - 20f * u
                // feine Spur darüber
                pLine.shader = null
                pLine.strokeWidth = r * 0.55f
                pLine.color = Color.argb(26, 255, 255, 255)
                cv.drawLine(x, y - r * 9f, x, y - r * 1.2f, pLine)
            } else {
                // ruhende Tropfen erscheinen und verschwinden ganz langsam
                val life = 0.5f + 0.5f * sin(t * 0.25f + d[3] * 20f)
                if (life < 0.15f) continue
            }
            // Körper (Milchglas-hell), feiner Rand, Lichtpunkt oben links
            pDot.shader = null
            pDot.color = Color.argb(34, 255, 255, 255)
            cv.drawCircle(x, y, r, pDot)
            pLine.shader = null
            pLine.strokeWidth = max(0.6f, 0.5f * u)
            pLine.color = Color.argb(40, 255, 255, 255)
            cv.drawCircle(x, y, r, pLine)
            pDot.color = Color.argb(110, 255, 255, 255)
            cv.drawCircle(x - r * 0.35f, y - r * 0.4f, max(0.6f * u, r * 0.22f), pDot)
        }
    }

    /** Wenige, weiche Flocken, langsam und leicht schwankend. */
    private fun flakes(cv: Canvas, w: Float, h: Float, snow: Float, t: Float, u: Float) {
        val n = (14 + 46 * min(1f, snow)).toInt().coerceAtMost(flakes.size)
        pDot.shader = null
        for (i in 0 until n) {
            val f = flakes[i]
            val depth = f[3]
            val y = (f[1] * h + t * h * (0.015f + depth * 0.03f)) % h
            val x = f[0] * w + sin(t * 0.45f + f[2]) * (5f + depth * 8f) * u
            pDot.color = Color.argb((70 + depth * 90).toInt(), 255, 255, 255)
            cv.drawCircle(x, y, (0.9f + depth * 1.6f) * u, pDot)
        }
    }

    /** Standbild für Widgets. */
    fun bitmap(w: Int, h: Int, st: SkyState, now: Long, u: Float): Bitmap {
        val b = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
        draw(Canvas(b), w.toFloat(), h.toFloat(), st, (now / 1000L % 3600L).toFloat(), u)
        return b
    }
}
