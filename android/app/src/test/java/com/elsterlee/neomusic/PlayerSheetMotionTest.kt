package com.elsterlee.neomusic

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerSheetMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun springOpensAndClosesCleanly() {
        lateinit var controller: PlayerSheetController
        compose.setContent {
            MaterialTheme {
                controller = rememberPlayerSheetController()
            }
        }
        compose.runOnIdle {
            assertFalse(controller.isActive)
            controller.syncExpanded(true)
        }
        compose.waitForIdle()
        assertTrue(controller.isActive)
        assertTrue(controller.progress > 0.99f)

        compose.runOnIdle { controller.syncExpanded(false) }
        compose.waitForIdle()
        assertFalse(controller.isActive)
        assertTrue(controller.progress < 0.01f)
    }

    @Test fun dragHandoffPreservesOpenCloseAndRubberBandsTop() {
        lateinit var controller: PlayerSheetController
        compose.setContent {
            MaterialTheme {
                controller = rememberPlayerSheetController(initialExpanded = true)
            }
        }
        // Upward drag past fully open applies gentle rubber-band resistance.
        compose.runOnIdle {
            controller.beginDrag()
            controller.dragBy(deltaPx = -300f, containerHeightPx = 1000f)
        }
        compose.waitForIdle()
        assertTrue(controller.progress > 1f)
        assertTrue(controller.progress < 1.05f)

        // Short downward drag settles back open.
        var stayedOpen = false
        compose.runOnIdle {
            controller.beginDrag()
            controller.dragBy(deltaPx = 70f, containerHeightPx = 1000f)
            stayedOpen = controller.endDrag(
                velocityYPx = 120f,
                containerHeightPx = 1000f,
                fromExpanded = true,
                dismissThresholdPx = 220f,
                flingVelocityPx = 1500f,
            )
        }
        compose.waitForIdle()
        assertTrue(stayedOpen)
        assertTrue(controller.progress > 0.99f)

        // Fast downward fling dismisses and settles to 0 without syncExpanded clobbering it.
        var stayedOpenAfterFling = true
        compose.runOnIdle {
            controller.beginDrag()
            controller.dragBy(deltaPx = 90f, containerHeightPx = 1000f)
            stayedOpenAfterFling = controller.endDrag(
                velocityYPx = 2200f,
                containerHeightPx = 1000f,
                fromExpanded = true,
                dismissThresholdPx = 220f,
                flingVelocityPx = 1500f,
            )
            controller.syncExpanded(false)
        }
        compose.waitForIdle()
        assertFalse(stayedOpenAfterFling)
        assertFalse(controller.isActive)
        assertTrue(controller.progress < 0.01f)
    }

    @Test fun miniPlayerSwipeUpCommitsToOpen() {
        lateinit var controller: PlayerSheetController
        compose.setContent {
            MaterialTheme {
                controller = rememberPlayerSheetController(initialExpanded = false)
            }
        }
        var opened = false
        compose.runOnIdle {
            controller.beginDrag()
            controller.dragBy(deltaPx = -260f, containerHeightPx = 1000f)
            opened = controller.endDrag(
                velocityYPx = -1800f,
                containerHeightPx = 1000f,
                fromExpanded = false,
                dismissThresholdPx = 220f,
                flingVelocityPx = 1500f,
            )
            controller.syncExpanded(true)
        }
        compose.waitForIdle()
        assertTrue(opened)
        assertTrue(controller.isActive)
        assertTrue(controller.progress > 0.99f)
    }
}
