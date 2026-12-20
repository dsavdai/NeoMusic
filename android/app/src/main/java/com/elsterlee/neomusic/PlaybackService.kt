package com.elsterlee.neomusic

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

@OptIn(UnstableApi::class)
internal fun resolveAudio(spec: DataSpec, stream: (Long) -> String = { Cloud.stream(it) }): DataSpec {
    if (spec.uri.scheme != CLOUD_SCHEME) return spec
    val id = spec.uri.lastPathSegment?.toLongOrNull() ?: throw CloudUnavailable("未知的云音乐曲目")
    val url = Uri.parse(stream(id))
    if (url.scheme != "https" || url.host.isNullOrBlank()) throw CloudUnavailable("音频地址不可用")
    // Retain Media3's byte range on seek. Resolution runs on the ExoPlayer loader thread.
    return spec.withUri(url)
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var store: QueueStore
    private var queueReady = false
    private var consecutiveErrors = 0

    override fun onCreate() {
        super.onCreate()
        val sources = ResolvingDataSource.Factory(DefaultDataSource.Factory(this)) { resolveAudio(it) }
        val media = DefaultMediaSourceFactory(sources)
            .setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy(1) {
                override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
                    if (loadErrorInfo.exception is CloudUnavailable) return C.TIME_UNSET
                    return super.getRetryDelayMsFor(loadErrorInfo)
                }
            })
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(media)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(sessionAccess)
            .build()
        store = QueueStore(this)
        player.addListener(events)
        scope.launch {
            val saved = store.restore()
            // A tap on a song while the disk read was running takes precedence.
            if (!queueReady) {
                player.repeatMode = saved.repeat
                player.shuffleModeEnabled = saved.shuffle
                if (saved.items.isNotEmpty()) {
                    // Leave the player idle until the user explicitly requests playback.
                    player.setMediaItems(saved.items, saved.index, saved.positionMs)
                }
                queueReady = true
            }
            while (true) {
                delay(10_000)
                if (player.isPlaying) store.savePosition(player)
            }
        }
    }

    private val sessionAccess = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            // System controls can navigate the queue, but only NeoMusic can supply document URIs.
            if (controller.packageName != packageName) {
                result.setAvailablePlayerCommands(
                    MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .removeAll(Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_MEDIA_ITEM)
                        .build()
                )
            }
            return result.build()
        }
    }

    private val events = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            MusicWidget.update(this@PlaybackService, mediaItem?.track())
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
            queueReady = true
            consecutiveErrors = 0
            store.saveQueue(List(player.mediaItemCount) { player.getMediaItemAt(it) })
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (queueReady && events.containsAny(
                    Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION
                )
            ) store.savePosition(player)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) consecutiveErrors = 0
        }

        override fun onPlayerError(error: PlaybackException) {
            // Wait for Media3 to finish changing to STATE_IDLE before recovering.
            scope.launch {
                if (player.playerError !== error || !player.playWhenReady) return@launch
                consecutiveErrors++
                if (consecutiveErrors < minOf(3, player.mediaItemCount) && player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                } else {
                    // Stop a failing repeat-all queue instead of requesting the same tracks forever.
                    player.pause()
                    consecutiveErrors = 0
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        scope.cancel()
        if (queueReady) store.savePosition(player)
        player.removeListener(events)
        session.release()
        player.release()
        super.onDestroy()
    }
}

internal data class SavedPlayback(
    val items: List<MediaItem>,
    val index: Int,
    val positionMs: Long,
    val repeat: Int,
    val shuffle: Boolean
)

/** Keep the frequent position writes separate from serialization of the whole queue. */
internal class QueueStore(context: Context) {
    private val queue = context.getSharedPreferences("playback_queue", Context.MODE_PRIVATE)
    private val cursor = context.getSharedPreferences("playback_position", Context.MODE_PRIVATE)

    private companion object {
        // A service recreation must read after any pending queue writes, including its predecessor's.
        val disk = Dispatchers.IO.limitedParallelism(1)
        val writer = CoroutineScope(SupervisorJob() + disk)
    }

    fun saveQueue(items: List<MediaItem>) {
        writer.launch {
            val data = JSONArray()
            items.forEach { data.put(it.track().toJson()) }
            queue.edit().putString("items", data.toString()).apply()
        }
    }

    fun savePosition(player: Player) {
        cursor.edit()
            .putString("id", player.currentMediaItem?.mediaId)
            .putInt("index", player.currentMediaItemIndex)
            .putLong("position", if (player.playbackState == Player.STATE_ENDED) 0 else player.currentPosition)
            .putInt("repeat", player.repeatMode)
            .putBoolean("shuffle", player.shuffleModeEnabled)
            .apply()
    }

    suspend fun restore(): SavedPlayback = withContext(disk) {
        val items = runCatching {
            val data = JSONArray(queue.getString("items", "[]"))
            List(data.length()) { Track.fromJson(data.getJSONObject(it)).mediaItem() }
        }.getOrDefault(emptyList())
        val index = cursor.getInt("index", 0)
        val matches = index in items.indices && items[index].mediaId == cursor.getString("id", null)
        SavedPlayback(
            items = items,
            index = if (matches) index else 0,
            positionMs = if (matches) cursor.getLong("position", 0).coerceAtLeast(0) else 0,
            repeat = cursor.getInt("repeat", Player.REPEAT_MODE_OFF).takeIf {
                it == Player.REPEAT_MODE_ALL || it == Player.REPEAT_MODE_ONE
            } ?: Player.REPEAT_MODE_OFF,
            shuffle = cursor.getBoolean("shuffle", false)
        )
    }
}
