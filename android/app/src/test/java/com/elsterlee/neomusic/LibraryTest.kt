package com.elsterlee.neomusic

import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboCursor
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource
import java.io.File

class LocalLyricsTest {
    @Test fun readsCommonChineseLyricEncodings() {
        val lrc = "[00:01.25]歌𠀀"
        for (encoding in listOf("UTF-8", "UTF-16", "UTF-16BE", "UTF-16LE", "GB18030")) {
            assertEquals(lrc, decodeLyrics(lrc.toByteArray(charset(encoding))))
        }
        assertEquals(lrc, decodeLyrics(("\uFEFF" + lrc).toByteArray()))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val cloudSong = Track("100", "云", "远方")
    private val documentId = "primary:Music/test.mp3"
    private val provider = "com.example.documents"

    @Test fun folderImportPairsSidecarsAndSharesTheTreeGrant() = runBlocking {
        val library = Library(context)
        val resolver = context.contentResolver
        val root = "primary:Music"
        val album = "$root/Album"
        val tree = DocumentsContract.buildTreeDocumentUri(provider, root)
        fun document(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        fun directory(id: String, vararg rows: Array<String>) {
            val listing = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            shadowOf(resolver).setCursor(listing, RoboCursor().apply { setResults(rows) })
        }
        directory(root, arrayOf(album, "Album", DocumentsContract.Document.MIME_TYPE_DIR))
        directory(
            album,
            arrayOf("$album/1.mp3", "1.mp3", "audio/mpeg"),
            arrayOf("$album/1.LRC", "1.LRC", "text/plain"),
            arrayOf("$album/.hidden.mp3", ".hidden.mp3", "audio/mpeg"),
            arrayOf("$album/2.flac", "2.flac", "audio/flac")
        )
        val lrc = "[00:01]歌曲"
        shadowOf(resolver).registerInputStreamSupplier(document("$album/1.LRC")) {
            lrc.byteInputStream(charset("GB18030"))
        }
        try {
            assertEquals(2, library.importFolder(tree))
            val (first, second) = library.state.value.local
            assertEquals("Album", first.album)
            assertEquals(lrc, Library.lyrics(context, first))
            assertEquals("", Library.lyrics(context, second))
            library.forget(first)
            assertTrue(resolver.persistedUriPermissions.any { it.uri == tree })
            library.forget(second)
            assertTrue(resolver.persistedUriPermissions.none { it.uri == tree })
        } finally {
            library.close().join()
        }
    }

    @Test fun exhaustedPersistableGrantsUsePrivateAudioWithoutEvictingOtherFiles() = runBlocking {
        val library = Library(context)
        val resolver = context.contentResolver
        val source = DocumentsContract.buildDocumentUri(provider, documentId)
        repeat(128) {
            val old = DocumentsContract.buildDocumentUri(provider, "file-$it.mp3")
            resolver.takePersistableUriPermission(old, FLAG_GRANT_READ_URI_PERMISSION)
        }
        shadowOf(resolver).registerInputStreamSupplier(source) { "audio".byteInputStream() }
        try {
            assertEquals(1, library.importFiles(listOf(source)))
            val song = library.state.value.local.single()
            val copy = File(Uri.parse(song.uri).path!!)
            assertEquals("audio", copy.readText())
            library.forget(song)
            assertTrue(!copy.exists())
            assertEquals(128, resolver.persistedUriPermissions.size)
        } finally {
            library.close().join()
        }
    }

    @Test fun metadataRefreshAndRemovalAffectAllLocalReferences() = runBlocking {
        val library = Library(context)
        try {
            val file = DocumentsContract.buildDocumentUri(provider, documentId)
            val tree = DocumentsContract.buildTreeDocumentUri(provider, "primary:Music")
            val child = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
            assertEquals(documentKey(file), documentKey(child))
            ShadowMediaMetadataRetriever.addMetadata(
                DataSource.toDataSource(context, file), MediaMetadataRetriever.METADATA_KEY_TITLE, "旧标题"
            )
            assertEquals(1, library.importFiles(listOf(file, file)))
            val local = library.state.value.local.single()
            assertEquals("旧标题", local.title)
            library.create("local")
            library.add("local", cloudSong)
            library.add("local", local)
            library.add("local", local)
            library.remember(local)
            library.toggleFavorite(local)

            ShadowMediaMetadataRetriever.addMetadata(
                DataSource.toDataSource(context, child), MediaMetadataRetriever.METADATA_KEY_TITLE, "新标题"
            )
            assertEquals(1, library.importFiles(listOf(child)))
            val refreshed = library.state.value.local.single()
            assertEquals("新标题", refreshed.title)
            assertEquals(listOf(cloudSong, refreshed), library.state.value.playlists["local"])
            assertEquals(refreshed, library.state.value.favorites.single())
            assertEquals(refreshed, library.state.value.history.single())

            val lyrics = File(context.cacheDir, "test.lrc").apply { writeText("[00:00]歌词") }
            library.attachLyrics(refreshed, Uri.fromFile(lyrics))
            assertEquals("[00:00]歌词", Library.lyrics(context, refreshed))
            library.forget(refreshed)
            library.remember(local)
            assertEquals("", Library.lyrics(context, refreshed))
            assertTrue(lyrics.exists())
            assertEquals(LibraryState(playlists = mapOf("local" to listOf(cloudSong))), library.state.value)
        } finally {
            library.close().join()
        }
    }

    @Test fun durablePlaylistsAndRecentHistory() = runBlocking {
        val second = Track("101", "海", "远方")
        val library = Library(context)
        try {
            library.create(" 旅行 ")
            library.create("空歌单")
            assertTrue(runCatching { library.create("旅行") }.exceptionOrNull() is IllegalArgumentException)
            library.add("旅行", cloudSong)
            library.add("旅行", second)
            library.toggleFavorite(cloudSong)
            library.remember(cloudSong)
            library.remember(second)
            library.remember(cloudSong)
        } finally {
            library.close().join()
        }
        val reopened = Library(context)
        try {
            val snapshot = withTimeout(10_000) { reopened.state.first { it.playlists.isNotEmpty() } }
            assertEquals(listOf(cloudSong, second), snapshot.history)
            assertEquals(listOf(cloudSong), snapshot.favorites)
            assertEquals(listOf("旅行", "空歌单"), snapshot.playlists.keys.toList())
            assertEquals(snapshot.history, snapshot.playlists["旅行"])
            reopened.remove("旅行", cloudSong)
            reopened.delete("空歌单")
            reopened.toggleFavorite(cloudSong)
            assertEquals(mapOf("旅行" to listOf(second)), reopened.state.value.playlists)
            assertTrue(reopened.state.value.favorites.isEmpty())
        } finally {
            reopened.close().join()
        }
    }
}
