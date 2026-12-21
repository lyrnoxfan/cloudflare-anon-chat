package com.lyrnox.qingliao.core.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 轻聊 2.0 语义图标集合（来自 Compose 基线自带的 material-icons-core，不新增依赖）。
 * 纯图标按钮必须传入 `contentDescription`；装饰性图标传 `null`。
 */
object QingliaoIcons {
    val Back: ImageVector get() = Icons.AutoMirrored.Filled.ArrowBack
    val Forward: ImageVector get() = Icons.AutoMirrored.Filled.ArrowForward
    val Close: ImageVector get() = Icons.Filled.Close
    val Clear: ImageVector get() = Icons.Filled.Clear
    val Search: ImageVector get() = Icons.Filled.Search
    val More: ImageVector get() = Icons.Filled.MoreVert
    val Add: ImageVector get() = Icons.Filled.Add
    val AddCircle: ImageVector get() = Icons.Filled.AddCircle
    val Check: ImageVector get() = Icons.Filled.Check
    val CheckCircle: ImageVector get() = Icons.Filled.CheckCircle
    val Edit: ImageVector get() = Icons.Filled.Edit
    val Create: ImageVector get() = Icons.Filled.Create
    val Delete: ImageVector get() = Icons.Filled.Delete
    val Info: ImageVector get() = Icons.Filled.Info
    val Warning: ImageVector get() = Icons.Filled.Warning
    val Refresh: ImageVector get() = Icons.Filled.Refresh
    val Person: ImageVector get() = Icons.Filled.Person
    val AccountCircle: ImageVector get() = Icons.Filled.AccountCircle
    val Lock: ImageVector get() = Icons.Filled.Lock
    val Settings: ImageVector get() = Icons.Filled.Settings
    val Home: ImageVector get() = Icons.Filled.Home
    val List: ImageVector get() = Icons.AutoMirrored.Filled.List
    val Send: ImageVector get() = Icons.AutoMirrored.Filled.Send
    val Star: ImageVector get() = Icons.Filled.Star
    val Favorite: ImageVector get() = Icons.Filled.Favorite
    val Notifications: ImageVector get() = Icons.Filled.Notifications
    val PlayArrow: ImageVector get() = Icons.Filled.PlayArrow
}
