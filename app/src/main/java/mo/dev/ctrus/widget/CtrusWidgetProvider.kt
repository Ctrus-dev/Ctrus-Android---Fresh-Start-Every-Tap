package mo.dev.ctrus.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import mo.dev.ctrus.MainActivity
import mo.dev.ctrus.R
import mo.dev.ctrus.theme.ThemeColorOption
import mo.dev.ctrus.theme.ThemeManager

/**
 * Port of iOS 48ba661's widget (`ProfileControlWidget`): the Ctrus from the front, rendered from
 * the app's 3D model in the theme colour, on the theme's pastel. Tapping it only opens the app.
 * Nothing changes on its own, so there's no periodic update: [ThemeManager.select] calls
 * [updateAll] when the theme changes.
 */
class CtrusWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetManager.updateAppWidget(appWidgetIds, views(context))
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, CtrusWidgetProvider::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context))
        }

        private fun views(context: Context): RemoteViews {
            val option = ThemeManager.getInstance(context).selectedColorOption
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return RemoteViews(context.packageName, R.layout.widget_ctrus).apply {
                setInt(R.id.widget_pastel, "setColorFilter", option.pastel.toArgb())
                setImageViewResource(R.id.widget_ctrus, imageFor(option))
                setOnClickPendingIntent(android.R.id.background, open)
            }
        }

        private fun imageFor(option: ThemeColorOption): Int = when (option) {
            ThemeColorOption.Orange -> R.drawable.ctrus_3d_orange
            ThemeColorOption.Lemon -> R.drawable.ctrus_3d_lemon
            ThemeColorOption.Lime -> R.drawable.ctrus_3d_lime
        }
    }
}
