package com.aura.ultraplayer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews

internal fun compactPlayerWidgetViews(
    context: Context,
    title: String,
    artist: String,
    artwork: Bitmap?,
    isPlaying: Boolean
): RemoteViews = RemoteViews(context.packageName, R.layout.widget_compact_player).apply {
    setTextViewText(R.id.widget_title, title)
    setTextViewText(R.id.widget_artist, artist.ifBlank { " " })
    if (artwork != null) {
        setImageViewBitmap(R.id.widget_artwork, artwork)
    } else {
        setImageViewResource(R.id.widget_artwork, android.R.drawable.sym_def_app_icon)
    }
    setImageViewResource(
        R.id.widget_toggle,
        if (isPlaying) R.drawable.notif_ic_pause else R.drawable.notif_ic_play
    )
    setOnClickPendingIntent(
        R.id.widget_root,
        PendingIntent.getActivity(
            context,
            40,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    )
    setOnClickPendingIntent(
        R.id.widget_toggle,
        serviceAction(context, AuraPlaybackService.ACTION_TOGGLE, 41)
    )
    setOnClickPendingIntent(
        R.id.widget_next,
        serviceAction(context, AuraPlaybackService.ACTION_NEXT, 42)
    )
}

private fun serviceAction(context: Context, action: String, requestCode: Int): PendingIntent =
    PendingIntent.getService(
        context,
        requestCode,
        Intent(context, AuraPlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

class AuraCompactPlayerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val views = compactPlayerWidgetViews(
            context,
            "Aura Ultra Player",
            "Sin pista activa",
            null,
            false
        )
        appWidgetManager.updateAppWidget(appWidgetIds, views)
        AuraPlaybackService.refreshFromState(context)
    }

    companion object {
        fun refresh(context: Context, views: RemoteViews) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, AuraCompactPlayerWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views)
        }
    }
}
