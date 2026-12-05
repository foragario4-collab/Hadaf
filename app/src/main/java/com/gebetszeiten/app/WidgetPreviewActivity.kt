package com.gebetszeiten.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Interne Seite (nicht von außen startbar): zeigt alle Widgets als Bilder untereinander.
 * Nur für die automatischen Screenshots auf dem virtuellen Handy gedacht.
 * Extra „kinds“ (z. B. "8,5") wählt die Widgets aus.
 */
class WidgetPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val kinds = (intent.getStringExtra("kinds") ?: "8,9,5,4,1,2,3,7,6").split(",").mapNotNull { it.trim().toIntOrNull() }
        val stack = intent.getBooleanExtra("stack", false)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 140, 24, 40) }
        val d = resources.displayMetrics.density
        Thread {
            val bmps = kinds.map { k ->
                val (w, h) = when (k) { 1, 2 -> 170 to 170; 3, 7, 9 -> 360 to 80; 6 -> 360 to 380; 8 -> 360 to 190; else -> 360 to 170 }
                Triple(k, w, Widgets.render(this, k, w, h, if (stack) (kinds.indexOf(k) to kinds.size) else null)) to h
            }
            runOnUiThread {
                for ((t, h) in bmps) {
                    val iv = ImageView(this)
                    iv.setImageBitmap(t.third)
                    val lp = LinearLayout.LayoutParams((t.second * d).toInt(), (h * d).toInt())
                    lp.bottomMargin = (14 * d).toInt()
                    col.addView(iv, lp)
                }
            }
        }.start()
        val sv = ScrollView(this)
        sv.setBackgroundColor(Color.rgb(90, 120, 175))
        sv.addView(col)
        setContentView(sv)
    }
}
