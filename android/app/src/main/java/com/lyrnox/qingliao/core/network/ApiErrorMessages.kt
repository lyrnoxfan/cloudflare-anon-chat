package com.lyrnox.qingliao.core.network

import java.io.IOException
import java.net.SocketTimeoutException

/** 错误到用户可见文案/发送失败模型的统一映射（不泄露异常 toString、URL、cookie、口令）。 */
object ApiErrorMessages {
    const val NETWORK_MESSAGE = "网络不可用，请检查连接后重试"
    const val SESSION_EXPIRED_MESSAGE = "会话已过期，请重新输入昵称"
    const val ROOM_AUTH_EXPIRED_MESSAGE = "房间口令已失效，请重新输入口令"
    const val ROOM_NOT_FOUND_MESSAGE = "房间不存在或已删除"
    const val RATE_LIMITED_MESSAGE = "操作过于频繁，请稍后再试"
    const val SERVER_MESSAGE = "服务暂时不可用，请稍后重试"
    const val PARSE_MESSAGE = "数据解析失败，请重试"
    const val SEND_FAILED_MESSAGE = "发送失败，点击重试"

    fun userMessage(error: Throwable): String = when (error) {
        is ApiException -> userMessage(error)
        is SocketTimeoutException -> NETWORK_MESSAGE
        is IOException -> NETWORK_MESSAGE
        else -> error.message?.takeIf { it.isNotBlank() && it.length <= 120 } ?: "操作失败，请稍后重试"
    }

    fun userMessage(e: ApiException): String = when {
        e.isSessionExpired -> SESSION_EXPIRED_MESSAGE
        e.isRoomAuthExpired -> ROOM_AUTH_EXPIRED_MESSAGE
        e.kind == ApiErrorKind.UNAUTHORIZED -> SESSION_EXPIRED_MESSAGE
        e.kind == ApiErrorKind.FORBIDDEN -> e.message.ifBlank { "没有权限执行此操作" }
        e.kind == ApiErrorKind.NOT_FOUND ->
            if (e.message.contains("房间")) ROOM_NOT_FOUND_MESSAGE else "内容不存在或已删除"
        e.kind == ApiErrorKind.CONFLICT -> "消息状态已变化，已重新同步"
        e.kind == ApiErrorKind.GONE -> "上传已过期，请重新选择文件"
        e.kind == ApiErrorKind.PAYLOAD_TOO_LARGE ->
            "文件超过大小限制（图片/语音 10 MB、视频 100 MB、文件 50 MB）"
        e.kind == ApiErrorKind.UNSUPPORTED_MEDIA_TYPE -> "不支持的文件类型"
        e.kind == ApiErrorKind.RATE_LIMITED -> RATE_LIMITED_MESSAGE
        e.kind == ApiErrorKind.SERVER -> SERVER_MESSAGE
        e.kind == ApiErrorKind.NETWORK || e.kind == ApiErrorKind.TIMEOUT -> NETWORK_MESSAGE
        e.kind == ApiErrorKind.PARSE -> PARSE_MESSAGE
        e.kind == ApiErrorKind.CANCELLED -> "操作已取消"
        e.kind == ApiErrorKind.BAD_REQUEST -> e.message.takeIf { it.isNotBlank() && it.length <= 120 } ?: "请求参数有误"
        else -> e.message.takeIf { it.isNotBlank() && it.length <= 120 } ?: "操作失败，请稍后重试"
    }

    fun toSendFailure(error: Throwable): SendFailure {
        if (error is ApiException) {
            val retryable = error.retryable
            val terminal = !retryable && error.kind != ApiErrorKind.UNAUTHORIZED &&
                error.kind != ApiErrorKind.FORBIDDEN && error.kind != ApiErrorKind.CANCELLED
            return SendFailure(
                message = userMessage(error),
                kind = error.kind,
                status = error.status,
                retryable = retryable,
                terminal = terminal,
            )
        }
        val kind = when (error) {
            is SocketTimeoutException -> ApiErrorKind.TIMEOUT
            is IOException -> ApiErrorKind.NETWORK
            else -> ApiErrorKind.BAD_REQUEST
        }
        return SendFailure(
            message = userMessage(error),
            kind = kind,
            status = 0,
            retryable = kind == ApiErrorKind.NETWORK || kind == ApiErrorKind.TIMEOUT,
            terminal = false,
        )
    }
}
