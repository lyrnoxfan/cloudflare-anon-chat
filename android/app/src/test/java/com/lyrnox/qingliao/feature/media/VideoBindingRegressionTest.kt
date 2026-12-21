package com.lyrnox.qingliao.feature.media

import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class VideoBindingRegressionTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun playerCreationInvalidatesViewBindingEvenWithoutPlaybackStateRead() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = VideoPlaybackController(context, CoroutineScope(Dispatchers.Main))
        val observer = SnapshotStateObserver { it() }
        val file = File.createTempFile("binding", ".mp4", context.cacheDir)
        var invalidated = false
        observer.start()
        try {
            observer.observeReads(Any(), { _: Any -> invalidated = true }) {
                assertTrue(controller.player == null)
            }
            controller.load(file)
            Snapshot.sendApplyNotifications()
            assertTrue("Creating a player must invalidate the surface binding", invalidated)
        } finally {
            controller.release()
            observer.stop()
            file.delete()
        }
    }

    @Test fun progressBarSupportsForwardAndBackwardDrag() {
        val seeks = mutableListOf<Long>()
        composeRule.setContent {
            VideoControls(
                state = VideoPlaybackState(VideoStatus.PAUSED, 30_000L, 60_000L),
                onPlayPause = {},
                onSeek = { seeks += it },
            )
        }
        val slider = composeRule.onNodeWithContentDescription("视频进度")
        slider.performTouchInput {
            swipe(Offset(width * 0.5f, centerY), Offset(width * 0.9f, centerY), 500L)
        }
        composeRule.runOnIdle {
            assertTrue("Forward drag must commit a seek", seeks.last() > 30_000L)
        }
        slider.performTouchInput {
            swipe(Offset(width * 0.5f, centerY), Offset(width * 0.1f, centerY), 500L)
        }
        composeRule.runOnIdle {
            assertTrue("Backward drag must commit a seek", seeks.last() < 30_000L)
        }
    }
}
