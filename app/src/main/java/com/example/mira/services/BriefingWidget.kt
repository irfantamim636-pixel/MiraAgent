package com.example.mira.services

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.mira.R
import com.example.mira.core.Prefs
import com.example.mira.core.t
import com.example.mira.data.Briefing
import com.example.mira.ui.MainActivity

class BriefingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context, manager, ids)

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, BriefingWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val views = RemoteViews(context.packageName, R.layout.widget_briefing)
            views.setTextViewText(R.id.widget_title, t("Mira briefing", "মিরা ব্রিফিং", "मीरा ब्रीफिंग"))
            views.setTextViewText(R.id.widget_body, Briefing.build(Prefs.language))
            views.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(ids, views)
        }
    }
}
