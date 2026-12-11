package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.FolderRepository

class AiFolderWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        const val EXTRA_OPEN_PICKER = "open_picker"

        private val SLOT_CONTAINER_IDS = intArrayOf(
            R.id.slot_0,
            R.id.slot_1,
            R.id.slot_2,
            R.id.slot_3
        )
        private val SLOT_ICON_IDS = intArrayOf(
            R.id.slot_0_icon,
            R.id.slot_1_icon,
            R.id.slot_2_icon,
            R.id.slot_3_icon
        )
        private val SLOT_LABEL_IDS = intArrayOf(
            R.id.slot_0_label,
            R.id.slot_1_label,
            R.id.slot_2_label,
            R.id.slot_3_label
        )

        fun requestWidgetUpdate(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, AiFolderWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isNotEmpty()) {
                for (id in ids) {
                    updateAppWidget(context, manager, id)
                }
            }
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val repository = FolderRepository.getInstance(context)
            val apps = repository.getFolderApps()
            val views = RemoteViews(context.packageName, R.layout.widget_ai_folder)

            val titleSuffix = if (apps.isEmpty()) "AI Folder" else "AI Folder (${apps.size})"
            views.setTextViewText(R.id.widget_title, titleSuffix)

            val openMainIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openMainPending = PendingIntent.getActivity(
                context,
                100 + appWidgetId,
                openMainIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_header, openMainPending)

            val openPickerIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_PICKER, true)
            }
            val openPickerPending = PendingIntent.getActivity(
                context,
                200 + appWidgetId,
                openPickerIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_add_btn, openPickerPending)

            val pm = context.packageManager

            for (index in SLOT_CONTAINER_IDS.indices) {
                val containerId = SLOT_CONTAINER_IDS[index]
                val iconId = SLOT_ICON_IDS[index]
                val labelId = SLOT_LABEL_IDS[index]

                if (index < apps.size) {
                    val app = apps[index]
                    views.setViewVisibility(containerId, View.VISIBLE)
                    views.setTextViewText(labelId, app.label)

                    val drawable = repository.loadAppIcon(app.packageName)
                    if (drawable != null) {
                        views.setImageViewBitmap(iconId, drawableToBitmap(drawable, 96))
                    } else {
                        views.setImageViewResource(iconId, android.R.drawable.sym_def_app_icon)
                    }

                    val launchIntent = pm.getLaunchIntentForPackage(app.packageName)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (launchIntent != null) {
                        val pendingLaunch = PendingIntent.getActivity(
                            context,
                            1000 + appWidgetId * 10 + index,
                            launchIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        views.setOnClickPendingIntent(containerId, pendingLaunch)
                    } else {
                        views.setOnClickPendingIntent(containerId, openMainPending)
                    }
                } else if (index == apps.size) {
                    views.setViewVisibility(containerId, View.VISIBLE)
                    views.setImageViewResource(iconId, android.R.drawable.ic_input_add)
                    views.setTextViewText(labelId, "Add")
                    views.setOnClickPendingIntent(containerId, openPickerPending)
                } else {
                    views.setViewVisibility(containerId, View.INVISIBLE)
                    views.setTextViewText(labelId, "")
                }
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
            }
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            return bitmap
        }
    }
}
