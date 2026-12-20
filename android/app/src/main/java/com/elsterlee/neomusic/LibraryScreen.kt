package com.elsterlee.neomusic

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
fun LibraryScreen(model: MusicModel, library: LibraryState) {
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item {
            TitleBar("资料库") {
                IconButton({ model.sheet = Sheet.Import }, enabled = !model.importing) {
                    Icon(Icons.Rounded.CreateNewFolder, "导入音乐", tint = Accent)
                }
                IconButton({ model.open(Page.Account) }) { Icon(Icons.Rounded.AccountCircle, "账户", Modifier.size(30.dp)) }
            }
        }
        item {
            MenuRow(Icons.Rounded.MusicNote, "本地歌曲", trailing = library.local.size.toString()) {
                model.open(Page.Collection("本地歌曲", Source.SONGS))
            }
            MenuRow(Icons.Rounded.Album, "专辑") { model.open(Page.Groups(true)) }
            MenuRow(Icons.Rounded.Person, "艺人") { model.open(Page.Groups(false)) }
            MenuRow(Icons.Rounded.Star, "我的收藏", trailing = library.favorites.size.toString()) {
                model.open(Page.Collection("我的收藏", Source.FAVORITES))
            }
            MenuRow(Icons.Rounded.History, "最近播放") { model.open(Page.Collection("最近播放", Source.HISTORY)) }
            HorizontalDivider(Modifier.padding(horizontal = Inset, vertical = 9.dp), color = Muted.copy(.16f))
            MenuRow(Icons.Rounded.FolderOpen, if (model.importing) "正在导入…" else "导入本地音乐",
                "文件或文件夹，支持同名 LRC 歌词") { if (!model.importing) model.sheet = Sheet.Import }
        }
        item {
            Heading("本机歌单")
            MenuRow(Icons.Rounded.AddCircle, "新建歌单", arrow = false) { model.sheet = Sheet.Create() }
        }
        items(library.playlists.keys.toList()) { name ->
            val tracks = library.playlists[name].orEmpty()
            AlbumRow(name, tracks) { model.open(Page.Collection(name, Source.PLAYLIST)) }
        }
        item { Heading("云音乐歌单") }
        if (model.profile == null) {
            item { MenuRow(Icons.Rounded.CloudQueue, "登录网易云音乐", "访问你创建和收藏的歌单") { model.open(Page.Login) } }
        } else {
            val lists = model.userLists
            when {
                lists == null -> item { Loading() }
                lists.isFailure -> item { Failed(model::refresh) }
                lists.getOrNull().isNullOrEmpty() -> item { EmptyBlock(Icons.Rounded.LibraryMusic, "还没有云音乐歌单") }
                else -> items(lists.getOrThrow()) { list ->
                    AlbumRow(list.title, emptyList(), list.artwork, list.subtitle) { model.open(list.toPage()) }
                }
            }
        }
    }
}

@Composable
private fun AlbumRow(title: String, tracks: List<Track>, artwork: String? = tracks.firstOrNull()?.artwork,
                     subtitle: String = "${tracks.size} 首", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Inset, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(artwork, title, Modifier.size(59.dp).clip(RoundedCornerShape(10.dp)))
        Spacer(Modifier.width(13.dp))
        TextPair(title, subtitle, Modifier.weight(1f))
        Icon(Icons.Rounded.ChevronRight, null, tint = Muted.copy(.55f))
    }
}

@Composable
fun GroupScreen(model: MusicModel, library: LibraryState, albums: Boolean) {
    val groups = remember(library.local, albums) {
        library.local.groupBy {
            if (albums) it.album.ifBlank { "未知专辑" } else it.artist.ifBlank { "未知艺人" }
        }.toSortedMap()
    }
    Column {
        TitleBar(if (albums) "专辑" else "艺人", model::back)
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            if (groups.isEmpty()) item { ImportBlock(model) }
            items(groups.keys.toList()) { name ->
                AlbumRow(name, groups.getValue(name)) {
                    model.open(Page.Collection(name, if (albums) Source.ALBUM else Source.ARTIST))
                }
            }
        }
    }
}

@Composable
private fun ImportBlock(model: MusicModel) {
    EmptyBlock(Icons.Rounded.LibraryMusic, "还没有本地歌曲", "从设备选择音乐文件或文件夹，无需登录。", "导入音乐") {
        model.sheet = Sheet.Import
    }
}

@Composable
fun CollectionScreen(model: MusicModel, library: LibraryState, page: Page.Collection) {
    var attempt by remember { mutableIntStateOf(0) }
    val remote by produceState<Result<List<Track>>?>(null, page, attempt) {
        value = null
        value = when (page.source) {
            Source.ONLINE_LIST -> loadRemote { Cloud.playlist(page.id) }
            Source.ONLINE_ARTIST -> loadRemote { Cloud.artist(page.id) }
            else -> null
        }
    }
    val data = when (page.source) {
        Source.ONLINE_LIST, Source.ONLINE_ARTIST -> remote
        Source.DAILY -> model.daily
        else -> remember(library, page) { Result.success(library.songsFor(page)) }
    }
    val songs = data?.getOrNull().orEmpty()
    val playlist = page.title.takeIf { page.source == Source.PLAYLIST }
    val cover = page.artwork ?: songs.firstOrNull()?.artwork
    Column {
        TitleBar(page.title, model::back) {
            if (playlist != null) IconButton({ model.sheet = Sheet.Delete(playlist) }) {
                Icon(Icons.Rounded.DeleteOutline, "删除歌单")
            }
            if (page.source == Source.SONGS) IconButton({ model.sheet = Sheet.Import }) {
                Icon(Icons.Rounded.Add, "导入音乐")
            }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            when {
                data == null -> item { Loading() }
                data.isFailure -> item {
                    Failed { if (page.source == Source.DAILY) model.refresh() else attempt++ }
                }
                songs.isEmpty() -> item {
                    when (page.source) {
                        Source.SONGS -> ImportBlock(model)
                        Source.FAVORITES -> EmptyBlock(Icons.Rounded.StarOutline, "还没有收藏", "在播放器中点亮星标，歌曲就会出现在这里。")
                        Source.HISTORY -> EmptyBlock(Icons.Rounded.History, "还没有播放记录")
                        Source.PLAYLIST -> EmptyBlock(Icons.AutoMirrored.Rounded.QueueMusic, "歌单还是空的",
                            "轻点歌曲旁的「···」，选择「添加到歌单」。本地和在线歌曲可以放在一起。", "查找歌曲") {
                            model.select(Tab.SEARCH)
                        }
                        else -> EmptyBlock(Icons.Rounded.LibraryMusic, "暂无可显示的歌曲")
                    }
                }
                else -> {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Inset, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val shape = if (page.source == Source.ARTIST || page.source == Source.ONLINE_ARTIST)
                                CircleShape else RoundedCornerShape(15.dp)
                            val art = Modifier.size(116.dp).clip(shape)
                            if (page.source == Source.DAILY) Silk(art) else Cover(cover, page.title, art)
                            Spacer(Modifier.width(18.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(page.title, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 2, lineHeight = 25.sp, overflow = TextOverflow.Ellipsis)
                                val prefix = if (page.source == Source.ONLINE_ARTIST) "热门歌曲 · " else ""
                                Text("$prefix${songs.size} 首", fontSize = 14.sp, color = Muted)
                            }
                        }
                        Row(Modifier.padding(horizontal = Inset, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button({
                                if (model.playback.state.value.shuffle) model.playback.toggleShuffle()
                                model.playback.play(songs)
                            }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.PlayArrow, null)
                                Text("播放全部")
                            }
                            FilledTonalButton({
                                if (!model.playback.state.value.shuffle) model.playback.toggleShuffle()
                                model.playback.play(songs, songs.indices.random())
                            }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Shuffle, null)
                                Spacer(Modifier.width(4.dp))
                                Text("随机")
                            }
                        }
                    }
                    items(songs.size) { SongRow(model, songs, it, playlist) }
                }
            }
        }
    }
}
