package com.lyrnox.qingliao.core.network

/** WebSocket 句柄：仅暴露发送心跳/输入中与主动关闭。 */
interface ChatSocket {
    fun sendPing(): Boolean
    fun sendTyping(): Boolean
    fun close(code: Int = ApiConstants.CLOSE_NORMAL, reason: String = "")
}

interface ChatSocketListener {
    fun onOpen(socket: ChatSocket)
    fun onEvent(socket: ChatSocket, event: ChatSocketEvent)
    fun onFailure(socket: ChatSocket, error: ApiException, httpStatus: Int?)
    fun onClosed(socket: ChatSocket, code: Int, reason: String)
}
