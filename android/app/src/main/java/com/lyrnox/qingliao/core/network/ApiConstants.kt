package com.lyrnox.qingliao.core.network

import java.net.URLEncoder

/** 与现有 Cloudflare 后端保持一致的常量与限额（不改后端）。 */
object ApiConstants {
    const val BASE = "https://chat.lyrnox.com"
    const val WS_BASE = "wss://chat.lyrnox.com"
    const val ORIGIN = BASE

    const val AUTH_PREFS = "qingliao_auth"
    const val COOKIE_KEY = "cookie"
    const val COOKIE_NAME = "chat"
    const val APP_PREFS = "qingliao_app"

    const val PAGE_LIMIT = 50
    const val PING_INTERVAL_MS = 25_000L
    const val HEARTBEAT_TIMEOUT_MS = 60_000L
    const val TYPING_MIN_INTERVAL_MS = 1_500L
    const val TYPING_VISIBLE_MS = 3_000L
    const val CLOSE_NORMAL = 1000
    const val CLOSE_AUTH = 4003
    const val MAX_RETRY_AFTER_MS = 60_000L
    const val MAX_GAP_PAGES = 20
    const val CONNECT_READY_TIMEOUT_MS = 15_000L
    const val STABLE_CONNECTION_MS = 30_000L

    const val MAX_NICKNAME = 32
    const val MAX_ROOM_NAME = 80
    const val MIN_ROOM_PASSWORD = 8
    const val MAX_PASSWORD = 128
    const val MAX_TEXT = 4000
    const val MAX_SEARCH = 80
    const val MAX_FILENAME = 180
    const val MAX_MIME = 100
    const val MAX_CLIENT_ID = 80

    const val MAX_IMAGE_BYTES = 10L * 1024 * 1024
    const val MAX_AUDIO_BYTES = 10L * 1024 * 1024
    const val MAX_VIDEO_BYTES = 100L * 1024 * 1024
    const val MAX_FILE_BYTES = 50L * 1024 * 1024

    fun wsUrl(roomId: String): String = "$WS_BASE/api/r/${encodePath(roomId)}/ws"

    fun roomPath(roomId: String, op: String): String = "/api/r/${encodePath(roomId)}/$op"

    fun encodePath(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")
}
