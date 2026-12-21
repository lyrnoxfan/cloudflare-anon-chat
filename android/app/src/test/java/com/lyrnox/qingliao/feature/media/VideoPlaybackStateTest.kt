package com.lyrnox.qingliao.feature.media

import android.content.Context
import android.view.LayoutInflater
import android.view.TextureView
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 回归：视频查看器运行在 Dialog 独立窗口，PlayerView 必须用 TextureView 渲染，
 * 否则画面无法合成，只显示黑屏。同时验证状态机的时间轴计算。
 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoPlaybackStateTest {

    @Test
    fun viewerLayoutRendersWithTextureView() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = LayoutInflater.from(context)
            .inflate(R.layout.view_qingliao_video_player, null) as PlayerView

        assertTrue(
            "player view must use TextureView inside the Dialog window",
            view.videoSurfaceView is TextureView,
        )
    }

    @Test
    fun progressTracksPositionWithinBounds() {
        val state = VideoPlaybackState(
            status = VideoStatus.PLAYING,
            positionMs = 1500L,
            durationMs = 6000L,
        )
        assertEquals(0.25f, state.progress, 0.0001f)
        assertTrue(state.isPlaying)
        assertEquals(1f, state.copy(positionMs = 999_999L).progress, 0.0001f)
        assertEquals(0f, state.copy(durationMs = 0L).progress, 0.0001f)
    }
}
