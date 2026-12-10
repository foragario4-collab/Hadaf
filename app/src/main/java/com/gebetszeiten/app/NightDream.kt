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
import kotlin.math.min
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

    /** Abstand/Größe wie im Entwurf: dort ist das Handy 270 px breit – alles wächst mit der Bildschirmbreite mit. */
    private fun base(top: Float, lh: Float, p: Paint): Float {
        val fm = p.fontMetrics
        return top + (lh - (fm.descent - fm.ascent)) / 2f - fm.ascent
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val now = System.currentTimeMillis()
        val w = width.toFloat(); val h = height.toFloat()
        val k = min(w, h * 270f / 560f) / 270f
        val minute = now / 60_000L
        if (minute != shiftMin) {
            shiftMin = minute
            dx = (Random.nextFloat() * 2f - 1f) * 6f * k
            dy = (Random.nextFloat() * 2f - 1f) * 12f * k
        }
        val cx = w / 2f + dx
        val chn = try { WidgetPainter.chain(now) } catch (e: Exception) { null } ?: return
        val next = chn.next
        val cur = chn.cur
        pClock.textSize = 15f * k
        pLab.textSize = 15f * k; pLab.letterSpacing = 2f / 15f
        pBig.textSize = 96f * k; pBig.letterSpacing = -3f / 96f
        pAt.textSize = 16f * k
        pNx.textSize = 13f * k
        // Uhr oben
        c.drawText(Fmt.time(now), cx, base(34f * k + dy * 0.3f, pClock.fontSpacing, pClock), pClock)
        // großer Countdown in der Mitte (Block senkrecht mittig)
        val lab = t("w_x_in", next.title).uppercase()
        // immer Stunden:Minuten wie im Entwurf (auch unter einer Stunde: „0:34“)
        val left = ((next.at - now + 59_999L) / 60_000L).coerceAtLeast(0)
        val big = "${left / 60}:${"%02d".format(left % 60)}"
        while (pBig.measureText(big) > w * 0.92f && pBig.textSize > 40f * k) pBig.textSize -= 2f * k
        val lhL = pLab.fontSpacing; val lhB = pBig.textSize; val lhA = pAt.fontSpacing
        val bh = 4f * k
        val total = lhL + lhB + 6f * k + lhA + 22f * k + bh
        var y = (h - total) / 2f + dy
        c.drawText(lab, cx, base(y, lhL, pLab), pLab); y += lhL
        c.drawText(big, cx, base(y, lhB, pBig), pBig); y += lhB + 6f * k
        c.drawText(t("at_time", Fmt.time(next.at)), cx, base(y, lhA, pAt), pAt); y += lhA + 22f * k
        // Balken vom laufenden bis zum nächsten Gebet
        val bw = 180f * k
        val r = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
        c.drawRoundRect(r, bh / 2f, bh / 2f, pTrack)
        val prog = ((now - cur.at).toFloat() / (next.at - cur.at).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (prog > 0f) c.drawRoundRect(RectF(r.left, r.top, r.left + bw * prog, r.bottom), bh / 2f, bh / 2f, pFill)
        // danach …
        val later = chn.ch.filter { it.at > next.at }.take(2)
        if (later.isNotEmpty()) {
            val txt = t("n_then", later[0].title, Fmt.time(later[0].at)) +
                (later.getOrNull(1)?.let { " · ${it.title} ${Fmt.time(it.at)}" } ?: "")
            while (pNx.measureText(txt) > w * 0.9f && pNx.textSize > 9f * k) pNx.textSize -= 0.5f * k
            c.drawText(txt, cx, h - 40f * k + dy * 0.3f - pNx.fontMetrics.descent, pNx)
        }
    }
}
