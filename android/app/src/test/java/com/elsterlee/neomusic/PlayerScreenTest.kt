package com.elsterlee.neomusic

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h820dp-port")
class PlayerScreenTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var playback: Playback

    private val first = Track("local:first", "清晨", "测试歌手", durationMs = 16_000, uri = "file:///test.wav")
    private val second = Track("123", "午后", "测试歌手")
    private val state = mutableStateOf(PlaybackState(
        track = first, queue = listOf(first, second), playing = true, positionMs = 1_000,
    ))
    private val favorite = mutableStateOf(false)
    private var dismissed = false

    private fun showPlayer() {
        val context = RuntimeEnvironment.getApplication()
        val lrc = File(context.cacheDir, "sample.lrc").apply {
            writeText("[00:00]第一行\n[00:04]第二行")
        }
        LibraryFiles(context).attachLyrics(first, Uri.fromFile(lrc))
        compose.runOnUiThread { playback = Playback(context) }
        compose.setContent {
            MaterialTheme {
                PlayerScreen(
                    state.value, playback, favorite.value, { favorite.value = !favorite.value },
                    onMenu = {}, onClose = { dismissed = true },
                )
            }
        }
    }

    @After fun release() {
        if (::playback.isInitialized) compose.runOnUiThread { playback.close() }
    }

    @Test fun shortDragSpringsBackAndLongDragDismisses() {
        showPlayer()
        val handle = compose.onNodeWithContentDescription("收起播放器")
        val before = handle.fetchSemanticsNode().boundsInRoot
        handle.performTouchInput { swipe(center, center + Offset(0f, height * 1.5f), 450) }
        compose.waitForIdle()
        assertFalse(dismissed)
        assertTrue((handle.fetchSemanticsNode().boundsInRoot.center - before.center).getDistance() < 1f)
        handle.performTouchInput { swipe(center, center + Offset(0f, height * 4f), 550) }
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun playButtonAndQueueFollowTrackChanges() {
        showPlayer()
        compose.onNodeWithContentDescription("暂停").assertExists()
        compose.runOnIdle { state.value = state.value.copy(playing = false) }
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放队列").performClick()
        compose.runOnIdle { state.value = state.value.copy(index = 1, track = second, playing = true) }
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onAllNodesWithText(second.title).assertCountEquals(2)
        compose.onNodeWithContentDescription("隐藏队列").performClick()
        compose.onNode(SemanticsMatcher("album opens lyrics") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == "切换歌词"
        }).assertIsDisplayed()
    }

    @Test fun togglesFavoriteAndShowsMixedQueue() {
        showPlayer()
        compose.onNodeWithText("0:01").assertIsDisplayed()
        compose.onNodeWithContentDescription("收藏").performClick()
        compose.onNodeWithContentDescription("取消收藏").assertExists()
        compose.onNodeWithContentDescription("播放队列").performClick()
        compose.onNodeWithText(second.title).assertIsDisplayed()
        compose.onNodeWithContentDescription("隐藏队列").performClick()
        compose.onNodeWithText(second.title).assertDoesNotExist()
        compose.onNodeWithContentDescription("收起播放器").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test
    @Config(qualifiers = "w820dp-h390dp-land")
    fun landscapeLyricsFollowPlaybackAndSeekBack() {
        showPlayer()
        compose.onNodeWithContentDescription("显示歌词").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("第一行").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("第一行").assertIsDisplayed().assertIsSelected().assertHasClickAction()
        compose.runOnIdle { state.value = state.value.copy(positionMs = 4_000) }
        compose.onNodeWithText("第二行").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { state.value = state.value.copy(positionMs = 0) }
        compose.onNodeWithText("第一行").assertIsSelected()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
    }
}
