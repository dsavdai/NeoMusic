package com.elsterlee.neomusic

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MusicModelTest {
    private val rain = Track("local:1", "夏日的雨", "Dawn", uri = "content://media/1")
    private val city = Track("local:2", "City", "Mira", "Lands", "file:///cover", 30000, "file:///city.mp3")
    private val cloud = Track("123", "云朵", "Alice", artistId = 4000000000L)
    private val library = LibraryState(listOf(rain, city), playlists = mapOf("旅行" to listOf(city, cloud, rain)))

    @Test fun slicesPreserveTheDisplayedOrderOfMixedPlaylists() {
        assertEquals(listOf(city, cloud, rain), library.songsFor(Page.Collection("旅行", Source.PLAYLIST)))
        assertEquals(listOf(city), library.songsFor(Page.Collection("Mira", Source.ARTIST)))
        assertEquals(listOf(rain), library.songsFor(Page.Collection("未知专辑", Source.ALBUM)))
        assertTrue(library.songsFor(Page.Collection("旅行", Source.ALBUM)).isEmpty())
    }

    @Test fun localSearchIncludesTitleAlbumAndArtist() {
        assertEquals(listOf(rain), library.local.matching("夏日"))
        assertEquals(listOf(rain), library.local.matching(" dawn "))
        assertEquals(listOf(city), library.local.matching("LAND"))
        assertTrue(library.local.matching("   ").isEmpty())
    }

    @Test fun serializationRetainsLargeCloudIdsAndNeverInventsAUri() {
        for (track in listOf(cloud, city, rain)) {
            assertEquals(track, Track.fromJson(JSONObject(track.toJson().toString())))
        }
        assertNull(Track.fromJson(JSONObject("""{"id":"123","title":"云","uri":null}""")).uri)
        assertEquals("60:03", formatTime(3603000))
        assertEquals("0:00", formatTime(-1))
    }
}
