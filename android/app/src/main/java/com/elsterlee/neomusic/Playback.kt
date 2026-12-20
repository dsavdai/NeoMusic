package com.elsterlee.neomusic

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executor

data class PlaybackState(
    val track: Track? = null,
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val error: String? = null
)

internal const val CLOUD_SCHEME = "neomusic"

@OptIn(UnstableApi::class)
internal fun Track.mediaItem(): MediaItem {
    // MediaController omits localConfiguration when it sends the timeline back to the UI.
    // Keep the original document reference in metadata and never store temporary stream URLs.
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setDurationMs(durationMs.takeIf { it > 0 })
        .setArtworkUri(artwork?.let(Uri::parse))
        .setExtras(Bundle().apply {
            putString("document", uri)
            artistId?.let { putLong("artistId", it) }
        })
        .build()
    return MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(metadata)
        .setUri(uri ?: "$CLOUD_SCHEME://song/$id")
        .build()
}

@OptIn(UnstableApi::class)
internal fun MediaItem.track() = with(mediaMetadata) {
    Track(
        id = mediaId,
        title = title?.toString().orEmpty(),
        artist = artist?.toString().orEmpty(),
        album = albumTitle?.toString().orEmpty(),
        artwork = artworkUri?.toString(),
        durationMs = durationMs ?: 0L,
        uri = extras?.getString("document"),
        artistId = extras?.takeIf { it.containsKey("artistId") }?.getLong("artistId")
    )
}

/** One controller per ViewModel. The player and its queue live in PlaybackService. */
class Playback(context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val main = Executor { handler.post(it) }
    private val app = context.applicationContext
    private var controller: MediaController? = null
    private var closed = false
    private val mutableState = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = mutableState

    private val progress = object : Runnable {
        override fun run() {
            val player = controller ?: return
            if (!player.isPlaying) return
            mutableState.value = mutableState.value.copy(positionMs = player.currentPosition.coerceAtLeast(0))
            handler.postDelayed(this, 250)
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publish(player, events.contains(Player.EVENT_TIMELINE_CHANGED))
        }
    }

    private val connection = lazy {
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            if (!closed) {
                val player = runCatching { future.get() }.getOrNull()
                if (player != null) {
                    controller = player
                    player.addListener(listener)
                    publish(player, true)
                } else {
                    mutableState.value = PlaybackState(error = "无法连接播放服务，请重新打开应用")
                }
            }
        }, main)
        future
    }

    fun connect() {
        if (!closed) connection.value
    }

    private fun publish(player: Player, timelineChanged: Boolean) = with(player) {
        val old = mutableState.value
        val queue = if (timelineChanged || old.queue.size != mediaItemCount) {
            List(mediaItemCount) { getMediaItemAt(it).track() }
        } else old.queue
        val track = queue.getOrNull(currentMediaItemIndex)
        val buffering = playbackState == Player.STATE_BUFFERING
        mutableState.value = PlaybackState(
            track = track,
            queue = queue,
            index = currentMediaItemIndex,
            playing = isPlaying || (buffering && playWhenReady),
            buffering = buffering,
            positionMs = currentPosition.coerceAtLeast(0),
            durationMs = duration.takeIf { it > 0 } ?: track?.durationMs ?: 0,
            shuffle = shuffleModeEnabled,
            repeat = repeatMode,
            error = playerError?.let {
                when (it.errorCode) {
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "网络连接失败，请稍后重试"
                    else -> if (track?.uri != null) "本地音频无法播放，请检查格式或重新导入"
                        else "云音乐暂时无法播放，请检查网络和账号的播放权限"
                }
            }
        )
        handler.removeCallbacks(progress)
        if (isPlaying) handler.postDelayed(progress, 250)
    }

    // An immediate tap on cold launch must survive the asynchronous service connection.
    private fun command(action: MediaController.() -> Unit) {
        if (closed) return
        val player = controller
        if (player != null) player.action()
        else connection.value.addListener({ if (!closed) controller?.action() }, main)
    }

    fun play(tracks: List<Track>, index: Int = 0) = command {
        if (index in tracks.indices) {
            setMediaItems(tracks.map(Track::mediaItem), index, 0L)
            prepare()
            play()
        }
    }

    private fun Player.resumePlayback() {
        if (mediaItemCount == 0) return
        if (playbackState == Player.STATE_ENDED) {
            seekToDefaultPosition(currentTimeline.getFirstWindowIndex(shuffleModeEnabled))
        }
        if (playbackState == Player.STATE_IDLE) prepare()
        play()
    }

    fun toggle() = command {
        if (playWhenReady && playbackState != Player.STATE_ENDED && playbackState != Player.STATE_IDLE) {
            pause()
        } else resumePlayback()
    }

    fun next() = command {
        if (mediaItemCount == 0) return@command
        val next = nextMediaItemIndex
        seekToDefaultPosition(if (next == C.INDEX_UNSET) currentTimeline.getFirstWindowIndex(shuffleModeEnabled) else next)
        resumePlayback()
    }

    fun previous() = command {
        if (mediaItemCount == 0) return@command
        if (hasPreviousMediaItem()) seekToPreviousMediaItem() else seekToDefaultPosition()
        resumePlayback()
    }

    fun seek(positionMs: Long) = command {
        if (mediaItemCount > 0) seekTo(positionMs.coerceAtLeast(0))
    }

    fun jump(index: Int) = command {
        if (index in 0 until mediaItemCount) {
            seekToDefaultPosition(index)
            resumePlayback()
        }
    }

    fun toggleShuffle() = command { shuffleModeEnabled = !shuffleModeEnabled }

    fun cycleRepeat() = command {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun remove(index: Int) = command {
        if (index in 0 until mediaItemCount) {
            if (mediaItemCount == 1) {
                pause()
                stop()
            }
            removeMediaItem(index)
        }
    }

    fun enqueue(track: Track) = command {
        addMediaItem(track.mediaItem())
    }

    fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacks(progress)
        controller?.removeListener(listener)
        controller = null
        if (connection.isInitialized()) MediaController.releaseFuture(connection.value)
    }
}
