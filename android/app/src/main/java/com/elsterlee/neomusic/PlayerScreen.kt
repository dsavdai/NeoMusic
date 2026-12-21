package com.elsterlee.neomusic

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private enum class Pane { Album, Lyrics, Queue }

@Composable
fun PlayerScreen(
    state: PlaybackState,
    playback: Playback,
    favorite: Boolean,
    onFavorite: () -> Unit,
    onMenu: (Track) -> Unit,
    onClose: () -> Unit,
    lyricsVersion: Int = 0,
    sheetController: PlayerSheetController? = null,
) {
    val track = state.track
    if (track == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var pane by rememberSaveable { mutableStateOf(Pane.Album) }
    fun switchTo(next: Pane) { pane = if (pane == next) Pane.Album else next }
    BackHandler(enabled = sheetController?.isActive ?: true) {
        if (pane == Pane.Album) onClose() else pane = Pane.Album
    }

    val close by rememberUpdatedState(onClose)
    val scope = rememberCoroutineScope()
    val dragOffsetY = remember { Animatable(0f) }
    val dismiss = Modifier.pointerInput(sheetController) {
        val tracker = VelocityTracker()
        val thresholdPx = 110.dp.toPx()
        val flingVelocityPx = 750.dp.toPx()
        detectVerticalDragGestures(
            onDragStart = {
                tracker.resetTracking()
                if (sheetController != null) {
                    sheetController.beginDrag()
                } else {
                    scope.launch { dragOffsetY.stop() }
                }
            },
            onVerticalDrag = { change, delta ->
                tracker.addPosition(change.uptimeMillis, change.position)
                if (sheetController != null) {
                    sheetController.dragBy(delta, size.height.toFloat())
                } else {
                    scope.launch {
                        val next = (dragOffsetY.value + delta).coerceAtLeast(0f)
                        dragOffsetY.snapTo(next)
                    }
                }
            },
            onDragCancel = {
                if (sheetController != null) {
                    sheetController.cancelDrag(restoreExpanded = true)
                } else {
                    scope.launch {
                        dragOffsetY.animateTo(0f, spring(dampingRatio = 0.80f, stiffness = 380f))
                    }
                }
            },
            onDragEnd = {
                val velocityY = tracker.calculateVelocity().y
                if (sheetController != null) {
                    val stayOpen = sheetController.endDrag(
                        velocityYPx = velocityY,
                        containerHeightPx = size.height.toFloat(),
                        fromExpanded = true,
                        dismissThresholdPx = thresholdPx,
                        flingVelocityPx = flingVelocityPx,
                    )
                    if (!stayOpen) close()
                } else {
                    if (dragOffsetY.value > thresholdPx || velocityY > flingVelocityPx) {
                        close()
                    } else {
                        scope.launch {
                            dragOffsetY.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.80f, stiffness = 380f),
                                initialVelocity = velocityY.coerceIn(-4000f, 4000f),
                            )
                        }
                    }
                }
            },
        )
    }
    val standaloneTransform = if (sheetController == null) {
        Modifier.graphicsLayer {
            val offset = dragOffsetY.value
            val progress = (offset / 900f).coerceIn(0f, 1f)
            translationY = offset
            val s = 1f - 0.04f * progress
            scaleX = s
            scaleY = s
            if (offset > 0f) {
                shape = RoundedCornerShape((28f * progress).dp)
                clip = true
            }
        }
    } else {
        Modifier
    }
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(
            Modifier.fillMaxSize()
                .then(standaloneTransform)
                .then(dismiss),
        ) {
            Backdrop(track.artwork)
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val wide = maxWidth > maxHeight && maxWidth >= 540.dp
                val compact = maxHeight < 600.dp
                val panel = pane != Pane.Album
                val art: @Composable () -> Unit = {
                    AlbumArt(track, state.playing) { switchTo(Pane.Lyrics) }
                }
                val controls: @Composable () -> Unit = {
                    Transport(state, playback, compact)
                }
                Column(
                    Modifier.align(Alignment.Center).widthIn(max = if (wide) 1050.dp else 520.dp)
                        .fillMaxSize().padding(horizontal = if (maxWidth < 360.dp) 20.dp else 30.dp),
                ) {
                    Box(
                        Modifier.align(Alignment.CenterHorizontally)
                            .size(108.dp, if (compact) 32.dp else 44.dp)
                            .semantics { contentDescription = "收起播放器" }.clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Spacer(Modifier.size(56.dp, 4.dp).background(Color.White.copy(.48f), CircleShape))
                    }
                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        if (wide) {
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                Box(Modifier.weight(1f)) { art() }
                                if (panel) controls()
                            }
                            Spacer(Modifier.width(32.dp))
                        }
                        Column(
                            Modifier.weight(if (wide) 1.18f else 1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            if (wide || panel) {
                                SongHeader(track, !wide, favorite, onFavorite, { onMenu(track) }) {
                                    pane = Pane.Album
                                }
                            }
                            if (panel || !wide) {
                                AnimatedContent(
                                    targetState = pane,
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    contentAlignment = Alignment.Center,
                                    transitionSpec = {
                                        (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                animationSpec = spring(dampingRatio = 0.88f, stiffness = 380f),
                                            )) togetherWith
                                            (fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                                                scaleOut(targetScale = 0.97f, animationSpec = tween(150)))
                                    },
                                    label = "pane",
                                ) { targetPane ->
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        when (targetPane) {
                                            Pane.Album -> art()
                                            Pane.Lyrics -> key(track.id, lyricsVersion) {
                                                LyricsPane(track, state.positionMs, playback::seek)
                                            }
                                            Pane.Queue -> QueuePane(state, playback)
                                        }
                                    }
                                }
                            }
                            if (!wide && !panel) {
                                Spacer(Modifier.height(if (compact) 8.dp else 20.dp))
                                SongHeader(track, false, favorite, onFavorite, { onMenu(track) }) {}
                            }
                            if (!wide || !panel) controls()
                            Modes(state, playback, pane, ::switchTo)
                        }
                    }
                    Spacer(Modifier.height(if (compact) 4.dp else 16.dp))
                }
            }
        }
    }
}

@Composable
private fun Backdrop(artwork: String?) {
    val context = LocalContext.current
    val fallback = Color(0xff525777) to Color(0xff262938)
    val colors by produceState(fallback, artwork) {
        value = if (artwork.isNullOrBlank()) fallback else withContext(Dispatchers.IO) {
            val request = ImageRequest.Builder(context).data(artwork).allowHardware(false).size(48).build()
            val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
            if (bitmap == null) fallback else {
                val top = lerp(Color(0xff23232c), bitmap.sample(0), .32f)
                val bottom = lerp(Color(0xff10111a), bitmap.sample(1), .22f)
                top to bottom
            }
        }
    }
    val top by animateColorAsState(colors.first, tween(900, easing = FastOutSlowInEasing), label = "top")
    val bottom by animateColorAsState(colors.second, tween(900, easing = FastOutSlowInEasing), label = "bottom")
    Spacer(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, bottom))))
}

// A bounded grid keeps palette extraction cheap even when Coil returns a full-size cached bitmap.
private fun Bitmap.sample(half: Int): Color {
    var r = 0f
    var g = 0f
    var b = 0f
    for (y in 0..3) for (x in 0..7) {
        val color = Color(getPixel((2 * x + 1) * width / 16, (8 * half + 2 * y + 1) * height / 16))
        r += color.red
        g += color.green
        b += color.blue
    }
    return Color(r / 32, g / 32, b / 32)
}

@Composable
private fun AlbumArt(track: Track, playing: Boolean, onClick: () -> Unit) {
    val scale by animateFloatAsState(
        targetValue = if (playing) 1f else .88f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
        label = "cover",
    )
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(14.dp)
        Crossfade(
            targetState = track,
            modifier = Modifier.size(minOf(maxWidth, maxHeight)).scale(scale).shadow(18.dp, shape)
                .clip(shape).clickable(onClickLabel = "切换歌词", onClick = onClick),
            animationSpec = tween(420, easing = FastOutSlowInEasing),
            label = "album",
        ) { song ->
            Cover(song.artwork, song.title, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun SongHeader(
    track: Track, smallCover: Boolean, favorite: Boolean, onFavorite: () -> Unit,
    onMenu: () -> Unit, onCover: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (smallCover) {
            Cover(
                track.artwork, track.title,
                Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "返回封面", onClick = onCover),
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(track.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, fontSize = 16.sp, color = Color.White.copy(.76f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Action(if (favorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
            if (favorite) "取消收藏" else "收藏", onClick = onFavorite)
        Action(Icons.Rounded.MoreHoriz, "歌曲选项", onClick = onMenu)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Transport(state: PlaybackState, playback: Playback, compact: Boolean) {
    val track = state.track ?: return
    val duration = (state.durationMs.takeIf { it > 0 } ?: track.durationMs).coerceAtLeast(0L)
    var drag by remember(track.id) { mutableStateOf<Float?>(null) }
    val progress = drag ?: (state.positionMs.toFloat() / duration.coerceAtLeast(1L)).coerceIn(0f, 1f)
    val elapsed = drag?.let { (it * duration).toLong() } ?: state.positionMs
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(if (compact) 54.dp else 62.dp)) {
            Slider(
                value = progress,
                onValueChange = { drag = it },
                onValueChangeFinished = {
                    drag?.let { playback.seek((duration * it).toLong()) }
                    drag = null
                },
                enabled = duration > 0,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "播放进度" },
                thumb = { Spacer(Modifier.size(0.dp)) },
                track = {
                    val trackHeight by animateDpAsState(
                        targetValue = if (drag == null) 6.dp else 11.dp,
                        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
                        label = "progressHeight",
                    )
                    Box(Modifier.fillMaxWidth().height(trackHeight)
                        .clip(CircleShape).background(Color.White.copy(.26f))) {
                        Spacer(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color.White.copy(.88f)))
                    }
                },
            )
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                if (state.error == null) {
                    Text(formatTime(elapsed), color = Color.White.copy(.7f), fontSize = 12.sp)
                    Text(
                        if (track.uri == null) "云音乐" else "本地音乐",
                        Modifier.weight(1f), color = Color.White.copy(.84f), fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                    Text(if (duration > 0) "−" + formatTime(duration - elapsed) else "–:––",
                        fontSize = 12.sp, color = Color.White.copy(.7f))
                } else {
                    Text(state.error, Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                        fontSize = 12.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(if (compact) 62.dp else 92.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Action(Icons.Rounded.SkipPrevious, "上一首", size = 42.dp, onClick = playback::previous)
            Box(contentAlignment = Alignment.Center) {
                if (state.buffering) CircularProgressIndicator(
                    Modifier.size(54.dp), color = Color.White.copy(.7f), strokeWidth = 2.dp,
                )
                Action(
                    if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (state.playing) "暂停" else "播放", size = if (compact) 46.dp else 58.dp,
                    morphIcon = true,
                    onClick = playback::toggle,
                )
            }
            Action(Icons.Rounded.SkipNext, "下一首", size = 42.dp, onClick = playback::next)
        }
    }
}

@Composable
private fun Modes(state: PlaybackState, playback: Playback, pane: Pane, onPane: (Pane) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
        Action(Icons.Rounded.Lyrics, if (pane == Pane.Lyrics) "隐藏歌词" else "显示歌词",
            active = pane == Pane.Lyrics) { onPane(Pane.Lyrics) }
        Action(Icons.Rounded.Shuffle, if (state.shuffle) "关闭随机播放" else "随机播放",
            active = state.shuffle, onClick = playback::toggleShuffle)
        val repeat = when (state.repeat) {
            Player.REPEAT_MODE_ONE -> "单曲循环"
            Player.REPEAT_MODE_ALL -> "列表循环"
            else -> "顺序播放"
        }
        Action(if (state.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            "播放模式，当前$repeat", active = state.repeat != Player.REPEAT_MODE_OFF,
            onClick = playback::cycleRepeat)
        Action(Icons.AutoMirrored.Rounded.QueueMusic, if (pane == Pane.Queue) "隐藏队列" else "播放队列",
            active = pane == Pane.Queue) { onPane(Pane.Queue) }
    }
}

@Composable
private fun Action(
    icon: ImageVector,
    label: String,
    size: Dp = 25.dp,
    active: Boolean = false,
    morphIcon: Boolean = false,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 500f),
        label = "actionScale",
    )
    val pillColor by animateColorAsState(
        targetValue = if (active) Color.White.copy(.22f) else Color.Transparent,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "actionPill",
    )
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(maxOf(48.dp, size + 8.dp)).scale(scale),
        interactionSource = interactionSource,
    ) {
        Box(
            Modifier.background(pillColor, RoundedCornerShape(9.dp))
                .padding(4.dp),
        ) {
            if (morphIcon) {
                AnimatedContent(
                    targetState = icon to label,
                    transitionSpec = {
                        (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.65f,
                                animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                            )) togetherWith
                            (fadeOut(tween(110)) + scaleOut(targetScale = 0.7f, animationSpec = tween(110)))
                    },
                    label = "iconMorph",
                ) { (targetIcon, targetLabel) ->
                    Icon(targetIcon, targetLabel, Modifier.size(size), tint = Color.White)
                }
            } else {
                Icon(icon, label, Modifier.size(size), tint = Color.White)
            }
        }
    }
}

@Composable
private fun QueuePane(state: PlaybackState, playback: Playback) {
    val list = rememberLazyListState()
    LaunchedEffect(state.index) { list.animateScrollToItem(state.index.coerceAtLeast(0)) }
    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
        Text("播放队列  ·  ${state.queue.size} 首", fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(.8f), fontSize = 14.sp)
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            itemsIndexed(state.queue) { index, song ->
                val current = index == state.index
                val rowColor by animateColorAsState(
                    targetValue = if (current) Color.White.copy(.14f) else Color.Transparent,
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    label = "queueRow",
                )
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(rowColor)
                        .clickable { playback.jump(index) }.padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(song.artwork, song.title, Modifier.size(42.dp).clip(RoundedCornerShape(6.dp)))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = Color.White.copy(.7f), fontSize = 13.sp)
                    }
                    if (current) {
                        Icon(Icons.Rounded.GraphicEq, "当前歌曲", Modifier.padding(horizontal = 12.dp))
                    }
                    Action(Icons.Rounded.Close, "移出队列", size = 18.dp) { playback.remove(index) }
                }
            }
        }
    }
}

@Composable
private fun LyricsPane(track: Track, positionMs: Long, onSeek: (Long) -> Unit) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<Result<List<LyricLine>>?>(null, attempt) {
        value = null
        value = loadRemote {
            parseLyrics(if (track.uri == null) Cloud.lyrics(track.id.toLong()) else Library.lyrics(context, track))
        }
    }
    val lines = result?.getOrNull()
    when {
        result == null -> CircularProgressIndicator(color = Color.White)
        lines.isNullOrEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(when {
                result?.isFailure == true -> "歌词载入失败"
                track.uri == null -> "暂无歌词"
                else -> "可从歌曲菜单添加歌词，或导入含同名 LRC 文件的文件夹。"
            }, textAlign = TextAlign.Center, color = Color.White.copy(.85f))
            TextButton(onClick = { attempt++ }) { Text("重新载入", color = Color.White) }
        }
        else -> LyricRows(lines, lines.activeLine(positionMs), onSeek)
    }
}

@Composable
private fun LyricRows(lines: List<LyricLine>, current: Int, onSeek: (Long) -> Unit) {
    val timed = lines.first().timeMs != null
    val list = rememberLazyListState(current.coerceAtLeast(0))
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(dragging) {
        if (dragging) follow = false
        else if (!follow) {
            snapshotFlow { list.isScrollInProgress }.first { !it }
            delay(3500)
            follow = true
        }
    }
    LaunchedEffect(current, follow) {
        if (follow && timed) list.animateScrollToItem(current.coerceAtLeast(0))
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val small = maxHeight < 230.dp
        val fade = remember {
            Brush.verticalGradient(0f to Color.Transparent, .1f to Color.Black,
                .86f to Color.Black, 1f to Color.Transparent)
        }
        LazyColumn(
            Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(fade, blendMode = BlendMode.DstIn)
                },
            state = list,
            contentPadding = if (timed) PaddingValues(top = maxHeight * .22f, bottom = maxHeight * .72f)
                else PaddingValues(vertical = 16.dp),
        ) {
            itemsIndexed(lines) { index, line ->
                val isActive = timed && follow && current == index
                val opacity by animateFloatAsState(
                    when {
                        !timed || !follow -> .85f
                        current == index -> 1f
                        abs(current - index) == 1 -> .58f
                        else -> .36f
                    },
                    tween(320, easing = FastOutSlowInEasing),
                    label = "lyric",
                )
                val lineScale by animateFloatAsState(
                    targetValue = if (!timed || !follow || isActive) 1f else 0.96f,
                    animationSpec = spring(dampingRatio = 0.88f, stiffness = 320f),
                    label = "lyricScale",
                )
                val tap = line.timeMs?.let { time ->
                    Modifier.clickable(onClickLabel = "跳转至 ${formatTime(time)}") {
                        onSeek(time)
                        follow = true
                    }
                } ?: Modifier
                Text(
                    line.text, Modifier.fillMaxWidth()
                        .graphicsLayer {
                            scaleX = lineScale
                            scaleY = lineScale
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .then(tap)
                        .semantics { if (timed) selected = current == index }
                        .padding(vertical = if (small) 9.dp else 14.dp),
                    fontWeight = FontWeight.Bold, fontSize = if (small) 22.sp else 27.sp,
                    lineHeight = if (small) 29.sp else 36.sp, color = Color.White.copy(opacity),
                )
            }
        }
    }
}
