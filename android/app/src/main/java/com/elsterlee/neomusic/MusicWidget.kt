package com.elsterlee.neomusic

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.MainThread
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import kotlinx.coroutines.*

/** A cover-only widget. The service owns the queue, including across process restarts. */
class MusicWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        render(context) { app ->
            val saved = QueueStore(app).restore()
            saved.items.getOrNull(saved.index)?.track()
        }.invokeOnCompletion { pending?.finish() }
    }

    override fun onDisabled(context: Context) {
        active?.cancel()
        active = null
    }

    companion object {
        // Serialize RemoteViews updates. A slow cover from an earlier track must never win.
        private val onFailure = CoroutineExceptionHandler { _, error ->
            // A launcher declining a widget update must not interrupt audio playback.
            Log.w("NeoMusic", "无法更新桌面小组件", error)
        }
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1) + onFailure)
        private var active: Job? = null

        @MainThread
        fun update(context: Context, track: Track?) {
            render(context) { track }
        }

        @MainThread
        private fun render(context: Context, current: suspend (Context) -> Track?): Job {
            val app = context.applicationContext
            active?.cancel()
            return scope.launch {
                val manager = app.getSystemService(AppWidgetManager::class.java) ?: return@launch
                val ids = manager.getAppWidgetIds(ComponentName(app, MusicWidget::class.java))
                if (ids.isEmpty()) return@launch

                val track = current(app)
                val launch = Intent(app, MainActivity::class.java).apply {
                    action = Intent.ACTION_MAIN
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                val open = PendingIntent.getActivity(app, 1, launch, PendingIntent.FLAG_IMMUTABLE)
                val image = android.R.id.background
                val views = RemoteViews(app.packageName, R.layout.music_widget).apply {
                    setOnClickPendingIntent(image, open)
                    setContentDescription(image, track?.let { "${it.title} · ${it.artist}" } ?: "NeoMusic")
                    setImageViewResource(image, R.drawable.brand)
                }
                ensureActive()
                manager.updateAppWidget(ids, views)

                // Decode a bounded software bitmap for the launcher, not a private file URI.
                val artwork = track?.artwork ?: return@launch
                val request = ImageRequest.Builder(app).data(artwork)
                    .size(384).scale(Scale.FIT).precision(Precision.EXACT)
                    .allowHardware(false).build()
                val result = withTimeoutOrNull(7_000) { app.imageLoader.execute(request) }
                if (result is SuccessResult) {
                    views.setImageViewBitmap(image, result.drawable.toBitmap())
                    ensureActive()
                    manager.updateAppWidget(ids, views)
                }
            }.also { active = it }
        }
    }
}
