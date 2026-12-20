package com.elsterlee.neomusic

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CloudTest {
    private fun client(cookie: String? = null, reply: (Request) -> String): CloudClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("music.163.com", request.url.host)
            assertTrue(request.isHttps)
            assertEquals("GET", request.method)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(reply(request).toResponseBody()).build()
        }.build()
        return object : CloudClient(http) {
            override fun cookies() = cookie
        }
    }

    @Test fun searchEncodesKeywordsAndMapsBothSongSchemas() {
        val query = "甜 + 盐 & 糖"
        val api = client { request ->
            assertEquals(query, request.url.queryParameter("s"))
            assertNull(request.header("Cookie"))
            """{"code":200,"result":{"songs":[
                {"id":5100000000,"name":"A","ar":[{"id":7,"name":"X"},{"id":8,"name":"Y"}],
                    "al":{"name":"EP","picUrl":"http://p1.music.126.net/a.jpg"},"dt":65500},
                {"id":2,"name":"B","artists":[{"name":"Z"}],"duration":321},
                {"id":2,"name":"B"},{"id":3,"name":null},null
            ]}}"""
        }
        assertTrue(api.search("  ").isEmpty())
        assertEquals(
            listOf(
                Track("5100000000", "A", "X / Y", "EP", "https://p1.music.126.net/a.jpg", 65500, artistId = 7),
                Track("2", "B", "Z", durationMs = 321)
            ),
            api.search("  $query  ")
        )
    }

    @Test fun playlistRestoresOriginalOrderAndSkipsMissingTracks() {
        val api = client { request ->
            when (request.url.encodedPath) {
                "/api/v6/playlist/detail" -> """{"code":200,"playlist":{
                    "tracks":[{"id":3,"name":"C"}],
                    "trackIds":[{"id":1},{"id":3},{"id":2},{"id":4}]}}"""
                "/api/v3/song/detail" -> {
                    assertEquals("""[{"id":1},{"id":2},{"id":4}]""", request.url.queryParameter("c"))
                    """{"code":200,"songs":[{"id":2,"name":"B"},{"id":1,"name":"A"}]}"""
                }
                else -> error("Unexpected request")
            }
        }
        assertEquals(listOf("A", "C", "B"), api.playlist(8).map { it.title })
    }

    @Test fun sessionStaysInHeaderAndPrivateListsHandleRepeatedPages() {
        var calls = 0
        val api = client("unrelated=abc; MUSIC_U=test=; __csrf=token") { request ->
            assertEquals("MUSIC_U=test=; __csrf=token", request.header("Cookie"))
            assertNull(request.url.queryParameter("MUSIC_U"))
            if (request.url.encodedPath.endsWith("account/get")) {
                """{"code":200,"profile":{"userId":1234,"nickname":"测试"}}"""
            } else {
                assertEquals((calls++ * 200).toString(), request.url.queryParameter("offset"))
                """{"code":200,"playlist":[{"id":31,"name":"歌单","trackCount":3}],"more":true}"""
            }
        }
        assertEquals(Profile(1234, "测试", null), api.profile())
        assertEquals(listOf(CloudList(31, "歌单", null, "3 首")), api.userLists(1234))
        assertEquals(2, calls)
    }

    @Test fun missingOrExpiredSessionUsesPublicRecommendations() {
        assertNull(client("__csrf=token") { error("No session") }.profile())
        val api = client("MUSIC_U=test") { request ->
            if (request.header("Cookie") != null) {
                """{"code":301}"""
            } else {
                assertEquals("/api/personalized/playlist", request.url.encodedPath)
                """{"code":200,"result":[{"id":1,"name":"每日精选"}]}"""
            }
        }
        assertEquals("每日精选", api.recommendations().single().title)
    }

    @Test fun playbackUsesOnlyCompleteProviderAudioForRequestedSong() {
        val url = "http://m7.music.126.net/a.mp3?x=1"
        val api = client {
            """{"code":200,"data":[{"id":21,"code":200,"url":"$url","freeTrialInfo":null}]}"""
        }
        assertEquals("https://m7.music.126.net/a.mp3?x=1", api.stream(21))
        assertThrows(CloudUnavailable::class.java) { api.stream(22) }
        listOf(
            """{"id":21,"code":200,"url":"$url","freeTrialInfo":{"end":30}}""",
            """{"id":21,"code":404,"url":"$url"}""",
            """{"id":21,"code":200,"url":"https://m7.music.126.net.example.com/b"}""",
            """{"id":21,"code":200,"url":null}"""
        ).forEach { item ->
            val denied = client { """{"code":200,"data":[$item]}""" }
            assertThrows(CloudUnavailable::class.java) { denied.stream(21) }
        }
    }

    @Test fun translatedAndInstrumentalLyricsAreHandledSeparately() {
        val translated = client {
            """{"code":200,"lrc":{"lyric":"[00:04]A"},"tlyric":{"lyric":"[00:04]甲"}}"""
        }
        assertEquals("[00:04]A\n[neomusic:translation]\n[00:04]甲", translated.lyrics(1))
        assertEquals("", client { """{"code":200,"nolyric":true}""" }.lyrics(2))
        assertThrows(IOException::class.java) { client { "<html />" }.daily() }
    }
}
