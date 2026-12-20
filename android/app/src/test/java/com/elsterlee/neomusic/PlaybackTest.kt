package com.elsterlee.neomusic

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(UnstableApi::class)
class PlaybackTest {
    private val file = Track("local:1", "本地", "艺人", "专辑", "file:///cover.jpg", 45_000, "content://music/1")
    private val song = Track("42", "云端", "歌手", artwork = "https://example.org/1.jpg", artistId = 7)

    @Test fun controllerMetadataPreservesBothKindsOfTrack() {
        for (track in listOf(file, song)) {
            val fromSession = MediaItem.fromBundle(track.mediaItem().toBundle())
            assertNull(fromSession.localConfiguration)
            assertEquals(track, fromSession.track())
        }
    }

    @Test fun onlyCloudTracksAreResolvedAndSeekingRetainsTheByteRange() {
        val local = DataSpec(Uri.parse(file.uri!!))
        assertSame(local, resolveAudio(local) { error("Local tracks need no network access") })
        val cloud = DataSpec.Builder()
            .setUri(song.mediaItem().localConfiguration!!.uri)
            .setPosition(1234)
            .setLength(567)
            .build()
        val resolved = resolveAudio(cloud) { id ->
            assertEquals(42L, id)
            "https://example.org/audio.flac"
        }
        assertEquals("https://example.org/audio.flac", resolved.uri.toString())
        assertEquals(1234L, resolved.position)
        assertEquals(567L, resolved.length)
        assertThrows(CloudUnavailable::class.java) { resolveAudio(cloud) { "http://example.org" } }
    }

    @Test fun mixedQueueRestoresDuplicatesAndRejectsStalePosition() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val tracks = listOf(song, file, song)
        val store = QueueStore(app)
        store.saveQueue(tracks.map(Track::mediaItem))
        val cursor = app.getSharedPreferences("playback_position", Context.MODE_PRIVATE)
        cursor.edit()
            .putString("id", song.id)
            .putInt("index", 2)
            .putLong("position", 12_000)
            .putBoolean("shuffle", true)
            .putInt("repeat", Player.REPEAT_MODE_ALL)
            .apply()
        val restored = QueueStore(app).restore()
        assertEquals(tracks, restored.items.map(MediaItem::track))
        assertEquals(2, restored.index)
        assertEquals(12_000L, restored.positionMs)
        assertEquals(true, restored.shuffle)
        assertEquals(Player.REPEAT_MODE_ALL, restored.repeat)

        store.saveQueue(listOf(file.mediaItem()))
        val changed = QueueStore(app).restore()
        assertEquals(0, changed.index)
        assertEquals(0L, changed.positionMs)
    }
}
