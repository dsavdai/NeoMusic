package com.elsterlee.neomusic

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicActions(model: MusicModel, library: LibraryState) {
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { model.import(it) }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) model.import(emptyList(), it) }
    val lyrics = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        val track = model.lyricsTarget
        model.lyricsTarget = null
        if (track != null && uri != null) model.edit("已导入歌词") {
            attachLyrics(track, uri)
            model.lyricsVersion++
        }
    }
    val sheet = model.sheet ?: return
    fun dismiss() { model.sheet = null }
    when (sheet) {
        is Sheet.Create -> {
            var name by rememberSaveable { mutableStateOf("") }
            val title = name.trim()
            val duplicate = title in library.playlists
            AlertDialog(
                onDismissRequest = ::dismiss, title = { Text("新建歌单") },
                text = {
                    OutlinedTextField(
                        name, { name = it.take(80) }, singleLine = true, isError = duplicate,
                        label = { Text("歌单名称") },
                        supportingText = { Text(if (duplicate) "已有同名歌单" else "本机歌单可混合本地和在线歌曲") },
                    )
                },
                confirmButton = {
                    TextButton({
                        dismiss()
                        model.edit("已创建「$title」") {
                            create(title)
                            sheet.track?.let { add(title, it) }
                        }
                    }, enabled = title.isNotBlank() && !duplicate) { Text("创建") }
                },
                dismissButton = { TextButton(::dismiss) { Text("取消") } },
            )
        }
        is Sheet.Delete -> Confirm("删除「${sheet.name}」？", "只删除这张本机歌单，保留歌曲文件。", "删除", ::dismiss) {
            model.edit("歌单已删除") {
                delete(sheet.name)
                if ((model.page as? Page.Collection)?.title == sheet.name) model.back()
            }
        }
        is Sheet.Forget -> Confirm("从资料库移除？", "「${sheet.track.title}」会从本机歌单、收藏、历史和队列中移除。原文件会保留。", "移除", ::dismiss) {
            model.edit("已从资料库移除") {
                forget(sheet.track)
                val queue = model.playback.state.value.queue
                for (i in queue.indices.reversed()) if (queue[i].id == sheet.track.id) model.playback.remove(i)
            }
        }
        Sheet.Logout -> Confirm("退出网易云音乐？", "清除此应用内的登录状态。本机收藏、歌单和历史仍会保留。", "退出", ::dismiss, model::logout)
        else -> ModalBottomSheet(
            onDismissRequest = ::dismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 22.dp)) {
                when (sheet) {
                    Sheet.Import -> {
                        SheetTitle("导入本地音乐")
                        MenuRow(Icons.Rounded.AudioFile, "选择音频文件", "可一次选择多首歌曲") {
                            dismiss()
                            files.launch(arrayOf("audio/*", "application/ogg", "application/flac"))
                        }
                        MenuRow(Icons.Rounded.FolderOpen, "选择文件夹", "扫描子文件夹、同名 LRC 歌词和封面") {
                            dismiss()
                            folder.launch(null)
                        }
                        Text("再次选择同一文件夹可以更新曲库。如果文件来源不支持长期访问，应用会将音频复制到本机私有目录。",
                            Modifier.padding(horizontal = Inset, vertical = 10.dp), color = Muted, fontSize = 13.sp)
                    }
                    is Sheet.Menu -> {
                        val song = sheet.track
                        Row(Modifier.padding(horizontal = Inset, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(song.artwork, song.title, Modifier.size(54.dp).clip(RoundedCornerShape(9.dp)))
                            Spacer(Modifier.width(13.dp))
                            TextPair(song.title, song.artist, Modifier.weight(1f))
                            if (song.durationMs > 0) Text(formatTime(song.durationMs), color = Muted, fontSize = 13.sp)
                        }
                        HorizontalDivider(Modifier.padding(horizontal = Inset), color = Muted.copy(.15f))
                        val saved = library.favorites.any { it.id == song.id }
                        MenuRow(if (saved) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            if (saved) "取消收藏" else "收藏到本机", arrow = false) {
                            dismiss()
                            model.edit { toggleFavorite(song) }
                        }
                        MenuRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "添加到歌单") { model.sheet = Sheet.AddTo(song) }
                        MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, "加入播放队列", arrow = false) {
                            dismiss()
                            model.playback.enqueue(song)
                            model.message("已加入播放队列")
                        }
                        if (song.uri != null || song.artistId != null) MenuRow(Icons.Rounded.Person, "查看艺人") {
                            dismiss()
                            if (song.uri == null && song.artistId != null) {
                                model.open(Page.Collection(song.artist.substringBefore(" / "), Source.ONLINE_ARTIST, song.artistId, song.artwork))
                            } else model.open(Page.Collection(song.artist.ifBlank { "未知艺人" }, Source.ARTIST))
                        }
                        if (song.uri != null) MenuRow(Icons.Rounded.Lyrics, "导入 LRC 歌词") {
                            dismiss()
                            model.lyricsTarget = song
                            lyrics.launch(arrayOf("*/*"))
                        }
                        sheet.playlist?.let { name ->
                            MenuRow(Icons.Rounded.RemoveCircleOutline, "从歌单移除", arrow = false) {
                                dismiss()
                                model.edit("已从歌单移除") { remove(name, song) }
                            }
                        }
                        if (song.uri != null) MenuRow(Icons.Rounded.DeleteOutline, "从资料库移除", arrow = false) {
                            model.sheet = Sheet.Forget(song)
                        }
                    }
                    is Sheet.AddTo -> {
                        SheetTitle("添加到歌单")
                        MenuRow(Icons.Rounded.AddCircle, "新建歌单") { model.sheet = Sheet.Create(sheet.track) }
                        library.playlists.forEach { (name, songs) ->
                            val exists = songs.any { it.id == sheet.track.id }
                            MenuRow(if (exists) Icons.Rounded.CheckCircle else Icons.AutoMirrored.Rounded.QueueMusic,
                                name, trailing = if (exists) "已添加" else "${songs.size} 首", arrow = false) {
                                dismiss()
                                if (!exists) model.edit("已添加到「$name」") { add(name, sheet.track) }
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun SheetTitle(value: String) = Text(
    value, Modifier.padding(horizontal = Inset, vertical = 8.dp), fontSize = 23.sp, fontWeight = FontWeight.Bold
)

@Composable
private fun Confirm(title: String, description: String, label: String, dismiss: () -> Unit, action: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) }, text = { Text(description) },
        confirmButton = { TextButton({ dismiss(); action() }) { Text(label, color = Accent) } },
        dismissButton = { TextButton(dismiss) { Text("取消") } },
    )
}
