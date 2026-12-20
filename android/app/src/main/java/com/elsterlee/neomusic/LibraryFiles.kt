package com.elsterlee.neomusic

import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest

private data class SourceFile(val uri: Uri, val name: String, val type: String) {
    val stem get() = name.substringBeforeLast('.')
    val extension get() = name.substringAfterLast('.', "").lowercase()
    val isAudio get() = extension != "lrc" && (type.startsWith("audio/") || extension in audioExtensions)
}

private val audioExtensions = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "mka", "amr")
private val coverNames = Regex("""(?i)(cover|folder)\.(jpe?g|png|webp|heic)""")
private const val MAX_LYRICS = 1024 * 1024
private const val MAX_COVER = 12 * 1024 * 1024

private fun ByteArray.key() = BigInteger(1, MessageDigest.getInstance("SHA-256").digest(this))
    .toString(16).padStart(64, '0')

private fun String.key() = toByteArray().key()

// The same file can be picked directly or through a tree with a different URI.
internal fun documentKey(uri: Uri): String {
    val path = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
    return "local:" + (if (path == null) uri.toString() else "${uri.authority}/$path").key()
}

internal class LibraryFiles(private val context: Context) {
    private val resolver = context.contentResolver
    private val assets = File(context.filesDir, "library")
    private fun audio(id: String) = File(assets, "${id.key()}.audio")
    private fun lyric(id: String, manual: Boolean) = File(assets, "${id.key()}.${if (manual) "user" else "auto"}.lrc")

    suspend fun readFiles(uris: List<Uri>): List<Track> {
        val files = uris.distinct().mapNotNull { uri ->
            currentCoroutineContext().ensureActive()
            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: return@mapNotNull null
            SourceFile(uri, name, runCatching { resolver.getType(uri) }.getOrNull().orEmpty())
        }
        return readGroup(files, folder = null, persistentTree = null)
    }

    suspend fun readFolder(uri: Uri): List<Track> {
        val persistent = persist(uri)
        val rootId = DocumentsContract.getTreeDocumentId(uri)
        val root = DocumentsContract.buildDocumentUriUsingTree(uri, rootId)
        val queue = ArrayDeque<SourceFile>()
        val visited = mutableSetOf<Uri>()
        val tracks = mutableListOf<Track>()
        queue.add(SourceFile(root, rootId.substringAfterLast('/').substringAfterLast(':'), Document.MIME_TYPE_DIR))
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val folder = queue.removeFirst()
            if (!visited.add(folder.uri)) continue
            val children = try {
                children(folder.uri)
            } catch (e: Exception) {
                if (folder.uri == root) throw e
                continue // An inaccessible subfolder does not invalidate the other tracks.
            }
            val (dirs, files) = children.partition { it.type == Document.MIME_TYPE_DIR }
            queue.addAll(dirs)
            tracks += readGroup(files, folder.name, persistent)
        }
        return tracks
    }

    // Fetch names and MIME types in one query per directory, avoiding N extra provider calls.
    private fun children(folder: Uri): List<SourceFile> {
        val id = DocumentsContract.getDocumentId(folder)
        val listing = DocumentsContract.buildChildDocumentsUriUsingTree(folder, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val files = mutableListOf<SourceFile>()
        resolver.query(listing, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1) ?: continue
                if (name.startsWith('.') || name == "__MACOSX") continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(folder, cursor.getString(0))
                files += SourceFile(uri, name, cursor.getString(2).orEmpty())
            }
        }
        return files.sortedBy { it.name.lowercase() }
    }

    private suspend fun readGroup(files: List<SourceFile>, folder: String?, persistentTree: Boolean?): List<Track> {
        val lyrics = files.filter { it.extension == "lrc" }.associateBy { it.stem.lowercase() }
        val cover by lazy {
            files.firstOrNull { coverNames.matches(it.name) }?.let {
                runCatching { saveCover(readBytes(it.uri, MAX_COVER)) }.getOrNull()
            }
        }
        val tracks = mutableListOf<Track>()
        for (file in files) {
            currentCoroutineContext().ensureActive()
            if (!file.isAudio) continue
            val track = try {
                val id = documentKey(file.uri)
                if (persistentTree ?: persist(file.uri)) metadata(file.uri, id, file.stem, folder)
                else copyAudio(file, id, folder)
            } catch (_: Exception) {
                continue // Ignore invalid audio and retain any previous successfully imported version.
            }
            lyrics[file.stem.lowercase()]?.let { lrc ->
                runCatching { saveLyrics(track, lrc.uri, manual = false) }
            }
            tracks += if (track.artwork == null) track.copy(artwork = cover) else track
        }
        return tracks
    }

    private fun persist(uri: Uri): Boolean = runCatching {
        // Older Android releases evict the oldest grant when the app exceeds 128 persisted URIs.
        val grants = resolver.persistedUriPermissions
        if (grants.any { it.uri == uri && it.isReadPermission }) return true
        if (grants.size >= 128) return false
        resolver.takePersistableUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION)
        true
    }.getOrDefault(false)

    private fun copyAudio(source: SourceFile, id: String, folder: String?): Track {
        val destination = audio(id)
        return destination.writeSafely { temp ->
            val input = resolver.openInputStream(source.uri) ?: throw IOException()
            input.use { temp.outputStream().use { out -> it.copyTo(out) } }
            // Keep a previous copy intact if the provider now returns corrupt data.
            metadata(Uri.fromFile(temp), id, source.stem, folder)
                .copy(uri = Uri.fromFile(destination).toString())
        }
    }

    private fun metadata(uri: Uri, id: String, name: String, folder: String?): Track {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, uri)
            fun tag(key: Int) = reader.extractMetadata(key)?.trim()?.takeUnless { it.isEmpty() || it == "<unknown>" }
            val embedded = runCatching { reader.embeddedPicture?.let { saveCover(it) } }.getOrNull()
            return Track(
                id = id,
                title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: name,
                artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) ?: "未知艺人",
                album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: folder.orEmpty(),
                artwork = embedded,
                durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                uri = uri.toString()
            )
        } finally {
            reader.release()
        }
    }

    private fun saveCover(data: ByteArray): String? {
        if (data.isEmpty() || data.size > MAX_COVER) return null
        val image = File(assets, "${data.key()}.cover")
        if (!image.isFile) image.writeSafely { it.writeBytes(data) }
        return Uri.fromFile(image).toString()
    }

    fun attachLyrics(track: Track, uri: Uri) {
        require(track.uri != null) { "请选择本地歌曲" }
        saveLyrics(track, uri, manual = true)
    }

    private fun saveLyrics(track: Track, uri: Uri, manual: Boolean) {
        val text = decodeLyrics(readBytes(uri, MAX_LYRICS))
        require(text.isNotBlank() && '\u0000' !in text) { "请选择有效的 LRC 歌词文件" }
        lyric(track.id, manual).writeSafely { it.writeText(text) }
    }

    fun lyrics(track: Track): String {
        for (manual in listOf(true, false)) {
            val file = lyric(track.id, manual)
            if (file.isFile) return runCatching { file.readText() }.getOrDefault("")
        }
        return ""
    }

    private fun readBytes(uri: Uri, limit: Int): ByteArray {
        val input = resolver.openInputStream(uri) ?: throw IOException()
        return input.use {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                require(output.size() + n <= limit) { "文件太大" }
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        }
    }

    fun discard(previous: List<Track>, remaining: List<Track>) {
        if (previous.isEmpty()) return
        // Only touch app-owned copies. Never ask the document provider to delete original files.
        val active = remaining.associateBy { it.id }
        for (track in previous) {
            val updated = active[track.id]
            if (updated?.uri?.startsWith("file:") != true) audio(track.id).delete()
            if (updated == null) {
                lyric(track.id, true).delete()
                lyric(track.id, false).delete()
            }
        }
        val unusedArt = previous.mapNotNull { it.artwork }.toSet() - remaining.mapNotNull { it.artwork }.toSet()
        for (artwork in unusedArt) {
            val file = Uri.parse(artwork).path?.let(::File)
            if (file?.parentFile == assets && file.extension == "cover") file.delete()
        }
        val unusedGrants = previous.mapNotNull(::grantUri).toSet() - remaining.mapNotNull(::grantUri).toSet()
        for (grant in unusedGrants) {
            runCatching { resolver.releasePersistableUriPermission(grant, FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    private fun grantUri(track: Track): Uri? {
        val uri = track.uri?.let(Uri::parse)?.takeIf { it.scheme == "content" } ?: return null
        if (!DocumentsContract.isTreeUri(uri)) return uri
        return DocumentsContract.buildTreeDocumentUri(uri.authority!!, DocumentsContract.getTreeDocumentId(uri))
    }
}

private fun <T> File.writeSafely(write: (File) -> T): T {
    parentFile?.mkdirs()
    val temporary = File.createTempFile("import-", ".part", parentFile)
    try {
        val result = write(temporary)
        if (!temporary.renameTo(this)) throw IOException("保存文件失败")
        return result
    } finally {
        temporary.delete()
    }
}

internal fun decodeLyrics(bytes: ByteArray): String {
    val first = bytes.getOrNull(0)?.toInt()?.and(0xff)
    val second = bytes.getOrNull(1)?.toInt()?.and(0xff)
    val text = when {
        first == 0xfe && second == 0xff || first == 0 && second == '['.code -> bytes.toString(Charsets.UTF_16BE)
        first == 0xff && second == 0xfe || first == '['.code && second == 0 -> bytes.toString(Charsets.UTF_16LE)
        else -> try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            bytes.toString(charset("GB18030"))
        }
    }
    return text.removePrefix("\uFEFF")
}
