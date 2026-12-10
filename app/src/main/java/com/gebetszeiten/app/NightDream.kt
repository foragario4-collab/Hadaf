package com.gebetszeiten.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.view.View
import kotlin.random.Random

/**
 * Hadaf-Nachtanzeige (Bildschirmschoner): riesiger Countdown bis zum nächsten Gebet,
 * schwarz und gedimmt. Der Inhalt wandert jede Minute ein Stück, damit sich nichts einbrennt.
 */
class NightDream : DreamService() {
    private val handler = Handler(Looper.getMainLooper())
    private var view: NightView? = null
    private val tick = object : Runnable {
        override fun run() {
            view?.invalidate()
            handler.postDelayed(this, 10_000L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Prefs.init(this)
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        val v = NightView(this)
        view = v
        setContentView(v)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        handler.post(tick)
    }

    override fun onDreamingStopped() {
        handler.removeCallbacks(tick)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(tick)
        view = null
        super.onDetachedFromWindow()
    }
}

/** Zeichnet die Nachtanzeige (wie im Entwurf). */
class NightView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private fun tf(w: Int) = Typeface.create(Typeface.DEFAULT, w, false)
    private val pClock = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8A8F9C.toInt(); textSize = 15 * sp; textAlign = Paint.Align.CENTER; typeface = tf(400) }
    private val pLab = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9A9FE0.toInt(); textSize = 15 * sp; textAlign = Paint.Align.CENTER; typeface = tf(600); letterSpacing = 0.14f }
    private val pBig = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE9E8FF.toInt(); textSize = 96 * sp; textAlign = Paint.Align.CENTER; typeface = tf(200); letterSpacing = -0.03f; fontFeatureSettings = "tnum" }
    private val pAt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8A8F9C.toInt(); textSize = 16 * sp; textAlign = Paint.Align.CENTER; typeface = tf(400); fontFeatureSettings = "tnum" }
    private val pNx = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5D6170.toInt(); textSize = 13 * sp; textAlign = Paint.Align.CENTER; typeface = tf(400) }
    private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1D1F2B.toInt() }
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6E6AD8.toInt() }

    // Gegen Einbrennen: Versatz wechselt jede Minute
    private var shiftMin = -1L
    private var dx = 0f
    private var dy = 0f

    init { setBackgroundColor(0xFF000000.toInt()) }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val now = System.currentTimeMillis()
        val minute = now / 60_000L
        if (minute != shiftMin) {
            shiftMin = minute
            dx = (Random.nextFloat() * 2f - 1f) * 14f * d
            dy = (Random.nextFloat() * 2f - 1f) * 22f * d
        }
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f + dx
        val chn = try { WidgetPainter.chain(now) } catch (e: Exception) { null } ?: return
        val next = chn.next
        val cur = chn.cur
        // Uhr oben
        c.drawText(Fmt.time(now), cx, 52f * d + dy * 0.3f - pClock.ascent(), pClock)
        // großer Countdown in der Mitte
        val lab = t("w_x_in", next.title).uppercase()
        val big = WidgetPainter.cd(next.at - now)
        pBig.textSize = 96 * sp
        while (pBig.measureText(big) > w * 0.9f && pBig.textSize > 40 * sp) pBig.textSize -= 4 * sp
        val bigH = -pBig.ascent()
        val block = -pLab.ascent() + 14f * d + bigH + 14f * d - pAt.ascent() + 26f * d + 4f * d
        var y = (h - block) / 2f + dy
        c.drawText(lab, cx, y - pLab.ascent(), pLab); y += -pLab.ascent() + 14f * d
        c.drawText(big, cx, y + bigH, pBig); y += bigH + 14f * d
        c.drawText(t("at_time", Fmt.time(next.at)), cx, y - pAt.ascent(), pAt); y += -pAt.ascent() + 26f * d
        // Balken vom laufenden bis zum nächsten Gebet
        val bw = 180f * d; val bh = 4f * d
        val r = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
        c.drawRoundRect(r, bh / 2f, bh / 2f, pTrack)
        val prog = ((now - cur.at).toFloat() / (next.at - cur.at).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (prog > 0f) c.drawRoundRect(RectF(r.left, r.top, r.left + bw * prog, r.bottom), bh / 2f, bh / 2f, pFill)
        // danach …
        val later = chn.ch.filter { it.at > next.at }.take(2)
        if (later.isNotEmpty()) {
            val txt = t("n_then", later[0].title, Fmt.time(later[0].at)) +
                (later.getOrNull(1)?.let { " · ${it.title} ${Fmt.time(it.at)}" } ?: "")
            c.drawText(txt, cx, h - 44f * d + dy * 0.3f, pNx)
        }
    }
}
