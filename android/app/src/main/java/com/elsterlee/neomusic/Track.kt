package com.elsterlee.neomusic

import org.json.JSONObject
import java.util.Locale

/** A local ID is stable across rescans. A cloud ID is the decimal song ID, never a signed URL. */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artwork: String? = null,
    val durationMs: Long = 0L,
    val uri: String? = null,
    val artistId: Long? = null,
) {
    fun toJson() = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("artwork", artwork)
        .put("durationMs", durationMs)
        .put("uri", uri)
        .put("artistId", artistId)

    companion object {
        fun fromJson(json: JSONObject) = Track(
            id = json.getString("id"),
            title = json.getString("title"),
            artist = json.optString("artist", "未知艺人"),
            album = json.optString("album"),
            artwork = json.optString("artwork").takeUnless { json.isNull("artwork") || it.isBlank() },
            durationMs = json.optLong("durationMs"),
            uri = json.optString("uri").takeUnless { json.isNull("uri") || it.isBlank() },
            artistId = json.optLong("artistId").takeIf { it > 0 },
        )
    }
}

fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
