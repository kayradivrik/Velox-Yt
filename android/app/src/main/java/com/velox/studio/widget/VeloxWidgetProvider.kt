package com.velox.studio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import com.velox.studio.MainActivity
import com.velox.studio.R
import com.velox.studio.VeloxApp
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.VeloxLog
import java.io.File

/**
 * Native 4x1 VELOX Studio Home Screen Music Widget.
 * - Downsamples cover art to <=160px RGB_565 to guarantee zero Binder TransactionTooLargeException.
 * - Routes Previous / Play-Pause / Next safely through PlayerController with FLAG_IMMUTABLE intents.
 */
class VeloxWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_WIDGET_PREV = "com.velox.studio.widget.PREV"
        const val ACTION_WIDGET_TOGGLE = "com.velox.studio.widget.TOGGLE"
        const val ACTION_WIDGET_NEXT = "com.velox.studio.widget.NEXT"

        fun updateAllWidgets(
            context: Context,
            title: String,
            artist: String,
            localCoverPath: String,
            isPlaying: Boolean
        ) {
            try {
                val appContext = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appContext)
                val ids = mgr.getAppWidgetIds(ComponentName(appContext, VeloxWidgetProvider::class.java))
                if (ids.isEmpty()) return

                val views = buildRemoteViews(appContext, title, artist, localCoverPath, isPlaying)
                for (id in ids) {
                    mgr.updateAppWidget(id, views)
                }
            } catch (t: Throwable) {
                VeloxLog.warn("Widget", "Widget update skipped", "WIDGET_UPD_ERR", t)
            }
        }

        private fun buildRemoteViews(
            context: Context,
            title: String,
            artist: String,
            localCoverPath: String,
            isPlaying: Boolean
        ): RemoteViews {
            val rv = RemoteViews(context.packageName, R.layout.widget_velox_player)
            rv.setTextViewText(R.id.widget_title, title.ifBlank { "VELOX Studio" })
            rv.setTextViewText(R.id.widget_artist, artist.ifBlank { "VELOX Music" })
            rv.setImageViewResource(
                R.id.widget_btn_play,
                if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            )

            val bmp = loadSafeThumbnail(localCoverPath)
            if (bmp != null) {
                rv.setImageViewBitmap(R.id.widget_cover, bmp)
            } else {
                rv.setImageViewResource(R.id.widget_cover, R.mipmap.ic_launcher)
            }

            // Open app on cover / text tap
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                100,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            rv.setOnClickPendingIntent(R.id.widget_cover, openPi)
            rv.setOnClickPendingIntent(R.id.widget_text_area, openPi)

            rv.setOnClickPendingIntent(R.id.widget_btn_prev, broadcastAction(context, ACTION_WIDGET_PREV, 101))
            rv.setOnClickPendingIntent(R.id.widget_btn_play, broadcastAction(context, ACTION_WIDGET_TOGGLE, 102))
            rv.setOnClickPendingIntent(R.id.widget_btn_next, broadcastAction(context, ACTION_WIDGET_NEXT, 103))
            return rv
        }

        private fun broadcastAction(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, VeloxWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        private fun loadSafeThumbnail(path: String): Bitmap? {
            if (path.isBlank()) return null
            val f = File(path)
            if (!f.exists() || f.length() <= 0L) return null
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 160 || bounds.outHeight / sample > 160) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeFile(f.absolutePath, opts)
            } catch (t: Throwable) {
                VeloxLog.warn("Widget", "Failed decoding widget cover", "WIDGET_BMP", t)
                null
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val app = context.applicationContext as? VeloxApp
        val st = app?.playerController?.state?.value
        val cur = st?.currentTrack
        val (cleanTitle, cleanArtist) = if (cur != null) {
            LyricsEngine.cleanDisplayMetadata(cur.title, cur.artist)
        } else {
            "" to ""
        }
        updateAllWidgets(
            context = context,
            title = cleanTitle,
            artist = cleanArtist,
            localCoverPath = cur?.localCoverPath.orEmpty(),
            isPlaying = st?.isPlaying == true
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action !in setOf(ACTION_WIDGET_PREV, ACTION_WIDGET_TOGGLE, ACTION_WIDGET_NEXT)) return
        try {
            val app = context.applicationContext as? VeloxApp ?: return
            val ctrl = app.playerController
            when (action) {
                ACTION_WIDGET_PREV -> ctrl.skipPrevious()
                ACTION_WIDGET_TOGGLE -> ctrl.togglePlayPause()
                ACTION_WIDGET_NEXT -> ctrl.skipNext()
            }
        } catch (t: Throwable) {
            VeloxLog.error("Widget", "Widget action '$action' failed", "WIDGET_ACT_ERR", t)
        }
    }
}
