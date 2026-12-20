package com.elsterlee.neomusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.receiveAsFlow

class MainActivity : ComponentActivity() {
    private val model by viewModels<MusicModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val lightBars = !dark && !model.playerVisible
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
            val scheme = if (dark) darkColorScheme(
                primary = Color(0xFFFF6886), onPrimary = Color.Black, background = Color(0xFF101014),
                surface = Color(0xFF101014), surfaceContainerHigh = Color(0xFF28282E),
                onSurfaceVariant = Color(0xFFB1AFB8),
            ) else lightColorScheme(
                primary = Accent, background = Color.White, surface = Color.White,
                surfaceContainerHigh = Color(0xFFFAFAFC), onSurface = Color(0xFF151519),
                onSurfaceVariant = Color(0xFF71717B),
            )
            MaterialTheme(colorScheme = scheme) { NeoMusic(model) }
        }
    }
}

@Composable
private fun NeoMusic(model: MusicModel) {
    val state by model.playback.state.collectAsStateWithLifecycle()
    val library by model.library.state.collectAsStateWithLifecycle()
    val host = remember { SnackbarHostState() }
    val savedTabs = rememberSaveableStateHolder()
    val player = model.playerVisible
    val page = model.page
    BackHandler(!player && (page != null || model.tab != Tab.HOME)) { model.back() }
    LaunchedEffect(model) {
        withFrameNanos { }
        model.start()
        model.messages.receiveAsFlow().collect { host.showSnackbar(it, duration = SnackbarDuration.Short) }
    }
    Surface(Modifier.fillMaxSize(), color = Paper) {
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalNowPlaying provides state.track?.id) {
                val fullscreen = page is Page.Login || page is Page.Notice
                Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
                        when (page) {
                            null -> savedTabs.SaveableStateProvider(model.tab.name) {
                                when (model.tab) {
                                    Tab.HOME -> HomeScreen(model, library)
                                    Tab.LIBRARY -> LibraryScreen(model, library)
                                    Tab.SEARCH -> SearchScreen(model, library)
                                }
                            }
                            Page.Account -> AccountScreen(model)
                            Page.Login -> LoginScreen(model)
                            is Page.Notice -> NoticeScreen(model, page)
                            is Page.Groups -> GroupScreen(model, library, page.albums)
                            is Page.Collection -> key(page) { CollectionScreen(model, library, page) }
                        }
                    }
                    if (!fullscreen) Box(Modifier.align(Alignment.BottomCenter)) { FloatingControls(model, state) }
                    if (model.importing) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                }
                if (player) {
                    PlayerScreen(
                        state, model.playback, library.favorites.any { it.id == state.track?.id },
                        onFavorite = { state.track?.let { model.edit { toggleFavorite(it) } } },
                        onMenu = { model.sheet = Sheet.Menu(it) },
                        onClose = { model.playerVisible = false },
                        lyricsVersion = model.lyricsVersion,
                    )
                }
                SnackbarHost(host, Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                    .padding(bottom = if (player || fullscreen) 8.dp else BottomSpace))
                MusicActions(model, library)
            }
        }
    }
}
