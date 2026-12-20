package com.elsterlee.neomusic

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class LibraryState(
    val local: List<Track> = emptyList(),
    val favorites: List<Track> = emptyList(),
    val history: List<Track> = emptyList(),
    val playlists: Map<String, List<Track>> = emptyMap()
)

class Library(context: Context) {
    private val database = LibraryDatabase(context.applicationContext)
    private val files = LibraryFiles(context.applicationContext)
    private val scans = Mutex()
    private val writes = Mutex()
    private val current = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = current.asStateFlow()

    private val io = CoroutineScope(Dispatchers.IO)
    @Volatile private var closed = false
    private val initialLoad = io.launch {
        try {
            writes.withLock {
                if (!closed) current.value = database.readableDatabase.snapshot()
            }
        } catch (e: Exception) {
            Log.e("NeoMusic", "无法读取资料库", e)
        }
    }

    fun close(): Job {
        closed = true
        return io.launch { writes.withLock { database.close() } }
    }

    // Publish a consistent snapshot only after the transaction succeeds.
    private suspend fun edit(change: SQLiteDatabase.() -> Unit) = withContext(Dispatchers.IO) {
        initialLoad.join()
        writes.withLock {
            check(!closed)
            val db = database.writableDatabase
            db.beginTransaction()
            val next = try {
                db.change()
                db.execSQL("DELETE FROM songs WHERE NOT EXISTS (SELECT 1 FROM entries WHERE song = songs.id)")
                db.snapshot().also { db.setTransactionSuccessful() }
            } finally {
                db.endTransaction()
            }
            current.value = next
        }
    }

    suspend fun importFiles(uris: List<Uri>): Int = scanIntoLibrary { files.readFiles(uris) }

    suspend fun importFolder(uri: Uri): Int = scanIntoLibrary { files.readFolder(uri) }

    // Scanning a provider may be slow. History and playlist changes can continue while it runs.
    private suspend fun scanIntoLibrary(scan: suspend () -> List<Track>): Int = withContext(Dispatchers.IO) {
        scans.withLock {
            val tracks = scan().distinctBy { it.id }
            if (tracks.isEmpty()) return@withLock 0
            initialLoad.join()
            val previous = current.value.local.associateBy { it.id }
            edit {
                for (track in tracks) {
                    saveSong(track)
                    append(LOCAL, track)
                }
            }
            val replaced = tracks.mapNotNull { new -> previous[new.id]?.takeIf { it != new } }
            files.discard(replaced, current.value.local)
            tracks.size
        }
    }

    suspend fun attachLyrics(track: Track, uri: Uri) = withContext(Dispatchers.IO) {
        scans.withLock { files.attachLyrics(track, uri) }
    }

    suspend fun toggleFavorite(track: Track) = edit {
        if (delete("entries", "shelf = ? AND song = ?", arrayOf(FAVORITES, track.id)) == 0) {
            append(FAVORITES, track)
        }
    }

    suspend fun remember(track: Track) = edit {
        delete("entries", "shelf = ? AND song = ?", arrayOf(HISTORY, track.id))
        append(HISTORY, track)
        execSQL(
            """DELETE FROM entries WHERE shelf = ? AND seq IN
               (SELECT seq FROM entries WHERE shelf = ? ORDER BY seq DESC LIMIT -1 OFFSET 200)""",
            arrayOf(HISTORY, HISTORY)
        )
    }

    suspend fun create(name: String) = edit {
        val title = name.trim()
        require(title.isNotBlank()) { "请输入歌单名称" }
        require(!hasPlaylist(title)) { "已存在同名歌单" }
        execSQL("INSERT INTO playlists(name) VALUES (?)", arrayOf(title))
    }

    suspend fun delete(name: String) = edit {
        delete("playlists", "name = ?", arrayOf(name.trim()))
        delete("entries", "shelf = ?", arrayOf(playlistKey(name)))
    }

    suspend fun add(name: String, track: Track) = edit {
        require(hasPlaylist(name.trim())) { "找不到歌单" }
        append(playlistKey(name), track)
    }

    suspend fun remove(name: String, track: Track) = edit {
        delete("entries", "shelf = ? AND song = ?", arrayOf(playlistKey(name), track.id))
    }

    suspend fun forget(track: Track) = withContext(Dispatchers.IO) {
        scans.withLock {
            require(track.uri != null)
            initialLoad.join()
            val removed = current.value.local.filter { it.id == track.id }
            edit { delete("songs", "id = ?", arrayOf(track.id)) }
            files.discard(removed, current.value.local)
        }
    }

    companion object {
        fun lyrics(context: Context, track: Track): String = LibraryFiles(context).lyrics(track)
    }
}

private const val LOCAL = "local"
private const val HISTORY = "history"
private const val FAVORITES = "favorites"
private fun playlistKey(name: String) = "playlist/${name.trim()}"

// A song has one metadata row. Reimporting a document updates every playlist in place.
private class LibraryDatabase(context: Context) : SQLiteOpenHelper(context, "music.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE songs(id TEXT PRIMARY KEY NOT NULL, data TEXT NOT NULL)")
        db.execSQL("CREATE TABLE playlists(name TEXT PRIMARY KEY NOT NULL)")
        db.execSQL(
            """CREATE TABLE entries(
                seq INTEGER PRIMARY KEY,
                shelf TEXT NOT NULL,
                song TEXT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
                UNIQUE(shelf, song)
            )"""
        )
        db.execSQL("CREATE INDEX by_song ON entries(song)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("不支持的资料库版本")
    }
}

private fun SQLiteDatabase.hasPlaylist(name: String): Boolean =
    rawQuery("SELECT 1 FROM playlists WHERE name = ?", arrayOf(name)).use { it.moveToFirst() }

private fun SQLiteDatabase.saveSong(track: Track) {
    // INSERT OR REPLACE would cascade-delete the existing song's memberships.
    val data = track.toJson().toString()
    execSQL("INSERT OR IGNORE INTO songs VALUES (?, ?)", arrayOf(track.id, data))
    execSQL("UPDATE songs SET data = ? WHERE id = ?", arrayOf(data, track.id))
}

private fun SQLiteDatabase.append(shelf: String, track: Track) {
    if (track.uri == null) saveSong(track)
    // A stale player queue cannot resurrect a local song removed from the library.
    execSQL(
        "INSERT OR IGNORE INTO entries(shelf, song) SELECT ?, id FROM songs WHERE id = ?",
        arrayOf(shelf, track.id)
    )
}

private fun SQLiteDatabase.snapshot(): LibraryState {
    val playlists = rawQuery("SELECT name FROM playlists ORDER BY rowid", null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }
    val tracks = mutableMapOf<String, Track>()
    val lists = mutableMapOf<String, MutableList<Track>>()
    rawQuery(
        "SELECT shelf, song, data FROM entries JOIN songs ON songs.id = entries.song ORDER BY seq",
        null
    ).use { cursor ->
        while (cursor.moveToNext()) {
            val track = tracks.getOrPut(cursor.getString(1)) { Track.fromJson(JSONObject(cursor.getString(2))) }
            lists.getOrPut(cursor.getString(0)) { mutableListOf() }.add(track)
        }
    }
    return LibraryState(
        local = lists[LOCAL].orEmpty(),
        favorites = lists[FAVORITES].orEmpty().asReversed(),
        history = lists[HISTORY].orEmpty().asReversed(),
        playlists = playlists.associateWith { lists[playlistKey(it)].orEmpty() }
    )
}
