package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 聊天 UI 专用矢量图标集（24dp 网格，2dp 圆头描边，Material 风格）。
 *
 * 不依赖 material-icons-extended，避免额外依赖；颜色由 `Icon(tint = ...)` 统一着色，
 * 所有图标按钮都必须传入 contentDescription。
 */
object ChatIcons {
    private fun strokeIcon(
        name: String,
        strokeWidth: Float = 2f,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }.build()

    private fun fillIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                stroke = null,
                pathBuilder = block,
            )
        }.build()

    val Back: ImageVector by lazy {
        strokeIcon("ChatBack") {
            moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f)
        }
    }

    val Search: ImageVector by lazy {
        strokeIcon("ChatSearch") {
            moveTo(4.5f, 11f)
            arcToRelative(6.5f, 6.5f, 0f, true, true, 13f, 0f)
            arcToRelative(6.5f, 6.5f, 0f, true, true, -13f, 0f)
            moveTo(16f, 16f); lineTo(21f, 21f)
        }
    }

    val More: ImageVector by lazy {
        strokeIcon("ChatMore", strokeWidth = 3.2f) {
            moveTo(12f, 5f); lineTo(12f, 5.02f)
            moveTo(12f, 12f); lineTo(12f, 12.02f)
            moveTo(12f, 19f); lineTo(12f, 19.02f)
        }
    }

    val Attach: ImageVector by lazy {
        strokeIcon("ChatAttach") {
            moveTo(21.44f, 11.05f)
            lineTo(12.25f, 20.24f)
            arcToRelative(6f, 6f, 0f, false, true, -8.49f, -8.49f)
            lineTo(12.95f, 2.56f)
            arcToRelative(4f, 4f, 0f, false, true, 5.66f, 5.66f)
            lineTo(9.41f, 17.41f)
            arcToRelative(2f, 2f, 0f, false, true, -2.83f, -2.83f)
            lineTo(15.07f, 6.1f)
        }
    }

    val Mic: ImageVector by lazy {
        strokeIcon("ChatMic") {
            moveTo(12f, 2.5f)
            arcToRelative(2.8f, 2.8f, 0f, false, true, 2.8f, 2.8f)
            lineTo(14.8f, 11f)
            arcToRelative(2.8f, 2.8f, 0f, false, true, -5.6f, 0f)
            lineTo(9.2f, 5.3f)
            arcToRelative(2.8f, 2.8f, 0f, false, true, 2.8f, -2.8f)
            moveTo(19f, 10.5f); lineTo(19f, 12f)
            arcToRelative(7f, 7f, 0f, false, true, -14f, 0f)
            lineTo(5f, 10.5f)
            moveTo(12f, 19f); lineTo(12f, 22f)
            moveTo(8f, 22f); lineTo(16f, 22f)
        }
    }

    val Send: ImageVector by lazy {
        strokeIcon("ChatSend") {
            moveTo(12f, 19f); lineTo(12f, 5f)
            moveTo(5.5f, 11.5f); lineTo(12f, 5f); lineTo(18.5f, 11.5f)
        }
    }

    val ArrowDown: ImageVector by lazy {
        strokeIcon("ChatArrowDown") {
            moveTo(12f, 5f); lineTo(12f, 19f)
            moveTo(5.5f, 12.5f); lineTo(12f, 19f); lineTo(18.5f, 12.5f)
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("ChatClose") {
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("ChatCheck", strokeWidth = 2.2f) {
            moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7f)
        }
    }

    val Clock: ImageVector by lazy {
        strokeIcon("ChatClock") {
            moveTo(3.5f, 12f)
            arcToRelative(8.5f, 8.5f, 0f, true, true, 17f, 0f)
            arcToRelative(8.5f, 8.5f, 0f, true, true, -17f, 0f)
            moveTo(12f, 7.2f); lineTo(12f, 12.2f); lineTo(15.4f, 14.2f)
        }
    }

    val Error: ImageVector by lazy {
        strokeIcon("ChatError") {
            moveTo(3f, 12f)
            arcToRelative(9f, 9f, 0f, true, true, 18f, 0f)
            arcToRelative(9f, 9f, 0f, true, true, -18f, 0f)
            moveTo(12f, 7.2f); lineTo(12f, 13f)
            moveTo(12f, 16.6f); lineTo(12f, 16.72f)
        }
    }

    val Retry: ImageVector by lazy {
        strokeIcon("ChatRetry") {
            moveTo(20f, 12f)
            arcToRelative(8f, 8f, 0f, true, true, -2.4f, -5.7f)
            moveTo(20f, 4f); lineTo(20f, 9f); lineTo(15f, 9f)
        }
    }

    val Copy: ImageVector by lazy {
        strokeIcon("ChatCopy") {
            moveTo(9f, 9f); lineTo(19f, 9f); lineTo(19f, 19f); lineTo(9f, 19f); close()
            moveTo(5f, 15f); lineTo(5f, 5f); lineTo(15f, 5f)
        }
    }

    val Delete: ImageVector by lazy {
        strokeIcon("ChatDelete") {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f)
            moveTo(6.5f, 7f); lineTo(7.5f, 20f); lineTo(16.5f, 20f); lineTo(17.5f, 7f)
            moveTo(10f, 11f); lineTo(10f, 16f)
            moveTo(14f, 11f); lineTo(14f, 16f)
        }
    }

    val Save: ImageVector by lazy {
        strokeIcon("ChatSave") {
            moveTo(12f, 3f); lineTo(12f, 15f)
            moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f)
            moveTo(4f, 20f); lineTo(20f, 20f)
        }
    }

    val OpenExternal: ImageVector by lazy {
        strokeIcon("ChatOpenExternal") {
            moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f)
            moveTo(20f, 4f); lineTo(11f, 13f)
            moveTo(18f, 14f); lineTo(18f, 19f); lineTo(5f, 19f); lineTo(5f, 6f); lineTo(10f, 6f)
        }
    }

    val Play: ImageVector by lazy {
        fillIcon("ChatPlay") {
            moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close()
        }
    }

    val Stop: ImageVector by lazy {
        fillIcon("ChatStop") {
            moveTo(7f, 7f); lineTo(17f, 7f); lineTo(17f, 17f); lineTo(7f, 17f); close()
        }
    }

    val Image: ImageVector by lazy {
        strokeIcon("ChatImage") {
            moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
            moveTo(6.4f, 9f)
            arcToRelative(1.6f, 1.6f, 0f, true, true, 3.2f, 0f)
            arcToRelative(1.6f, 1.6f, 0f, true, true, -3.2f, 0f)
            moveTo(4f, 16f); lineTo(9f, 11.5f); lineTo(13f, 15f); lineTo(16f, 12.5f); lineTo(20f, 16f)
        }
    }

    val Phone: ImageVector by lazy {
        strokeIcon("ChatPhone") {
            moveTo(5f, 4f); lineTo(8.5f, 4f); lineTo(10f, 8.5f); lineTo(7.5f, 10f)
            curveTo(9f, 14f, 14f, 15.5f, 15.5f, 13f)
            lineTo(20f, 14.5f); lineTo(20f, 18f)
            curveTo(19f, 20.5f, 16f, 20f, 16f, 20f)
            curveTo(7f, 18f, 4f, 8f, 4f, 5f)
            curveTo(4f, 5f, 5f, 4f, 5f, 4f)
        }
    }

    val Video: ImageVector by lazy {
        strokeIcon("ChatVideo") {
            moveTo(3.5f, 6f); lineTo(16f, 6f); lineTo(16f, 18f); lineTo(3.5f, 18f); close()
            moveTo(16f, 10.5f); lineTo(20.5f, 7.5f); lineTo(20.5f, 16.5f); lineTo(16f, 13.5f)
        }
    }

    val File: ImageVector by lazy {
        strokeIcon("ChatFile") {
            moveTo(6f, 3f); lineTo(14f, 3f); lineTo(19f, 8f); lineTo(19f, 21f); lineTo(6f, 21f); close()
            moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
        }
    }

    val Members: ImageVector by lazy {
        strokeIcon("ChatMembers") {
            moveTo(5.8f, 8f)
            arcToRelative(3.2f, 3.2f, 0f, true, true, 6.4f, 0f)
            arcToRelative(3.2f, 3.2f, 0f, true, true, -6.4f, 0f)
            moveTo(2.8f, 20f)
            curveTo(2.8f, 16.5f, 5.6f, 14f, 9f, 14f)
            curveTo(12.4f, 14f, 15.2f, 16.5f, 15.2f, 20f)
            moveTo(14.4f, 9f)
            arcToRelative(2.4f, 2.4f, 0f, true, true, 4.8f, 0f)
            arcToRelative(2.4f, 2.4f, 0f, true, true, -4.8f, 0f)
            moveTo(16.6f, 14.1f)
            curveTo(19.5f, 14.4f, 21.2f, 16.6f, 21.2f, 19.4f)
        }
    }

    val Link: ImageVector by lazy {
        strokeIcon("ChatLink") {
            moveTo(9.5f, 14.5f); lineTo(14.5f, 9.5f)
            moveTo(11f, 7f); lineTo(13f, 5f)
            arcToRelative(3.5f, 3.5f, 0f, false, true, 5f, 5f)
            lineTo(16f, 12f)
            moveTo(13f, 17f); lineTo(11f, 19f)
            arcToRelative(3.5f, 3.5f, 0f, false, true, -5f, -5f)
            lineTo(8f, 12f)
        }
    }

    val Share: ImageVector by lazy {
        strokeIcon("ChatShare") {
            moveTo(16f, 5f)
            arcToRelative(2.5f, 2.5f, 0f, true, true, 5f, 0f)
            arcToRelative(2.5f, 2.5f, 0f, true, true, -5f, 0f)
            moveTo(3f, 12f)
            arcToRelative(2.5f, 2.5f, 0f, true, true, 5f, 0f)
            arcToRelative(2.5f, 2.5f, 0f, true, true, -5f, 0f)
            moveTo(16f, 19f)
            arcToRelative(2.5f, 2.5f, 0f, true, true, 5f, 0f)
            arcToRelative(2.5f, 2.5f, 0f, true, true, -5f, 0f)
            moveTo(8.2f, 10.9f); lineTo(15.8f, 6.4f)
            moveTo(8.2f, 13.1f); lineTo(15.8f, 17.6f)
        }
    }

    val ChatBubble: ImageVector by lazy {
        strokeIcon("ChatBubble", strokeWidth = 1.8f) {
            moveTo(20f, 14.5f); lineTo(20f, 6f)
            curveTo(20f, 4.9f, 19.1f, 4f, 18f, 4f)
            lineTo(6f, 4f)
            curveTo(4.9f, 4f, 4f, 4.9f, 4f, 6f)
            lineTo(4f, 15f)
            curveTo(4f, 16.1f, 4.9f, 17f, 6f, 17f)
            lineTo(9f, 17f); lineTo(9f, 21f); lineTo(14f, 17f); lineTo(18f, 17f)
            curveTo(19.1f, 17f, 20f, 16.1f, 20f, 15f)
            close()
        }
    }
}
