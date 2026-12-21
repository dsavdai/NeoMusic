package com.elsterlee.neomusic

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage

val Accent = Color(0xFFE5395D)
val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Paper: Color @Composable get() = MaterialTheme.colorScheme.background
val Inset = 21.dp
val LocalNowPlaying = compositionLocalOf<String?> { null }

private val swatches = listOf(
    0xFF622ACB to 0xFFFF978E, 0xFF114F6C to 0xFF59DAB7,
    0xFF9C274F to 0xFFFFC383, 0xFF182656 to 0xFF7FB0FF,
    0xFF423371 to 0xFFCC9DF9, 0xFF204741 to 0xFFA9CB65,
)

/** Paints a silk-like stack of rounded folds, including the daily recommendation artwork. */
private fun DrawScope.folds(start: Color, end: Color) {
    val w = size.width
    val h = size.height
    drawRect(Brush.linearGradient(listOf(start, end), Offset.Zero, Offset(w * .7f, h)))
    fun fold(x: Float, y: Float, radius: Float, alpha: Float) {
        val center = Offset(w * x, h * y)
        drawCircle(
            Brush.radialGradient(
                0f to end.copy(alpha = 0f),
                .59f to end.copy(alpha = .44f * alpha),
                .83f to start.copy(alpha = .64f * alpha),
                .91f to start.copy(alpha = .93f * alpha),
                .95f to end.copy(alpha = alpha),
                1f to end.copy(alpha = 0f),
                center = center, radius = radius * w
            ), radius * w, center,
        )
    }
    fold(1.24f, .12f, 1.15f, .93f)
    fold(-1.15f, -.12f, 1.78f, .88f)
    fold(.96f, 1.45f, 1.14f, .74f)
}

@Composable
fun Silk(modifier: Modifier, seed: String? = null) {
    val colors = seed?.let { swatches[Math.floorMod(it.hashCode(), swatches.size)] }
    Canvas(modifier) {
        if (colors == null) folds(Color(0xFFDC0E68), Color(0xFFFFB4D3))
        else folds(Color(colors.first), Color(colors.second))
    }
}

@Composable
fun Cover(artwork: String?, title: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Silk(Modifier.matchParentSize(), title)
        Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(.47f), tint = Color.White.copy(.92f))
        if (!artwork.isNullOrBlank()) {
            AsyncImage(artwork, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
fun TitleBar(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = if (back != null) 5.dp else Inset, end = 10.dp)
            .heightIn(min = if (back != null) 58.dp else 76.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
        Text(
            title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontSize = if (back != null) 21.sp else 33.sp, fontWeight = FontWeight.Bold,
        )
        actions()
    }
}

@Composable
fun Heading(title: String, click: (() -> Unit)? = null) {
    Row(
        Modifier.then(if (click != null) Modifier.clickable(onClick = click) else Modifier)
            .padding(start = Inset, top = 21.dp, bottom = 10.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        if (click != null) Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
    }
}

@Composable
fun TextPair(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, fontWeight = FontWeight.Medium, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SongRow(model: MusicModel, tracks: List<Track>, index: Int, playlist: String? = null) {
    val song = tracks[index]
    val current = LocalNowPlaying.current == song.id
    Row(
        Modifier.fillMaxWidth().clickable { model.playback.play(tracks, index) }
            .padding(start = Inset, end = 5.dp).heightIn(min = 66.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Cover(song.artwork, song.title, Modifier.fillMaxSize())
            if (current) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(.45f)))
                Icon(Icons.Rounded.GraphicEq, "当前歌曲", tint = Color.White)
            }
        }
        Spacer(Modifier.width(13.dp))
        TextPair(song.title, listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "), Modifier.weight(1f))
        IconButton({ model.sheet = Sheet.Menu(song, playlist) }) {
            Icon(Icons.Rounded.MoreHoriz, "更多操作，" + song.title, Modifier.size(22.dp))
        }
    }
}

@Composable
fun MenuRow(icon: ImageVector, title: String, subtitle: String = "", trailing: String? = null,
            tint: Color = Accent, arrow: Boolean = true, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(horizontal = Inset).heightIn(min = if (subtitle.isBlank()) 55.dp else 68.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(26.dp), tint = tint)
        Spacer(Modifier.width(15.dp))
        TextPair(title, subtitle, Modifier.weight(1f))
        if (trailing != null) Text(trailing, color = Muted, fontSize = 15.sp)
        if (arrow) Icon(Icons.Rounded.ChevronRight, null, tint = Muted.copy(.55f))
    }
}

@Composable
fun EmptyBlock(icon: ImageVector, title: String, description: String = "", action: String? = null, click: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Icon(icon, null, Modifier.size(44.dp), tint = Muted.copy(.7f))
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        if (description.isNotBlank()) Text(description, color = Muted, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) FilledTonalButton(click) { Text(action) }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
    }
}

@Composable
fun Failed(retry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Inset), verticalAlignment = Alignment.CenterVertically) {
        Text("暂时无法连接云音乐", Modifier.weight(1f), fontSize = 14.sp, color = Muted)
        TextButton(retry) { Text("重试") }
    }
}

@Composable
fun FloatingControls(
    model: MusicModel,
    state: PlaybackState,
    sheetController: PlayerSheetController? = null,
    containerHeightPx: () -> Float = { 0f },
) {
    val background = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .96f)
    val blue = if (isSystemInDarkTheme()) Color(0xFF70BCFF) else Color(0xFF0071DE)
    var lastTrack by remember { mutableStateOf(state.track) }
    if (state.track != null) lastTrack = state.track
    val heightProvider by rememberUpdatedState(containerHeightPx)
    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Paper.copy(0f), Paper.copy(.9f), Paper)))
            .padding(horizontal = Inset, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        AnimatedVisibility(
            visible = state.track != null,
            enter = expandVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f),
                expandFrom = Alignment.Bottom,
            ) + fadeIn(tween(220, easing = FastOutSlowInEasing)),
            exit = shrinkVertically(
                animationSpec = tween(180, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Bottom,
            ) + fadeOut(tween(140)),
        ) {
            lastTrack?.let { track ->
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val pressScale by animateFloatAsState(
                    targetValue = if (pressed) 0.97f else 1f,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
                    label = "miniPress",
                )
                val swipeUpModifier = if (sheetController != null) {
                    Modifier.pointerInput(sheetController) {
                        val tracker = VelocityTracker()
                        val thresholdPx = 110.dp.toPx()
                        val flingVelocityPx = 750.dp.toPx()
                        detectVerticalDragGestures(
                            onDragStart = {
                                tracker.resetTracking()
                                sheetController.beginDrag()
                            },
                            onVerticalDrag = { change, delta ->
                                tracker.addPosition(change.uptimeMillis, change.position)
                                val h = heightProvider().takeIf { it > 1f } ?: (size.height * 12f)
                                sheetController.dragBy(delta, h)
                            },
                            onDragCancel = {
                                sheetController.cancelDrag(restoreExpanded = false)
                            },
                            onDragEnd = {
                                val velocityY = tracker.calculateVelocity().y
                                val h = heightProvider().takeIf { it > 1f } ?: (size.height * 12f)
                                val opened = sheetController.endDrag(
                                    velocityYPx = velocityY,
                                    containerHeightPx = h,
                                    fromExpanded = false,
                                    dismissThresholdPx = thresholdPx,
                                    flingVelocityPx = flingVelocityPx,
                                )
                                if (opened) model.playerVisible = true
                            },
                        )
                    }
                } else {
                    Modifier
                }
                Surface(
                    onClick = { model.playerVisible = true },
                    shape = CircleShape,
                    interactionSource = interactionSource,
                    modifier = Modifier.widthIn(max = 530.dp).fillMaxWidth()
                        .graphicsLayer {
                            val p = (sheetController?.progress ?: 0f).coerceIn(0f, 1f)
                            val handoff = (p / 0.35f).coerceIn(0f, 1f)
                            val s = pressScale * (1f - 0.05f * handoff)
                            scaleX = s
                            scaleY = s
                            alpha = 1f - handoff
                            translationY = 10.dp.toPx() * handoff
                        }
                        .then(swipeUpModifier),
                    color = background,
                    border = BorderStroke(.5.dp, Muted.copy(.16f)),
                    shadowElevation = 6.dp,
                ) {
                    Row(Modifier.height(54.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(track.artwork, track.title, Modifier.size(37.dp).clip(RoundedCornerShape(9.dp)))
                        Spacer(Modifier.width(10.dp))
                        TextPair(track.title, track.artist, Modifier.weight(1f))
                        IconButton(model.playback::toggle) {
                            if (state.buffering) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            } else {
                                AnimatedContent(
                                    targetState = state.playing,
                                    transitionSpec = {
                                        (fadeIn(tween(160, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.65f,
                                                animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                                            )) togetherWith
                                            (fadeOut(tween(100)) + scaleOut(targetScale = 0.7f, animationSpec = tween(100)))
                                    },
                                    label = "miniPlayPause",
                                ) { playing ->
                                    Icon(
                                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        if (playing) "暂停" else "播放",
                                        Modifier.size(30.dp),
                                    )
                                }
                            }
                        }
                        IconButton(model.playback::next) { Icon(Icons.Rounded.SkipNext, "下一首", Modifier.size(30.dp)) }
                    }
                }
            }
        }
        Surface(
            shape = CircleShape, color = background, shadowElevation = 8.dp,
            border = BorderStroke(.5.dp, Muted.copy(.18f)), modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
        ) {
            Row(Modifier.padding(5.dp)) {
                Tab.entries.forEach { tab ->
                    val selected = model.tab == tab
                    val tint by animateColorAsState(
                        targetValue = if (selected) blue else MaterialTheme.colorScheme.onSurface,
                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                        label = "tabTint",
                    )
                    val pill by animateColorAsState(
                        targetValue = if (selected) Muted.copy(.12f) else Color.Transparent,
                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                        label = "tabPill",
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.05f else 1f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
                        label = "tabScale",
                    )
                    Column(
                        Modifier.weight(1f).clip(CircleShape)
                            .background(pill)
                            .clickable(role = Role.Tab) { model.select(tab) }
                            .semantics { this.selected = selected }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(when (tab) {
                            Tab.HOME -> Icons.Rounded.Home
                            Tab.LIBRARY -> Icons.Rounded.LibraryMusic
                            Tab.SEARCH -> Icons.Rounded.Search
                        }, null, Modifier.size(25.dp).scale(iconScale), tint = tint)
                        Text(tab.title, color = tint, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
