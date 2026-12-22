package com.lyrnox.qingliao.feature.contacts

import com.lyrnox.qingliao.core.network.ApiErrorKind
import com.lyrnox.qingliao.core.network.ApiException
import kotlinx.coroutines.CancellationException

/**
 * 好友与设置共用的用户可见错误映射。
 * 规则：不把异常 toString()、HTTP 状态码裸值、URL、cookie、口令、好友码展示给用户。
 */
private val SAFE_VALIDATION_MESSAGES = setOf(
    "好友码无效",
    "请填写好友码",
    "请粘贴好友码",
    "请填写昵称",
    "昵称最多 32 个字符",
    "备注最多 64 个字符",
    "剪贴板为空",
)

fun Throwable.toUserMessage(): String {
    if (this is CancellationException) return ""
    val raw = message?.trim().orEmpty()
    if (this is ApiException) {
        return when (kind) {
            ApiErrorKind.UNAUTHORIZED -> "会话已过期，请重新输入昵称"
            ApiErrorKind.FORBIDDEN ->
                if (raw.contains("授权")) "房间口令已失效，请重新输入口令" else "操作失败，请稍后重试"
            ApiErrorKind.NOT_FOUND -> "房间不存在或已删除"
            ApiErrorKind.CONFLICT -> "消息状态已变化，已重新同步"
            ApiErrorKind.GONE -> "上传已过期，请重新选择文件"
            ApiErrorKind.PAYLOAD_TOO_LARGE -> "文件超过大小限制"
            ApiErrorKind.UNSUPPORTED_MEDIA_TYPE -> "不支持的文件类型"
            ApiErrorKind.RATE_LIMITED -> "操作过于频繁，请稍后再试"
            ApiErrorKind.SERVER -> "服务暂时不可用，请稍后重试"
            ApiErrorKind.NETWORK, ApiErrorKind.TIMEOUT -> "网络不可用，请检查连接后重试"
            ApiErrorKind.PARSE -> "数据解析失败，请重试"
            ApiErrorKind.BAD_REQUEST, ApiErrorKind.CANCELLED ->
                if (raw in SAFE_VALIDATION_MESSAGES) raw else "操作失败，请稍后重试"
        }
    }
    if (raw in SAFE_VALIDATION_MESSAGES) return raw
    return "操作失败，请稍后重试"
}
