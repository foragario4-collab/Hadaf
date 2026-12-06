package com.gebetszeiten.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/** Liefert die Karten für den Widget-Stapel: jede Karte ist ein fertig gezeichnetes Widget. */
class StackService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(
        applicationContext,
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0),
        intent.getBooleanExtra("slim", false)
    )

    private class Card(val kind: Int, val bmp: Bitmap, val fav: WidgetPainter.Fav?, val hit: RectF?)

    private class Factory(val ctx: Context, val id: Int, val slim: Boolean) : RemoteViewsFactory {
        @Volatile private var cards: List<Card> = emptyList()

        override fun onCreate() {}
        override fun onDestroy() { cards = emptyList() }

        override fun onDataSetChanged() {
            Prefs.init(ctx)
            Widgets.mark(ctx, "stack")
            val mgr = AppWidgetManager.getInstance(ctx)
            val g = Widgets.stackGeom(mgr, id, slim)
            val wDp = g[2].toInt(); val hDp = g[3].toInt()
            val now = System.currentTimeMillis()
            val kinds = Prefs.stackKinds(slim)
            cards = kinds.mapIndexedNotNull { i, k ->
                try {
                    val (b, f, h) = Widgets.paint(ctx, k, wDp, hDp, null, now, i to kinds.size, square = android.os.Build.VERSION.SDK_INT >= 31)
                    Card(k, b, f, h)
                } catch (e: Throwable) { null }
            }
        }

        /**
         * Der Kartenstapel braucht zum Endlos-Wischen mindestens 5–6 Karten (sonst bleibt er nach der letzten leer).
         * Darum werden die Widgets bei Bedarf wiederholt: 1, 2, 3, 1, 2, 3 …
         */
        override fun getCount(): Int {
            val n = cards.size
            return if (n < 2) n else ((6 + n - 1) / n) * n
        }

        override fun getViewAt(position: Int): RemoteViews {
            // Hochwischen soll zum nächsten Widget gehen (der Kartenstapel zählt andersherum)
            val n = cards.size
            val c = cards.getOrNull(if (n == 0) 0 else ((-position) % n + n) % n) ?: return RemoteViews(ctx.packageName, R.layout.widget_stack_item)
            val v = RemoteViews(ctx.packageName, R.layout.widget_stack_item)
            v.setImageViewBitmap(R.id.item_img, c.bmp)
            v.setContentDescription(R.id.item_img, Widgets.describe(c.kind, System.currentTimeMillis()))
            v.setOnClickFillInIntent(R.id.item_root, Intent())
            Widgets.placeHit(v, R.id.item_hit, c.hit)
            if (c.hit != null && c.fav != null) {
                v.setOnClickFillInIntent(R.id.item_hit, Intent()
                    .putExtra("lat", c.fav.lat ?: 0.0).putExtra("lng", c.fav.lng ?: 0.0).putExtra("name", c.fav.name))
            }
            return v
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = true
    }
}
