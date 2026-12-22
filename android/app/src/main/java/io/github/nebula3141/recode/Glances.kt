package io.github.nebula3141.recode

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// How many sessions need you, on the home screen and in Quick Settings. Both show the last
// known numbers and when they are from; they are live while ReCode is connected (on screen,
// or with notifications on) and otherwise refresh every half hour or when tapped.
object Glances {
    fun changed(ctx: Context) {
        val m = AppWidgetManager.getInstance(ctx) ?: return
        val ids = m.getAppWidgetIds(ComponentName(ctx, StatusWidget::class.java))
        if (ids.isNotEmpty()) StatusWidget.draw(ctx, m, ids)
        TileService.requestListeningState(ctx, ComponentName(ctx, StatusTile::class.java))
    }

    fun headline(g: Glance?): String = when {
        Repo.pairing.value == null -> "Not paired"
        g == null -> "No status yet"
        g.waiting > 0 -> if (g.waiting == 1) "1 needs you" else "${g.waiting} need you"
        g.working > 0 -> "${g.working} working"
        else -> "All quiet"
    }
}

class StatusWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) { draw(ctx, m, ids); look(ctx) }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == REFRESH) look(ctx)
    }

    private fun look(ctx: Context) {
        val done = goAsync() ?: return
        Repo.scope.launch {
            try {
                val ok = Repo.peek()
                val m = AppWidgetManager.getInstance(ctx)
                draw(ctx, m, m.getAppWidgetIds(ComponentName(ctx, StatusWidget::class.java)), offline = !ok)
            } finally { done.finish() }
        }
    }

    companion object {
        private const val REFRESH = "io.github.nebula3141.recode.REFRESH_WIDGET"

        fun draw(ctx: Context, m: AppWidgetManager, ids: IntArray, offline: Boolean = false) {
            val g = Repo.readGlance()
            val v = RemoteViews(ctx.packageName, R.layout.widget_status)
            v.setTextViewText(R.id.w_head, Glances.headline(g))
            v.setTextColor(R.id.w_head, ctx.getColor(if ((g?.waiting ?: 0) > 0 && Repo.pairing.value != null) R.color.w_wait else R.color.w_text))
            val time = g?.let { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.at)) }
            v.setTextViewText(R.id.w_sub, when {
                Repo.pairing.value == null -> "Open ReCode to pair"
                g == null -> "Tap to refresh"
                offline -> "PC not reachable · as of $time"
                g.waiting > 0 && g.working > 0 -> "${g.working} working · $time"
                else -> "${g.pc} · $time"
            })
            // Titles say what you're working on, so they're only here if turned on in Settings.
            val titles = if (Repo.prefs.widgetTitles) g?.titles.orEmpty().joinToString("\n") else ""
            v.setTextViewText(R.id.w_titles, titles)
            v.setViewVisibility(R.id.w_titles, if (titles.isEmpty()) View.GONE else View.VISIBLE)
            v.setOnClickPendingIntent(R.id.w_root, Notifier.openIntent(ctx, screen = "home"))
            v.setOnClickPendingIntent(R.id.w_new, Notifier.openIntent(ctx, screen = "new"))
            v.setOnClickPendingIntent(R.id.w_refresh, PendingIntent.getBroadcast(ctx, 0, Intent(ctx, StatusWidget::class.java).setAction(REFRESH), PendingIntent.FLAG_IMMUTABLE))
            m.updateAppWidget(ids, v)
        }
    }
}

class StatusTile : TileService() {
    private fun draw() {
        val t = qsTile ?: return
        val g = Repo.readGlance()
        t.label = "ReCode"
        t.subtitle = Glances.headline(g)
        t.state = when { Repo.pairing.value == null -> Tile.STATE_UNAVAILABLE; (g?.waiting ?: 0) > 0 -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
        t.updateTile()
    }

    override fun onStartListening() { draw(); Repo.scope.launch { if (Repo.peek()) draw() } }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    override fun onClick() {
        val pi = Notifier.openIntent(this, screen = "home")
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(pi)
        else startActivityAndCollapse(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Notifier.EXTRA_SCREEN, "home"))
    }
}
