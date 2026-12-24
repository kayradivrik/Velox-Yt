package com.velox.studio.player

import com.velox.studio.core.VeloxLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.math.abs

enum class TogetherConnectionState {
    DISCONNECTED,
    CONNECTING,
    IN_ROOM
}

data class TogetherMember(
    val id: String,
    val name: String,
    val isHost: Boolean
)

data class RemoteSyncState(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val updatedAtServerTimeMs: Long,
    val isHeartbeat: Boolean
)

data class TogetherUiState(
    val connectionState: TogetherConnectionState = TogetherConnectionState.DISCONNECTED,
    val serverUrl: String = "",
    val roomCode: String = "",
    val myClientId: String = "",
    val hostId: String = "",
    val hostOnlyControl: Boolean = true,
    val members: List<TogetherMember> = emptyList(),
    val rttMs: Long = 0L,
    val clockOffsetMs: Long = 0L,
    val lastReaction: String = "",
    val errorMessage: String = ""
) {
    val isInRoom: Boolean get() = connectionState == TogetherConnectionState.IN_ROOM && roomCode.isNotBlank()
    val isHost: Boolean get() = isInRoom && myClientId.isNotBlank() && myClientId == hostId
    val canControlPlayback: Boolean get() = isInRoom && (isHost || !hostOnlyControl)
}

/**
 * Low-latency WebSocket client for VELOX Together (Birlikte Dinle).
 * - Uses OkHttp's native WebSocket (zero extra dependencies).
 * - Measures NTP-style server clock offset & RTT using best-RTT ping selection.
 * - Auto-reconnects on mobile 4G drops and rejoins the active room cleanly.
 */
class TogetherSyncClient(
    private val httpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(TogetherUiState())
    val state: StateFlow<TogetherUiState> = _state.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var manualDisconnect: Boolean = true
    @Volatile
    private var activeServerUrl: String = ""
    @Volatile
    private var pendingModeCreate: Boolean = false
    @Volatile
    private var pendingRoomCode: String = ""
    @Volatile
    private var pendingDisplayName: String = "VELOX"
    @Volatile
    private var pendingAccessKey: String = ""
    @Volatile
    private var pendingHostOnly: Boolean = true

    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var bestRttMs: Long = Long.MAX_VALUE
    private var reconnectAttempts: Int = 0

    @Volatile
    var onRemoteStateReceived: ((RemoteSyncState, Long) -> Unit)? = null

    @Volatile
    var onReactionReceived: ((String) -> Unit)? = null

    companion object {
        const val DRIFT_THRESHOLD_MS = 400L

        /**
         * NTP-style clock offset calculation:
         * RTT = t1 - t0
         * clockOffset = serverTimeMs - (t0 + RTT / 2)
         * So at any local time `localNow`, estimated server time is `localNow + clockOffset`.
         */
        fun computeClockOffset(t0Ms: Long, t1Ms: Long, serverTimeMs: Long): Pair<Long, Long> {
            val rtt = (t1Ms - t0Ms).coerceAtLeast(0L)
            val offset = serverTimeMs - (t0Ms + rtt / 2L)
            return rtt to offset
        }

        /**
         * Projects the remote playback timestamp forward to the exact current millisecond
         * using the calibrated server clock offset.
         */
        fun computeExpectedPositionMs(
            basePosMs: Long,
            isPlaying: Boolean,
            updatedAtServerTimeMs: Long,
            localNowMs: Long,
            clockOffsetMs: Long
        ): Long {
            if (!isPlaying) return basePosMs.coerceAtLeast(0L)
            val estimatedServerNow = localNowMs + clockOffsetMs
            val elapsed = (estimatedServerNow - updatedAtServerTimeMs).coerceIn(0L, 120_000L)
            return (basePosMs + elapsed).coerceAtLeast(0L)
        }

        fun shouldCorrectDrift(
            localPosMs: Long,
            expectedPosMs: Long,
            thresholdMs: Long = DRIFT_THRESHOLD_MS
        ): Boolean {
            return abs(localPosMs - expectedPosMs) > thresholdMs
        }

        fun normalizeServerUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            return when {
                trimmed.startsWith("ws://", ignoreCase = true) ||
                    trimmed.startsWith("wss://", ignoreCase = true) -> trimmed
                trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.removePrefix("https://")
                trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.removePrefix("http://")
                else -> "ws://$trimmed"
            }
        }
    }

    fun createRoom(
        serverUrl: String,
        displayName: String,
        accessKey: String = "",
        hostOnlyControl: Boolean = true
    ) {
        val norm = normalizeServerUrl(serverUrl)
        if (norm.isBlank()) {
            _state.value = _state.value.copy(errorMessage = "Server URL required (e.g. ws://IP:8765)")
            return
        }
        pendingModeCreate = true
        pendingRoomCode = ""
        pendingDisplayName = displayName.trim().ifBlank { "Host" }
        pendingAccessKey = accessKey.trim()
        pendingHostOnly = hostOnlyControl
        connectInternal(norm)
    }

    fun joinRoom(
        serverUrl: String,
        roomCode: String,
        displayName: String,
        accessKey: String = ""
    ) {
        val norm = normalizeServerUrl(serverUrl)
        val cleanCode = roomCode.filter { it.isDigit() }.take(6)
        if (norm.isBlank()) {
            _state.value = _state.value.copy(errorMessage = "Server URL required")
            return
        }
        if (cleanCode.length != 6) {
            _state.value = _state.value.copy(errorMessage = "Enter a 6-digit room code")
            return
        }
        pendingModeCreate = false
        pendingRoomCode = cleanCode
        pendingDisplayName = displayName.trim().ifBlank { "Guest" }
        pendingAccessKey = accessKey.trim()
        connectInternal(norm)
    }

    fun setControlMode(hostOnlyControl: Boolean) {
        if (!_state.value.isHost) return
        sendJson(buildJsonObject {
            put("type", "SET_CONTROL_MODE")
            put("hostOnlyControl", hostOnlyControl)
        }.toString())
    }

    fun sendReaction(emoji: String = "♥") {
        if (!_state.value.isInRoom) return
        sendJson(buildJsonObject {
            put("type", "REACTION")
            put("emoji", emoji)
        }.toString())
    }

    fun broadcastPlaybackState(
        videoId: String,
        title: String,
        artist: String,
        durationSeconds: Long,
        thumbnailUrl: String,
        isPlaying: Boolean,
        positionMs: Long,
        isHeartbeat: Boolean = false
    ) {
        val st = _state.value
        if (!st.canControlPlayback || videoId.isBlank()) return
        sendJson(buildJsonObject {
            put("type", if (isHeartbeat) "HEARTBEAT" else "UPDATE_STATE")
            put("videoId", videoId)
            put("title", title)
            put("artist", artist)
            put("durationSeconds", durationSeconds)
            put("thumbnailUrl", thumbnailUrl)
            put("isPlaying", isPlaying)
            put("positionMs", positionMs.coerceAtLeast(0L))
        }.toString())
    }

    fun leaveRoom() {
        manualDisconnect = true
        reconnectJob?.cancel()
        pingJob?.cancel()
        try {
            sendJson("""{"type":"LEAVE_ROOM"}""")
            webSocket?.close(1000, "User left room")
        } catch (t: Throwable) {
            VeloxLog.warn("Together", "Close warning", "WS_CLOSE", t)
        }
        webSocket = null
        bestRttMs = Long.MAX_VALUE
        _state.value = TogetherUiState(serverUrl = activeServerUrl)
    }

    private fun connectInternal(url: String) {
        manualDisconnect = false
        reconnectJob?.cancel()
        pingJob?.cancel()
        try {
            webSocket?.cancel()
        } catch (_: Throwable) {
            // Best-effort cleanup before opening fresh socket
        }

        activeServerUrl = url
        bestRttMs = Long.MAX_VALUE
        _state.value = _state.value.copy(
            connectionState = TogetherConnectionState.CONNECTING,
            serverUrl = url,
            errorMessage = ""
        )

        val req = try {
            Request.Builder().url(url).build()
        } catch (t: Throwable) {
            VeloxLog.error("Together", "Invalid WebSocket URL: $url", "WS_URL_ERR", t)
            _state.value = _state.value.copy(
                connectionState = TogetherConnectionState.DISCONNECTED,
                errorMessage = "Invalid URL: ${t.message}"
            )
            return
        }

        webSocket = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempts = 0
                VeloxLog.info("Together", "Connected to $url", "WS_OPEN")
                startClockSyncPings()

                val joinFrame = if (pendingModeCreate && pendingRoomCode.isBlank()) {
                    buildJsonObject {
                        put("type", "CREATE_ROOM")
                        put("displayName", pendingDisplayName)
                        put("accessKey", pendingAccessKey)
                        put("hostOnlyControl", pendingHostOnly)
                    }.toString()
                } else {
                    buildJsonObject {
                        put("type", "JOIN_ROOM")
                        put("roomCode", pendingRoomCode)
                        put("displayName", pendingDisplayName)
                        put("accessKey", pendingAccessKey)
                    }.toString()
                }
                webSocket.send(joinFrame)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                VeloxLog.warn("Together", "WebSocket drop: ${t.message}", "WS_DROP", t)
                pingJob?.cancel()
                if (!manualDisconnect) {
                    scheduleReconnect(t.message ?: "Connection lost")
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                pingJob?.cancel()
                if (!manualDisconnect) {
                    scheduleReconnect(reason.ifBlank { "Disconnected ($code)" })
                }
            }
        })
    }

    private fun startClockSyncPings() {
        pingJob?.cancel()
        pingJob = scope.launch {
            // Burst 4 fast pings at startup for sub-30ms clock calibration, then every 12s
            repeat(4) {
                if (!isActive) return@launch
                sendPing()
                delay(350L)
            }
            while (isActive) {
                delay(12_000L)
                sendPing()
            }
        }
    }

    private fun sendPing() {
        sendJson(buildJsonObject {
            put("type", "PING")
            put("t0", System.currentTimeMillis())
        }.toString())
    }

    private fun scheduleReconnect(reason: String) {
        val codeToRejoin = _state.value.roomCode.ifBlank { pendingRoomCode }
        if (codeToRejoin.isBlank() || reconnectAttempts >= 5) {
            _state.value = _state.value.copy(
                connectionState = TogetherConnectionState.DISCONNECTED,
                errorMessage = reason
            )
            return
        }
        pendingModeCreate = false
        pendingRoomCode = codeToRejoin
        reconnectAttempts++
        val waitMs = (1000L * reconnectAttempts).coerceAtMost(5000L)
        _state.value = _state.value.copy(
            connectionState = TogetherConnectionState.CONNECTING,
            errorMessage = "Reconnecting ($reconnectAttempts/5)..."
        )
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(waitMs)
            if (!manualDisconnect) {
                connectInternal(activeServerUrl)
            }
        }
    }

    private fun handleIncomingMessage(text: String) {
        try {
            val root = json.parseToJsonElement(text).jsonObject
            when (val type = root["type"]?.jsonPrimitive?.contentOrNull.orEmpty()) {
                "PONG" -> {
                    val t0 = root["t0"]?.jsonPrimitive?.longOrNull ?: return
                    val serverTime = root["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: return
                    val t1 = System.currentTimeMillis()
                    val (rtt, offset) = computeClockOffset(t0, t1, serverTime)
                    if (rtt <= bestRttMs + 25L || bestRttMs == Long.MAX_VALUE) {
                        bestRttMs = minOf(bestRttMs, rtt)
                        _state.value = _state.value.copy(rttMs = rtt, clockOffsetMs = offset)
                    } else {
                        _state.value = _state.value.copy(rttMs = rtt)
                    }
                }
                "ROOM_JOINED" -> {
                    val code = root["roomCode"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val myId = root["clientId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val hostId = root["hostId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val hostOnly = root["hostOnlyControl"]?.jsonPrimitive?.booleanOrNull ?: true
                    val members = parseMembers(root["members"] as? JsonArray)
                    pendingRoomCode = code
                    _state.value = _state.value.copy(
                        connectionState = TogetherConnectionState.IN_ROOM,
                        roomCode = code,
                        myClientId = myId,
                        hostId = hostId,
                        hostOnlyControl = hostOnly,
                        members = members,
                        errorMessage = ""
                    )
                    VeloxLog.info("Together", "Joined room $code (${members.size} listener(s))", "ROOM_OK")
                    (root["state"] as? JsonObject)?.let { stateObj ->
                        parseRemoteState(stateObj)?.let { remote ->
                            onRemoteStateReceived?.invoke(remote, _state.value.clockOffsetMs)
                        }
                    }
                }
                "ROOM_MEMBERS" -> {
                    val hostId = root["hostId"]?.jsonPrimitive?.contentOrNull ?: _state.value.hostId
                    val hostOnly = root["hostOnlyControl"]?.jsonPrimitive?.booleanOrNull ?: _state.value.hostOnlyControl
                    val members = parseMembers(root["members"] as? JsonArray)
                    _state.value = _state.value.copy(
                        hostId = hostId,
                        hostOnlyControl = hostOnly,
                        members = members
                    )
                }
                "STATE" -> {
                    val stateObj = root["state"] as? JsonObject ?: return
                    val remote = parseRemoteState(stateObj) ?: return
                    onRemoteStateReceived?.invoke(remote, _state.value.clockOffsetMs)
                }
                "REACTION" -> {
                    val emoji = root["emoji"]?.jsonPrimitive?.contentOrNull ?: "♥"
                    val from = root["from"]?.jsonPrimitive?.contentOrNull ?: "Partner"
                    val label = "$emoji $from"
                    _state.value = _state.value.copy(lastReaction = label)
                    onReactionReceived?.invoke(label)
                }
                "ERROR" -> {
                    val msg = root["message"]?.jsonPrimitive?.contentOrNull ?: "Sync error"
                    VeloxLog.warn("Together", "Server error: $msg", "WS_SRV_ERR")
                    _state.value = _state.value.copy(errorMessage = msg)
                }
                else -> Unit
            }
        } catch (t: Throwable) {
            VeloxLog.warn("Together", "Failed parsing WebSocket message", "WS_PARSE", t)
        }
    }

    private fun parseMembers(arr: JsonArray?): List<TogetherMember> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            TogetherMember(
                id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Listener" },
                isHost = o["isHost"]?.jsonPrimitive?.booleanOrNull ?: false
            )
        }
    }

    private fun parseRemoteState(o: JsonObject): RemoteSyncState? {
        val vid = o["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (vid.isBlank()) return null
        return RemoteSyncState(
            videoId = vid,
            title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Track $vid" },
            artist = o["artist"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "YouTube" },
            durationSeconds = o["durationSeconds"]?.jsonPrimitive?.longOrNull ?: 0L,
            thumbnailUrl = o["thumbnailUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" },
            isPlaying = o["isPlaying"]?.jsonPrimitive?.booleanOrNull ?: false,
            positionMs = o["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            updatedAtServerTimeMs = o["updatedAtServerTimeMs"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis(),
            isHeartbeat = o["isHeartbeat"]?.jsonPrimitive?.booleanOrNull ?: false
        )
    }

    private fun sendJson(payload: String) {
        try {
            webSocket?.send(payload)
        } catch (t: Throwable) {
            VeloxLog.warn("Together", "WebSocket send failed", "WS_SEND_ERR", t)
        }
    }
}
