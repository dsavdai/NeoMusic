package com.elsterlee.neomusic

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import java.time.LocalDate
import java.time.format.DateTimeFormatter

val BottomSpace: Dp @Composable get() = if (LocalNowPlaying.current == null) 105.dp else 166.dp

private val dailyPage = Page.Collection("每日推荐", Source.DAILY)

@Composable
private fun DailyCard(songs: List<Track>, click: () -> Unit) {
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).clickable(onClick = click),
    ) {
        Silk(Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
            Color.Black.copy(.06f), Color.Transparent, Color(0xFF9B003E).copy(.48f)
        ))))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(LocalDate.now().format(DateTimeFormatter.ofPattern("MM / dd")), color = Color.White,
                fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("NeoMusic", color = Color.White, fontWeight = FontWeight.Black,
                fontSize = 15.sp, letterSpacing = (-.7).sp)
        }
        Text("每日推荐", Modifier.align(Alignment.Center), color = Color.White, fontSize = 33.sp,
            fontWeight = FontWeight.Black, letterSpacing = 1.sp)
        Text(
            songs.map { it.artist }.distinct().take(6).joinToString("、").ifEmpty { "每天，从一首新歌开始" },
            Modifier.align(Alignment.BottomStart).padding(16.dp), color = Color.White, fontSize = 14.sp,
            lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FeatureCard(title: String, subtitle: String, image: String?, click: () -> Unit) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).clickable(onClick = click)) {
        Cover(image, title, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .4f to Color.Transparent, 1f to Color.Black.copy(.83f)
        )))
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(subtitle, color = Color.White.copy(.83f), fontSize = 13.sp)
            Spacer(Modifier.height(5.dp))
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                lineHeight = 23.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun CloudList.toPage() = Page.Collection(title, Source.ONLINE_LIST, id, artwork)

@Composable
fun HomeScreen(model: MusicModel, library: LibraryState) {
    val daily = model.daily
    val songs = daily?.getOrNull().orEmpty()
    val lists = model.playlists?.getOrNull().orEmpty()
    val recent = library.history.ifEmpty { library.local }
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item {
            TitleBar("主页") {
                IconButton({ model.open(Page.Account) }, Modifier.padding(end = 3.dp)) {
                    val avatar = model.profile?.avatar
                    if (avatar == null) {
                        Icon(Icons.Rounded.AccountCircle, "账户", Modifier.size(40.dp), tint = Muted.copy(.75f))
                    } else {
                        AsyncImage(avatar, "账户", Modifier.size(38.dp).clip(CircleShape))
                    }
                }
            }
        }
        item {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val w = (maxWidth * .62f).coerceIn(188.dp, 268.dp)
                val card = Modifier.width(w).aspectRatio(.79f)
                    .shadow(9.dp, RoundedCornerShape(18.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = Inset, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item { Box(card) { DailyCard(songs) { model.open(dailyPage) } } }
                    items(lists.take(5)) { list ->
                        Box(card) {
                            FeatureCard(list.title, "精选歌单", list.artwork) { model.open(list.toPage()) }
                        }
                    }
                    if (recent.isNotEmpty()) item {
                        Box(card) {
                            val saved = library.history.isNotEmpty()
                            FeatureCard(if (saved) "最近播放" else "本地音乐", recent.first().title, recent.first().artwork) {
                                model.open(if (saved) Page.Collection("最近播放", Source.HISTORY)
                                    else Page.Collection("本地音乐", Source.SONGS))
                            }
                        }
                    }
                    if (library.local.isEmpty()) item {
                        Box(card) {
                            FeatureCard("导入本地音乐", "离线也能听", null) { model.sheet = Sheet.Import }
                        }
                    }
                }
            }
        }
        if (songs.isNotEmpty()) {
            item { Heading(if (model.profile == null) "今日精选" else "为你推荐") { model.open(dailyPage) } }
            item {
                BoxWithConstraints {
                    val width = (maxWidth * .92f).coerceAtMost(440.dp)
                    LazyRow(contentPadding = PaddingValues(end = Inset)) {
                        items(songs.take(15).indices.step(3).toList()) { start ->
                            Column(Modifier.width(width)) {
                                for (i in start until minOf(start + 3, songs.size)) {
                                    SongRow(model, songs, i)
                                    if (i < start + 2) HorizontalDivider(Modifier.padding(start = 84.dp), color = Muted.copy(.12f))
                                }
                            }
                        }
                    }
                }
            }
        } else if (daily == null) {
            item { Loading() }
        } else if (daily.isFailure) {
            item { Failed(model::refresh) }
        }
        if (recent.isNotEmpty()) {
            item {
                val saved = library.history.isNotEmpty()
                val title = if (saved) "最近播放" else "本地音乐"
                Heading(title) { model.open(Page.Collection(title, if (saved) Source.HISTORY else Source.SONGS)) }
                LazyRow(contentPadding = PaddingValues(horizontal = Inset), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(recent.take(10)) { index, track ->
                        Column(Modifier.width(137.dp).clickable { model.playback.play(recent, index) }) {
                            Cover(track.artwork, track.title, Modifier.size(137.dp).clip(RoundedCornerShape(12.dp)))
                            TextPair(track.title, track.artist, Modifier.padding(top = 7.dp))
                        }
                    }
                }
            }
        }
        if (lists.isNotEmpty()) {
            item { Heading("发现歌单") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = Inset), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    items(lists.drop(if (lists.size > 5) 5 else 0)) { list ->
                        Column(Modifier.width(156.dp).clickable { model.open(list.toPage()) }) {
                            Cover(list.artwork, list.title, Modifier.size(156.dp).clip(RoundedCornerShape(13.dp)))
                            Text(list.title, Modifier.padding(top = 8.dp), fontSize = 15.sp,
                                lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else if (model.playlists?.isFailure == true && daily?.isFailure != true) {
            item { Failed(model::refresh) }
        }
        if (library.local.isEmpty()) item {
            Heading("我的音乐")
            MenuRow(Icons.Rounded.FolderOpen, "导入本地音乐", "选择音频文件或音乐文件夹") { model.sheet = Sheet.Import }
        }
    }
}

@Composable
fun SearchScreen(model: MusicModel, library: LibraryState) {
    val focus = LocalFocusManager.current
    val query = model.query
    val local = remember(query, library.local) { library.local.matching(query) }
    val online = model.results
    val tracks = online?.getOrNull().orEmpty()
    Column {
        TitleBar("搜索")
        TextField(
            value = query, onValueChange = { model.search(it) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = Inset), singleLine = true,
            shape = RoundedCornerShape(17.dp),
            placeholder = { Text("歌曲、艺人或专辑") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton({ model.search("") }) { Icon(Icons.Rounded.Close, "清空搜索") }
            },
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = Muted.copy(.09f), unfocusedContainerColor = Muted.copy(.09f),
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focus.clearFocus()
                model.search(query, true)
            }),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            if (query.isBlank()) {
                item { Heading("浏览曲风") }
                val styles = listOf("华语流行", "摇滚", "电子", "爵士", "古典", "轻音乐", "民谣", "说唱")
                items(styles.chunked(2)) { pair ->
                    Row(Modifier.padding(horizontal = Inset, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEachIndexed { i, style ->
                            Box(
                                Modifier.weight(1f).height(92.dp).clip(RoundedCornerShape(14.dp))
                                    .clickable { focus.clearFocus(); model.search(style, true) },
                            ) {
                                Silk(Modifier.matchParentSize(), style + i)
                                Box(Modifier.matchParentSize().background(Color.Black.copy(.11f)))
                                Icon(Icons.Rounded.Album, null,
                                    Modifier.size(94.dp).align(Alignment.BottomEnd).offset(x = 22.dp, y = 26.dp), tint = Color.White.copy(.3f))
                                Text(style, Modifier.padding(14.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            }
                        }
                    }
                }
            } else {
                if (local.isNotEmpty()) {
                    item { Heading("本地歌曲") }
                    items(local.size) { SongRow(model, local, it) }
                }
                item { Heading("网易云音乐") }
                when {
                    online == null -> item { Loading() }
                    online.isFailure -> item { Failed { model.search(query, true) } }
                    tracks.isEmpty() -> item { EmptyBlock(Icons.Rounded.SearchOff, "未找到相关歌曲", "换个关键词试试") }
                    else -> items(tracks.size) { SongRow(model, tracks, it) }
                }
            }
        }
    }
}
