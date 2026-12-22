package com.lyrnox.qingliao.feature.call

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.QingliaoApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

enum class CallPhase { IDLE, CONNECTING, RINGING, CONNECTED, ENDED, FAILED }

data class CallUiState(
    val phase: CallPhase = CallPhase.IDLE,
    val kind: String = "audio",
    val callId: String = "",
    val status: String = "",
    val error: String? = null,
    val micEnabled: Boolean = true,
    val cameraEnabled: Boolean = true,
    val remoteVideoCount: Int = 0,
)

data class RemoteCallVideo(val memberId: String, val track: VideoTrack, val eglContext: EglBase.Context?)

/** 原生 WebRTC 通话会话：对接现有 Cloudflare Realtime SFU 通话信令，不依赖旧 JNI 核心。 */
class CallSession(
    context: Context,
    private val api: QingliaoApi,
    private val roomId: String,
    private val selfId: String,
    private val kind: String,
    private val callIdOrNull: String? = null,
    private val targetId: String? = null,
) {
    interface Listener {
        fun onLocalVideo(track: VideoTrack?, eglContext: EglBase.Context?)
        fun onRemoteVideo(video: RemoteCallVideo?)
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val _state = MutableStateFlow(CallUiState(phase = CallPhase.CONNECTING, kind = kind, status = "正在连接…"))
    val state: StateFlow<CallUiState> = _state.asStateFlow()
    var listener: Listener? = null

    private val stopRequested = AtomicBoolean(false)
    private var callId: String = ""
    private var cap: String = ""
    private var owner = false
    private var joined = false
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var publisher: PeerConnection? = null
    private var subscriber: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private var capturer: CameraVideoCapturer? = null
    private var micEnabled = true
    private var cameraEnabled = true
    private var subscribedMembers = HashSet<String>()
    private var iceServers: List<PeerConnection.IceServer> = emptyList()
    private val trackOwner = ConcurrentHashMap<String, String>()
    private val midToOwner = ConcurrentHashMap<String, String>()
    private val remoteVideos = ConcurrentHashMap<String, VideoTrack>()
    private val subscribing = AtomicBoolean(false)
    private var jobs = ArrayList<Job>()

    fun start() {
        runCatching {
            audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager?.isSpeakerphoneOn = kind == "video"
        }
        val job = scope.launch {
            try {
                runSession()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (!stopRequested.get()) {
                    failAndStop(t.message ?: "通话失败")
                }
            }
        }
        jobs.add(job)
    }

    private suspend fun runSession() {
        val current = api.callApi(roomId, "call-state", null, null).optJSONObject("call")
        val call: JSONObject = if (callIdOrNull.isNullOrBlank()) {
            if (current != null && !current.isNull("id")) throw IllegalStateException("房间已有通话，请先接听或等待结束")
            val body = JSONObject().put("kind", kind)
            if (!targetId.isNullOrBlank()) body.put("target", targetId)
            val started = api.callApi(roomId, "call-start", body, null).optJSONObject("call")
                ?: throw IllegalStateException("无法发起通话")
            started
        } else {
            if (current == null || current.optString("id") != callIdOrNull) throw IllegalStateException("通话已结束")
            current
        }
        callId = call.optString("id")
        owner = selfId.isNotEmpty() && selfId == call.optString("owner")
        _state.value = _state.value.copy(callId = callId, phase = CallPhase.RINGING, status = "正在加入通话…")
        val join = api.callApi(roomId, "call-join", JSONObject().put("callId", callId), null)
        val joinedCall = join.optJSONObject("call") ?: throw IllegalStateException("加入通话失败")
        cap = joinedCall.optString("cap")
        joined = true
        iceServers = parseIceServers(join.optJSONArray("iceServers"))
        publish(iceServers)
        api.callApi(roomId, "call-ready", JSONObject().put("callId", callId), cap)
        _state.value = _state.value.copy(phase = CallPhase.CONNECTED, status = "已连接")
        jobs.add(scope.launch { heartbeatLoop() })
        jobs.add(scope.launch { pollLoop() })
    }

    private suspend fun publish(iceServers: List<PeerConnection.IceServer>) {
        val e = EglBase.create()
        egl = e
        factory = createFactory(e)
        val peer = factory!!.createPeerConnection(rtcConfig(iceServers), PublisherObserver())
            ?: throw IllegalStateException("无法建立媒体连接")
        publisher = peer
        val source = factory!!.createAudioSource(MediaConstraints())
        audioSource = source
        val aTrack = factory!!.createAudioTrack("local-audio", source)
        audioTrack = aTrack
        peer.addTransceiver(aTrack, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY))
        if (kind == "video") {
            val vTrack = createCameraTrack(e)
            videoTrack = vTrack
            peer.addTransceiver(vTrack, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY))
            listener?.onLocalVideo(vTrack, e.eglBaseContext)
        }
        val offer = awaitSdp { observer, constraints -> peer.createOffer(observer, constraints) }
        awaitSdp { observer, _ -> peer.setLocalDescription(observer, offer) }
        awaitIce(peer)
        val local = peer.localDescription ?: throw IllegalStateException("本机 SDP 为空")
        val tracks = JSONArray()
        for (transceiver in peer.transceivers) {
            val mediaKind = if (transceiver.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO) "audio" else "video"
            if (kind == "video" || mediaKind == "audio") {
                val mid = transceiver.mid ?: throw IllegalStateException("媒体轨道缺少 MID")
                tracks.put(JSONObject().put("kind", mediaKind).put("mid", mid))
            }
        }
        val body = JSONObject().put("callId", callId)
            .put("sessionDescription", JSONObject().put("type", "offer").put("sdp", local.description))
            .put("tracks", tracks)
        val response = api.callApi(roomId, "call-publish", body, cap)
        val answer = response.optJSONObject("sessionDescription")?.optString("sdp").orEmpty()
        if (answer.isBlank()) throw IllegalStateException("媒体服务未返回应答")
        awaitSdp { observer, _ -> peer.setRemoteDescription(observer, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
        waitConnected(peer, 20_000)
    }

    private fun createCameraTrack(eglBase: EglBase): VideoTrack {
        if (!Camera2Enumerator.isSupported(appContext)) throw IllegalStateException("当前设备不支持视频采集")
        val cameras = Camera2Enumerator(appContext)
        var selected: String? = null
        for (name in cameras.deviceNames) {
            if (cameras.isFrontFacing(name)) { selected = name; break }
            if (selected == null) selected = name
        }
        val camera = selected ?: throw IllegalStateException("未发现可用摄像头")
        val helper = SurfaceTextureHelper.create("QingliaoCall", eglBase.eglBaseContext)
        textureHelper = helper
        val source = factory!!.createVideoSource(false)
        videoSource = source
        val c = cameras.createCapturer(camera, null) ?: throw IllegalStateException("无法打开摄像头")
        capturer = c
        c.initialize(helper, appContext, source.capturerObserver)
        c.startCapture(640, 360, 20)
        return factory!!.createVideoTrack("local-video", source)
    }

    private suspend fun heartbeatLoop() {
        while (!stopRequested.get() && joined) {
            delay(12_000)
            if (stopRequested.get() || !joined) break
            try {
                val response = api.callApi(roomId, "call-heartbeat", JSONObject().put("callId", callId), cap)
                val fresh = response.optJSONObject("call")
                if (fresh == null || fresh.optString("id") != callId || !fresh.optBoolean("joined")) {
                    failAndStop("通话授权已过期"); break
                }
                fresh.optString("cap").takeIf { it.isNotBlank() }?.let { cap = it }
            } catch (t: Throwable) {
                if (!stopRequested.get()) { failAndStop("通话心跳失败：${t.message ?: "网络错误"}") }
                break
            }
        }
    }

    private suspend fun pollLoop() {
        while (!stopRequested.get() && joined) {
            delay(2_500)
            if (stopRequested.get() || !joined) break
            try {
                val snapshot = api.callApi(roomId, "call-state", null, null).optJSONObject("call")
                if (snapshot == null || snapshot.optString("id") != callId) { finishRemote("通话已结束"); break }
                if (!snapshot.optBoolean("joined")) { failAndStop("通话授权已过期"); break }
                snapshot.optString("cap").takeIf { it.isNotBlank() }?.let { cap = it }
                val members = snapshot.optJSONArray("members") ?: JSONArray()
                val readyOthers = ArrayList<String>()
                val names = HashMap<String, String>()
                for (i in 0 until members.length()) {
                    val m = members.optJSONObject(i) ?: continue
                    val id = m.optString("id")
                    if (id.isEmpty() || id == selfId) continue
                    val tracks = m.optJSONArray("tracks") ?: continue
                    if (tracks.length() > 0) readyOthers.add(id)
                    names[id] = m.optString("nickname")
                    for (j in 0 until tracks.length()) {
                        val t = tracks.optJSONObject(j) ?: continue
                        val tn = t.optString("trackName")
                        if (tn.isNotEmpty()) trackOwner[tn] = id
                    }
                }
                val toSubscribe = readyOthers.filter { it !in subscribedMembers }
                if (toSubscribe.isNotEmpty() && subscribing.compareAndSet(false, true)) {
                    try {
                        subscribe(toSubscribe)
                    } finally {
                        subscribing.set(false)
                    }
                }
                _state.value = _state.value.copy(remoteVideoCount = remoteVideos.size)
            } catch (ce: CancellationException) { throw ce } catch (t: Throwable) {
                if (!stopRequested.get()) _state.value = _state.value.copy(status = "连接不稳定，正在重试…")
            }
        }
    }

    private suspend fun subscribe(memberIds: List<String>) {
        val body = JSONObject().put("callId", callId).put("members", JSONArray(memberIds))
        val response = api.callApi(roomId, "call-subscribe", body, cap)
        val offer = response.optJSONObject("sessionDescription")?.optString("sdp").orEmpty()
        if (offer.isBlank()) return
        val tracks = response.optJSONArray("tracks") ?: JSONArray()
        for (i in 0 until tracks.length()) {
            val t = tracks.optJSONObject(i) ?: continue
            val mid = t.optString("mid")
            val tn = t.optString("trackName")
            if (mid.isBlank() || tn.isBlank()) continue
            val owner = trackOwner[tn] ?: tn.substringBeforeLast('-')
            midToOwner[mid] = owner
        }
        val peer = subscriber ?: factory!!.createPeerConnection(rtcConfig(iceServers), RemoteObserver())?.also { subscriber = it }
        if (peer == null) return
        awaitSdp { observer, _ -> peer.setRemoteDescription(observer, SessionDescription(SessionDescription.Type.OFFER, offer)) }
        val answer = awaitSdp { observer, constraints -> peer.createAnswer(observer, constraints) }
        awaitSdp { observer, _ -> peer.setLocalDescription(observer, answer) }
        awaitIce(peer)
        val local = peer.localDescription ?: return
        api.callApi(
            roomId, "call-answer",
            JSONObject().put("callId", callId)
                .put("sessionDescription", JSONObject().put("type", "answer").put("sdp", local.description)),
            cap,
        )
        subscribedMembers.addAll(memberIds)
    }

    fun toggleMic(): Boolean {
        micEnabled = !micEnabled
        audioTrack?.setEnabled(micEnabled)
        _state.value = _state.value.copy(micEnabled = micEnabled)
        return micEnabled
    }

    fun toggleCamera(): Boolean {
        cameraEnabled = !cameraEnabled
        videoTrack?.setEnabled(cameraEnabled)
        _state.value = _state.value.copy(cameraEnabled = cameraEnabled)
        return cameraEnabled
    }

    fun stop() {
        if (!stopRequested.compareAndSet(false, true)) return
        jobs.forEach { it.cancel() }
        jobs.clear()
        val id = callId
        val capSnapshot = cap
        val wasJoined = joined
        val wasOwner = owner
        joined = false
        if (id.isNotEmpty()) {
            cleanupScope.launch {
                runCatching {
                    if (wasJoined) api.callApi(roomId, "call-leave", JSONObject().put("callId", id), capSnapshot)
                    else if (wasOwner) api.callApi(roomId, "call-cancel", JSONObject().put("callId", id), null)
                }
                delay(1200)
                cleanupScope.cancel()
            }
        } else {
            cleanupScope.cancel()
        }
        cleanup()
        _state.value = _state.value.copy(phase = CallPhase.ENDED, status = "通话已结束")
        scope.cancel()
    }

    private fun finishRemote(message: String) {
        _state.value = _state.value.copy(phase = CallPhase.ENDED, status = message)
        stop()
    }

    private fun failAndStop(message: String) {
        _state.value = _state.value.copy(phase = CallPhase.FAILED, status = message, error = message)
        if (stopRequested.compareAndSet(false, true)) {
            jobs.forEach { it.cancel() }
            jobs.clear()
            val id = callId
            val capSnapshot = cap
            val wasJoined = joined
            val wasOwner = owner
            joined = false
            if (id.isNotEmpty()) {
                cleanupScope.launch {
                    runCatching {
                        if (wasJoined) api.callApi(roomId, "call-leave", JSONObject().put("callId", id), capSnapshot)
                        else if (wasOwner) api.callApi(roomId, "call-cancel", JSONObject().put("callId", id), null)
                    }
                    delay(1200)
                    cleanupScope.cancel()
                }
            }
            cleanup()
            scope.cancel()
        }
    }

    private fun cleanup() {
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        capturer = null
        runCatching { textureHelper?.dispose() }
        textureHelper = null
        runCatching { publisher?.close() }; runCatching { publisher?.dispose() }; publisher = null
        runCatching { subscriber?.close() }; runCatching { subscriber?.dispose() }; subscriber = null
        runCatching { videoTrack?.dispose() }; videoTrack = null
        runCatching { videoSource?.dispose() }; videoSource = null
        runCatching { audioTrack?.dispose() }; audioTrack = null
        runCatching { audioSource?.dispose() }; audioSource = null
        runCatching { factory?.dispose() }; factory = null
        runCatching { egl?.release() }; egl = null
        remoteVideos.clear()
        listener?.onLocalVideo(null, null)
        listener?.onRemoteVideo(null)
        runCatching {
            audioManager?.mode = AudioManager.MODE_NORMAL
            audioManager?.isSpeakerphoneOn = false
        }
    }

    private fun rtcConfig(iceServers: List<PeerConnection.IceServer>): PeerConnection.RTCConfiguration =
        PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        }

    private fun parseIceServers(array: JSONArray?): List<PeerConnection.IceServer> {
        val out = ArrayList<PeerConnection.IceServer>()
        if (array == null) return out
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val urls = ArrayList<String>()
            when (val u = o.opt("urls")) {
                is String -> urls.add(u)
                is JSONArray -> for (j in 0 until u.length()) u.optString(j).takeIf { it.isNotBlank() }?.let { urls.add(it) }
            }
            if (urls.isEmpty()) continue
            val b = PeerConnection.IceServer.builder(urls)
            o.optString("username").takeIf { it.isNotBlank() }?.let { b.setUsername(it) }
            o.optString("credential").takeIf { it.isNotBlank() }?.let { b.setPassword(it) }
            out.add(b.createIceServer())
        }
        return out
    }

    private fun createFactory(eglBase: EglBase): PeerConnectionFactory {
        synchronized(INIT_LOCK) {
            if (!webrtcInitialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
                )
                webrtcInitialized = true
            }
        }
        return PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
    }

    private suspend fun awaitSdp(action: (SdpObserver, MediaConstraints) -> Unit): SessionDescription? {
        val future = CompletableFuture<SessionDescription?>()
        val observer = object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) { future.complete(sdp) }
            override fun onSetSuccess() { future.complete(null) }
            override fun onCreateFailure(error: String?) { future.completeExceptionally(IllegalStateException(error ?: "SDP 失败")) }
            override fun onSetFailure(error: String?) { future.completeExceptionally(IllegalStateException(error ?: "SDP 失败")) }
        }
        action(observer, MediaConstraints())
        return try {
            future.get(15, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw IllegalStateException(e.cause?.message ?: "SDP 操作失败")
        } catch (e: TimeoutException) {
            throw IllegalStateException("SDP 操作超时")
        }
    }

    private fun awaitIce(peer: PeerConnection) {
        val end = SystemClock.elapsedRealtime() + 12_000
        while (peer.iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE && SystemClock.elapsedRealtime() < end) {
            if (stopRequested.get()) throw IllegalStateException("通话已取消")
            Thread.sleep(50)
        }
    }

    private fun waitConnected(peer: PeerConnection, timeoutMs: Long) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            if (stopRequested.get()) throw IllegalStateException("通话已取消")
            when (peer.connectionState()) {
                PeerConnection.PeerConnectionState.CONNECTED -> return
                PeerConnection.PeerConnectionState.FAILED, PeerConnection.PeerConnectionState.CLOSED ->
                    throw IllegalStateException("媒体连接失败，请检查网络或 TURN 配置")
                else -> Thread.sleep(100)
            }
        }
        throw IllegalStateException("媒体连接超时，请检查网络或 TURN 配置")
    }

    private inner class PublisherObserver : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(candidate: IceCandidate?) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {}
    }

    private inner class RemoteObserver : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(candidate: IceCandidate?) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {}
        override fun onTrack(transceiver: RtpTransceiver?) {
            val track = transceiver?.receiver?.track() ?: return
            if (track is VideoTrack) {
                track.setEnabled(true)
                val mid = transceiver.mid.orEmpty()
                val owner = midToOwner[mid] ?: mid
                remoteVideos[owner] = track
                listener?.onRemoteVideo(RemoteCallVideo(owner, track, egl?.eglBaseContext))
                _state.value = _state.value.copy(remoteVideoCount = remoteVideos.size)
            } else {
                track.setEnabled(true)
            }
        }
        override fun onRemoveTrack(receiver: RtpReceiver?) {
            val track = receiver?.track() as? VideoTrack ?: return
            remoteVideos.entries.removeAll { it.value === track }
            listener?.onRemoteVideo(null)
            _state.value = _state.value.copy(remoteVideoCount = remoteVideos.size)
        }
    }

    companion object {
        private val INIT_LOCK = Any()
        private var webrtcInitialized = false
    }
}
