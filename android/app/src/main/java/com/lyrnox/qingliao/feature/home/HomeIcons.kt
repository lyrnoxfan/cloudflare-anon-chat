package com.lyrnox.qingliao.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.lyrnox.qingliao.core.ui.UnreadBadge
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 轻聊 2.0 本地线性图标，避免新增图标依赖。 */
enum class QIconType {
    SEND, CHATS, CONTACTS, PROFILE, SEARCH, PLUS, CLOSE, BACK,
    PIN, MUTE, ARCHIVE, CHECK, DELETE, ROOM, FRIEND, MORE, LOCK
}

@Composable
fun QIcon(
    type: QIconType,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
) {
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Canvas(modifier.then(semanticsModifier).size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, Offset(w * x1, h * y1), Offset(w * x2, h * y2), strokeWidth = sw, cap = StrokeCap.Round)
        }
        fun dot(x: Float, y: Float, r: Float = 0.048f) {
            drawCircle(tint, radius = w * r, center = Offset(w * x, h * y))
        }
        when (type) {
            QIconType.SEND -> {
                val plane = Path().apply {
                    moveTo(w * 0.10f, h * 0.46f)
                    lineTo(w * 0.90f, h * 0.12f)
                    lineTo(w * 0.64f, h * 0.88f)
                    lineTo(w * 0.48f, h * 0.58f)
                    close()
                }
                drawPath(plane, tint, style = stroke)
                line(0.48f, 0.58f, 0.90f, 0.12f)
            }
            QIconType.CHATS -> {
                val bubble = Path().apply {
                    moveTo(w * 0.16f, h * 0.16f)
                    lineTo(w * 0.84f, h * 0.16f)
                    quadraticTo(w * 0.92f, h * 0.16f, w * 0.92f, h * 0.24f)
                    lineTo(w * 0.92f, h * 0.62f)
                    quadraticTo(w * 0.92f, h * 0.70f, w * 0.84f, h * 0.70f)
                    lineTo(w * 0.46f, h * 0.70f)
                    lineTo(w * 0.22f, h * 0.88f)
                    lineTo(w * 0.25f, h * 0.70f)
                    lineTo(w * 0.16f, h * 0.70f)
                    quadraticTo(w * 0.08f, h * 0.70f, w * 0.08f, h * 0.62f)
                    lineTo(w * 0.08f, h * 0.24f)
                    quadraticTo(w * 0.08f, h * 0.16f, w * 0.16f, h * 0.16f)
                    close()
                }
                drawPath(bubble, tint, style = stroke)
                dot(0.32f, 0.43f)
                dot(0.50f, 0.43f)
                dot(0.68f, 0.43f)
            }
            QIconType.CONTACTS -> {
                drawCircle(tint, radius = w * 0.15f, center = Offset(w * 0.36f, h * 0.32f), style = stroke)
                val body = Path().apply {
                    moveTo(w * 0.12f, h * 0.86f)
                    quadraticTo(w * 0.14f, h * 0.56f, w * 0.36f, h * 0.56f)
                    quadraticTo(w * 0.58f, h * 0.56f, w * 0.60f, h * 0.86f)
                }
                drawPath(body, tint, style = stroke)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.72f, h * 0.38f), style = stroke)
                val body2 = Path().apply {
                    moveTo(w * 0.66f, h * 0.60f)
                    quadraticTo(w * 0.84f, h * 0.60f, w * 0.88f, h * 0.82f)
                }
                drawPath(body2, tint, style = stroke)
            }
            QIconType.PROFILE -> {
                drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.5f, h * 0.31f), style = stroke)
                val body = Path().apply {
                    moveTo(w * 0.18f, h * 0.86f)
                    quadraticTo(w * 0.22f, h * 0.54f, w * 0.5f, h * 0.54f)
                    quadraticTo(w * 0.78f, h * 0.54f, w * 0.82f, h * 0.86f)
                }
                drawPath(body, tint, style = stroke)
            }
            QIconType.SEARCH -> {
                drawCircle(tint, radius = w * 0.25f, center = Offset(w * 0.43f, h * 0.43f), style = stroke)
                line(0.62f, 0.62f, 0.86f, 0.86f)
            }
            QIconType.PLUS -> {
                line(0.5f, 0.18f, 0.5f, 0.82f)
                line(0.18f, 0.5f, 0.82f, 0.5f)
            }
            QIconType.CLOSE -> {
                line(0.24f, 0.24f, 0.76f, 0.76f)
                line(0.76f, 0.24f, 0.24f, 0.76f)
            }
            QIconType.BACK -> {
                val p = Path().apply {
                    moveTo(w * 0.62f, h * 0.18f)
                    lineTo(w * 0.30f, h * 0.5f)
                    lineTo(w * 0.62f, h * 0.82f)
                }
                drawPath(p, tint, style = stroke)
            }
            QIconType.PIN -> {
                line(0.5f, 0.84f, 0.5f, 0.18f)
                val p = Path().apply {
                    moveTo(w * 0.24f, h * 0.42f)
                    lineTo(w * 0.5f, h * 0.16f)
                    lineTo(w * 0.76f, h * 0.42f)
                }
                drawPath(p, tint, style = stroke)
            }
            QIconType.MUTE -> {
                val speaker = Path().apply {
                    moveTo(w * 0.12f, h * 0.40f)
                    lineTo(w * 0.30f, h * 0.40f)
                    lineTo(w * 0.52f, h * 0.20f)
                    lineTo(w * 0.52f, h * 0.80f)
                    lineTo(w * 0.30f, h * 0.60f)
                    lineTo(w * 0.12f, h * 0.60f)
                    close()
                }
                drawPath(speaker, tint, style = stroke)
                line(0.68f, 0.38f, 0.90f, 0.62f)
                line(0.90f, 0.38f, 0.68f, 0.62f)
            }
            QIconType.ARCHIVE -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.22f),
                    size = Size(w * 0.76f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.12f, h * 0.12f),
                    style = stroke,
                )
                line(0.12f, 0.42f, 0.88f, 0.42f)
                line(0.38f, 0.60f, 0.62f, 0.60f)
            }
            QIconType.CHECK -> {
                val p = Path().apply {
                    moveTo(w * 0.18f, h * 0.52f)
                    lineTo(w * 0.42f, h * 0.76f)
                    lineTo(w * 0.84f, h * 0.26f)
                }
                drawPath(p, tint, style = stroke)
            }
            QIconType.DELETE -> {
                line(0.16f, 0.28f, 0.84f, 0.28f)
                val lid = Path().apply {
                    moveTo(w * 0.38f, h * 0.28f)
                    lineTo(w * 0.40f, h * 0.16f)
                    lineTo(w * 0.60f, h * 0.16f)
                    lineTo(w * 0.62f, h * 0.28f)
                }
                drawPath(lid, tint, style = stroke)
                val body = Path().apply {
                    moveTo(w * 0.24f, h * 0.28f)
                    lineTo(w * 0.28f, h * 0.86f)
                    lineTo(w * 0.72f, h * 0.86f)
                    lineTo(w * 0.76f, h * 0.28f)
                }
                drawPath(body, tint, style = stroke)
                line(0.42f, 0.44f, 0.42f, 0.70f)
                line(0.58f, 0.44f, 0.58f, 0.70f)
            }
            QIconType.ROOM -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.16f, h * 0.14f),
                    size = Size(w * 0.68f, h * 0.72f),
                    cornerRadius = CornerRadius(w * 0.14f, h * 0.14f),
                    style = stroke,
                )
                drawCircle(tint, radius = w * 0.055f, center = Offset(w * 0.64f, h * 0.52f))
                line(0.36f, 0.40f, 0.36f, 0.60f)
            }
            QIconType.FRIEND -> {
                drawCircle(tint, radius = w * 0.15f, center = Offset(w * 0.42f, h * 0.32f), style = stroke)
                val body = Path().apply {
                    moveTo(w * 0.16f, h * 0.86f)
                    quadraticTo(w * 0.20f, h * 0.56f, w * 0.42f, h * 0.56f)
                    quadraticTo(w * 0.64f, h * 0.56f, w * 0.68f, h * 0.86f)
                }
                drawPath(body, tint, style = stroke)
                line(0.76f, 0.50f, 0.90f, 0.50f)
                line(0.83f, 0.43f, 0.83f, 0.57f)
            }
            QIconType.MORE -> {
                dot(0.22f, 0.5f, 0.06f)
                dot(0.50f, 0.5f, 0.06f)
                dot(0.78f, 0.5f, 0.06f)
            }
            QIconType.LOCK -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.20f, h * 0.44f),
                    size = Size(w * 0.60f, h * 0.42f),
                    cornerRadius = CornerRadius(w * 0.10f, h * 0.10f),
                    style = stroke,
                )
                val shackle = Path().apply {
                    moveTo(w * 0.32f, h * 0.44f)
                    lineTo(w * 0.32f, h * 0.30f)
                    quadraticTo(w * 0.32f, h * 0.14f, w * 0.50f, h * 0.14f)
                    quadraticTo(w * 0.68f, h * 0.14f, w * 0.68f, h * 0.30f)
                    lineTo(w * 0.68f, h * 0.44f)
                }
                drawPath(shackle, tint, style = stroke)
                drawCircle(tint, radius = w * 0.05f, center = Offset(w * 0.5f, h * 0.64f))
            }
        }
    }
}

@Composable
fun HomeUnreadBadge(count: Int, muted: Boolean = false, modifier: Modifier = Modifier) {
    if (count <= 0) return
    if (!muted) {
        UnreadBadge(count = count, modifier = modifier)
        return
    }
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceVariant)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else "$count",
            color = colors.onSurfaceVariant,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

internal fun homeConversationTime(ts: Long): String {
    if (ts <= 0) return ""
    val date = Date(ts)
    val now = Date()
    val dayFormat = SimpleDateFormat("yyyyMMdd", Locale.US)
    if (dayFormat.format(date) == dayFormat.format(now)) {
        return SimpleDateFormat("HH:mm", Locale.US).format(date)
    }
    val diff = now.time - ts
    if (diff in 0 until 2 * 86_400_000L) return "昨天"
    if (diff in 0 until 7 * 86_400_000L) return SimpleDateFormat("E", Locale.CHINA).format(date)
    return SimpleDateFormat("yyyy/MM/dd", Locale.US).format(date)
}

