// SPDX-License-Identifier: GPL-3.0
// Endpoint mappings adapted from NeoMusic (NeoDizzy/MeloX). See NeteaseSourceNotices.txt.
package com.elsterlee.neomusic

import android.webkit.CookieManager
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

data class CloudList(val id: Long, val title: String, val artwork: String?, val subtitle: String = "")
data class Profile(val id: Long, val name: String, val avatar: String?)

/** A denied request or unavailable recording. Retrying the same request will not help. */
class CloudUnavailable(message: String) : IOException(message)

private const val SITE = "https://music.163.com/"

/** All operations are blocking. Call from Dispatchers.IO or a Media3 loading thread. */
internal object Cloud : CloudClient(OkHttpClient()) {
    // Devices with WebView disabled can still access the public music catalogue.
    override fun cookies(): String? = try {
        CookieManager.getInstance().getCookie(SITE)
    } catch (_: RuntimeException) {
        null
    }
}

internal abstract class CloudClient(client: OkHttpClient) {
    private val http = client.newBuilder()
        .followRedirects(false) // Never forward the WebView session to a redirect target.
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    protected abstract fun cookies(): String?

    private fun session(): String? {
        val pairs = cookies()?.split(';')?.map { it.trim() }?.filter {
            (it.startsWith("MUSIC_U=") || it.startsWith("__csrf=")) &&
                it.substringAfter('=').isNotBlank() && it.all { c -> c in '!'..'~' }
        } ?: return null
        return pairs.takeIf { it.any { pair -> pair.startsWith("MUSIC_U=") } }?.joinToString("; ")
    }

    private fun read(
        path: String,
        vararg fields: Pair<String, Any>,
        cookie: String? = session()
    ): JSONObject {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
        val url = "${SITE}api/$path".toHttpUrl().newBuilder()
        fields.forEach { (key, value) -> url.addQueryParameter(key, value.toString()) }
        val request = Request.Builder().url(url.build())
            .header("Referer", SITE)
            .header("User-Agent", "NeoMusic/1.0 (Android)")
            .apply { if (cookie != null) header("Cookie", cookie) }
            .build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) reject(response.code)
            val result = try {
                JSONObject(response.body?.string().orEmpty())
            } catch (_: JSONException) {
                throw IOException("无法读取云音乐响应")
            }
            val code = result.optInt("code")
            if (code != 200) reject(code)
            result
        }
    }

    private fun reject(code: Int): Nothing = when (code) {
        301, 401 -> throw CloudUnavailable("请重新登录网易云音乐")
        403, 404 -> throw CloudUnavailable("当前内容无法访问")
        else -> throw IOException("云音乐请求失败（$code）")
    }

    fun profile(): Profile? {
        val cookie = session() ?: return null
        val user = read("w/nuser/account/get", cookie = cookie).optJSONObject("profile") ?: return null
        val id = user.optLong("userId")
        val name = user.text("nickname")
        if (id <= 0 || name.isEmpty()) return null
        return Profile(id, name, user.mediaUrl("avatarUrl"))
    }

    fun search(query: String): List<Track> {
        if (query.isBlank()) return emptyList()
        // This variant includes album artwork inline, avoiding a second song-detail request.
        return read("cloudsearch/pc", "s" to query.trim(), "type" to 1, "limit" to 30, "offset" to 0)
            .optJSONObject("result")?.tracks("songs").orEmpty()
    }

    fun recommendations(): List<CloudList> {
        val cookie = session()
        if (cookie != null) {
            val personal = try {
                read("v1/discovery/recommend/resource", "limit" to 30, cookie = cookie)
                    .playlists("recommend")
            } catch (_: CloudUnavailable) {
                emptyList()
            }
            if (personal.isNotEmpty()) return personal
        }
        return read("personalized/playlist", "limit" to 30, cookie = null).playlists("result")
    }

    fun userLists(userId: Long): List<CloudList> {
        val result = linkedMapOf<Long, CloudList>()
        val cookie = session() ?: throw CloudUnavailable("请先登录网易云音乐")
        var offset = 0
        do {
            val page = read("user/playlist", "uid" to userId, "offset" to offset, "limit" to 200, cookie = cookie)
            val before = result.size
            page.playlists("playlist").forEach { result[it.id] = it }
            if (before == result.size) break
            offset += 200
        } while (page.optBoolean("more"))
        return result.values.toList()
    }

    fun playlist(id: Long): List<Track> {
        val list = read("v6/playlist/detail", "id" to id, "n" to 100, "s" to 0)
            .optJSONObject("playlist") ?: throw CloudUnavailable("找不到该歌单")
        val tracks = list.tracks("tracks")
        // The provider frequently includes just ten songs inline and a separate, ordered
        // list of IDs. Request missing metadata in batches, retaining the playlist order.
        val ids = list.objects("trackIds").map { it.optLong("id") }.filter { it > 0 }.distinct()
        if (ids.isEmpty()) return tracks
        val byId = tracks.associateByTo(mutableMapOf()) { it.id }
        ids.filter { it.toString() !in byId }.chunked(100).forEach { batch ->
            val items = batch.joinToString(",", "[", "]") { """{"id":$it}""" }
            read("v3/song/detail", "c" to items).tracks("songs").forEach { byId[it.id] = it }
        }
        return ids.mapNotNull { byId[it.toString()] }
    }

    fun artist(id: Long): List<Track> = read("artist/top/song", "id" to id).tracks("songs")

    fun daily(): List<Track> = read("v3/discovery/recommend/songs")
        .optJSONObject("data")?.tracks("dailySongs").orEmpty()

    fun lyrics(id: Long): String {
        val result = read("song/lyric", "id" to id, "lv" to -1, "tv" to -1)
        val original = result.optJSONObject("lrc")?.text("lyric").orEmpty()
        val translation = result.optJSONObject("tlyric")?.text("lyric").orEmpty()
        if (original.isEmpty()) return translation
        if (translation.isEmpty()) return original
        return "$original\n[neomusic:translation]\n$translation"
    }

    fun stream(id: Long): String {
        val result = read(
            "song/enhance/player/url/v1",
            "ids" to "[$id]", "level" to "standard", "encodeType" to "flac"
        )
        // Only accept a complete recording made available to this session. Never persist
        // the temporary media URL or send the account cookie to the audio host.
        return result.objects("data").firstOrNull {
            it.optLong("id") == id && it.optInt("code") == 200 && it.isNull("freeTrialInfo")
        }?.mediaUrl("url") ?: throw CloudUnavailable("当前账号或地区没有这首歌的完整音源")
    }
}

private fun JSONObject.objects(name: String): List<JSONObject> {
    val items: JSONArray = optJSONArray(name) ?: return emptyList()
    return (0 until items.length()).mapNotNull { items.optJSONObject(it) }
}

private fun JSONObject.text(key: String): String =
    if (isNull(key)) "" else optString(key).trim()

private fun JSONObject.mediaUrl(key: String): String? {
    val url = text(key).toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (!url.host.endsWith(".music.126.net") && !url.host.endsWith(".music.163.com")) return null
    return url.newBuilder().scheme("https").port(443).build().toString()
}

private fun JSONObject.tracks(name: String): List<Track> = objects(name).mapNotNull { song ->
    val id = song.optLong("id")
    val title = song.text("name")
    if (id <= 0 || title.isBlank()) return@mapNotNull null
    val artists = song.objects(if (song.has("ar")) "ar" else "artists")
    val album = song.optJSONObject("al") ?: song.optJSONObject("album")
    Track(
        id = id.toString(),
        title = title,
        artist = artists.map { it.text("name") }.filter { it.isNotEmpty() }
            .joinToString(" / ").ifEmpty { "未知艺人" },
        album = album?.text("name").orEmpty(),
        artwork = album?.mediaUrl("picUrl"),
        durationMs = song.optLong("dt", song.optLong("duration")).coerceAtLeast(0),
        artistId = artists.firstOrNull()?.optLong("id")?.takeIf { it > 0 }
    )
}.distinctBy { it.id }

private fun JSONObject.playlists(name: String): List<CloudList> = objects(name).mapNotNull { list ->
    val id = list.optLong("id")
    val title = list.text("name")
    if (id <= 0 || title.isBlank()) return@mapNotNull null
    val count = list.optInt("trackCount")
    val subtitle = if (count > 0) "$count 首" else list.optJSONObject("creator")?.text("nickname").orEmpty()
    CloudList(id, title, list.mediaUrl("picUrl") ?: list.mediaUrl("coverImgUrl"), subtitle)
}.distinctBy { it.id }
