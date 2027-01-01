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
import kotlinx.coroutines.flow.update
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
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

enum class TogetherConnectionState {
    DISCONNECTED,
    CONNECTING,
    ONLINE,
    IN_ROOM
}

data class PinnedTrackInfo(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val thumbnailUrl: String = ""
)

data class TogetherQueueItem(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val durationSeconds: Long = 0L,
    val thumbnailUrl: String = "",
    val addedById: String = "",
    val addedByName: String = ""
)

data class TogetherMember(
    val id: String,
    val veloxId: String = "",
    val name: String,
    val bio: String = "",
    val statusBadge: String = "",
    val avatarRingHex: String = "",
    val avatarB64: String = "",
    val pinnedTrack: PinnedTrackInfo? = null,
    val isHost: Boolean
)

data class FriendPresence(
    val veloxId: String,
    val name: String = "",
    val bio: String = "",
    val statusBadge: String = "",
    val avatarRingHex: String = "",
    val avatarB64: String = "",
    val pinnedTrack: PinnedTrackInfo? = null,
    val online: Boolean = false,
    val roomCode: String = "",
    val trackTitle: String = "",
    val trackArtist: String = "",
    val isPlaying: Boolean = false
)

data class PendingInvite(
    val fromName: String,
    val fromVeloxId: String,
    val roomCode: String,
    val trackTitle: String,
    val fromStatusBadge: String = "",
    val fromAvatarRingHex: String = ""
)

data class RemoteSyncState(
    val videoId: String,
    val nextVideoId: String = "",
    val title: String,
    val artist: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val updatedAtServerTimeMs: Long,
    val isHeartbeat: Boolean,
    val stateSeq: Long = 0L,
    val isVideoMode: Boolean = false
)

data class JamInviteTarget(
    val roomCode: String,
    val serverUrl: String
)

data class SyncCorrection(
    val hardSeekToMs: Long? = null,
    val targetSpeed: Float = 1.0f,
    val driftMs: Long = 0L
)

data class TogetherChatMessage(
    val id: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestampMs: Long
)

data class TogetherUiState(
    val connectionState: TogetherConnectionState = TogetherConnectionState.DISCONNECTED,
    val isReconnecting: Boolean = false,
    val serverUrl: String = "",
    val roomCode: String = "",
    val myClientId: String = "",
    val hostId: String = "",
    val hostOnlyControl: Boolean = true,
    val members: List<TogetherMember> = emptyList(),
    val onlineUsers: List<FriendPresence> = emptyList(),
    val friendPresence: Map<String, FriendPresence> = emptyMap(),
    val pendingInvite: PendingInvite? = null,
    val chatMessages: List<TogetherChatMessage> = emptyList(),
    val unreadChatCount: Int = 0,
    val sharedQueue: List<TogetherQueueItem> = emptyList(),
    val rttMs: Long = 0L,
    val clockOffsetMs: Long = 0L,
    val syncDriftMs: Long = 0L,
    val isSyncLocked: Boolean = false,
    val lastReaction: String = "",
    val errorMessage: String = ""
) {
    val isOnline: Boolean get() = connectionState == TogetherConnectionState.ONLINE || connectionState == TogetherConnectionState.IN_ROOM
    val isInRoom: Boolean get() = connectionState == TogetherConnectionState.IN_ROOM && roomCode.isNotBlank()
    val isHost: Boolean get() = isInRoom && myClientId.isNotBlank() && myClientId == hostId
    val canControlPlayback: Boolean get() = isInRoom && !isReconnecting && (isHost || !hostOnlyControl)
    /** Only the single room Host emits periodic heartbeats to prevent dual-heartbeat ping-pong loops. */
    val canSendHeartbeat: Boolean get() = isInRoom && !isReconnecting && isHost
    /** True ONLY when this device is a Guest restricted by hostOnlyControl (never locks Host during brief reconnects!). */
    val isLockedByHostOnly: Boolean get() = isInRoom && hostOnlyControl && hostId.isNotBlank() && myClientId.isNotBlank() && !isHost
}

/**
 * Hardened, Low-Latency WebSocket Client for VELOX Together & Private Friends.
 * - Authenticates via private ACCESS_KEY (never hardcoded in app).
 * - Maintains live Friend Presence ("Now Playing") + 1-Tap Room Invites.
 * - NTP clock offset calibration + >400ms drift correction + auto-reconnect.
 */
class TogetherSyncClient(
    httpClient: OkHttpClient
) {
    // Dedicated WebSocket client: 15s protocol PING keepalive + infinite read timeout
    // so mobile NAT/4G and background transitions never hit a 35s SocketTimeoutException!
    private val wsHttpClient: OkHttpClient = httpClient.newBuilder()
        .pingInterval(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(TogetherUiState())
    val state: StateFlow<TogetherUiState> = _state.asStateFlow()

    private val wsLock = Any()
    private val connectionGen = AtomicLong(0L)

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var manualDisconnect: Boolean = true
    @Volatile
    private var activeServerUrl: String = ""
    @Volatile
    private var activeAccessKey: String = ""
    @Volatile
    private var activeVeloxId: String = ""
    @Volatile
    private var activeDisplayName: String = "VELOX"
    @Volatile
    private var activeBio: String = ""
    @Volatile
    private var activeStatusBadge: String = ""
    @Volatile
    private var activeAvatarRingHex: String = ""
    @Volatile
    private var activeAvatarB64: String = ""
    @Volatile
    private var activePinnedTrack: PinnedTrackInfo? = null
    @Volatile
    private var activeFriendIds: List<String> = emptyList()

    @Volatile
    private var pendingAfterAuthAction: String = "" // "", "CREATE", "JOIN", "REJOIN"
    @Volatile
    private var pendingRoomCode: String = ""
    @Volatile
    private var pendingHostOnly: Boolean = true
    @Volatile
    private var wasHostInRoom: Boolean = false
    @Volatile
    private var lastHostOnlyControl: Boolean = true
    @Volatile
    private var lastActivityMs: Long = 0L

    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var bestRttMs: Long = Long.MAX_VALUE
    private val ntpLock = Any()
    private val ntpSamples = ArrayDeque<Pair<Long, Long>>() // (rttMs, offsetMs)
    private var reconnectAttempts: Int = 0

    @Volatile
    var onRemoteStateReceived: ((RemoteSyncState, Long) -> Unit)? = null

    @Volatile
    var onRoomJoined: ((isHost: Boolean) -> Unit)? = null

    @Volatile
    var onRoomLeft: (() -> Unit)? = null

    @Volatile
    var onStateRequested: (() -> Unit)? = null

    @Volatile
    var onReactionReceived: ((String) -> Unit)? = null

    @Volatile
    var onChatMessageReceived: ((TogetherChatMessage) -> Unit)? = null

    @Volatile
    var onInviteReceived: ((PendingInvite) -> Unit)? = null

    @Volatile
    var onInfoBanner: ((String) -> Unit)? = null

    @Volatile
    var onOnlineConnected: (() -> Unit)? = null

    companion object {
        const val DRIFT_THRESHOLD_MS = 400L
        const val PLL_DEADZONE_MS = 75L
        const val PLL_HARD_SEEK_THRESHOLD_MS = 650L
        const val PLL_HEARTBEAT_HARD_SEEK_FORWARD_MS = 1_800L
        const val PLL_HEARTBEAT_HARD_SEEK_BACKWARD_MS = 2_500L
        const val AUDIO_PIPELINE_LEAD_MS = 60L

        /**
         * Phase-Locked Loop (PLL) audio sync controller:
         * - <= 75ms drift: locked at baseSpeed (zero echo even on voice call!)
         * - Explicit commands (seek/play/track change): hard-seek above 650ms, smooth PLL below.
         * - Periodic heartbeats: wide smooth PLL zone (up to 1.8s behind / 2.5s ahead) at +-1.8%..+-6%
         *   so mobile 4G jitter NEVER causes audible rewinds or stutter loops!
         */
        fun computeSyncCorrection(
            localPosMs: Long,
            expectedPosMs: Long,
            isPlaying: Boolean,
            baseSpeed: Float = 1.0f,
            isHeartbeat: Boolean = false
        ): SyncCorrection {
            val drift = expectedPosMs - localPosMs // positive = local is behind host
            val absDrift = abs(drift)
            if (!isPlaying) {
                return if (absDrift > 200L) {
                    SyncCorrection(hardSeekToMs = expectedPosMs.coerceAtLeast(0L), targetSpeed = baseSpeed, driftMs = drift)
                } else {
                    SyncCorrection(hardSeekToMs = null, targetSpeed = baseSpeed, driftMs = drift)
                }
            }
            if (absDrift <= PLL_DEADZONE_MS) {
                return SyncCorrection(hardSeekToMs = null, targetSpeed = baseSpeed, driftMs = drift)
            }
            val hardThreshold = if (isHeartbeat) {
                if (drift >= 0L) PLL_HEARTBEAT_HARD_SEEK_FORWARD_MS else PLL_HEARTBEAT_HARD_SEEK_BACKWARD_MS
            } else {
                PLL_HARD_SEEK_THRESHOLD_MS
            }
            if (absDrift > hardThreshold) {
                val leadTarget = (expectedPosMs + AUDIO_PIPELINE_LEAD_MS).coerceAtLeast(0L)
                return SyncCorrection(hardSeekToMs = leadTarget, targetSpeed = baseSpeed, driftMs = drift)
            }
            val maxDelta = if (isHeartbeat) 0.06f else 0.05f
            val frac = (absDrift.toFloat() / hardThreshold.toFloat()).coerceIn(0.35f, 1.0f)
            val delta = maxDelta * frac
            val nudged = if (drift > 0L) baseSpeed + delta else baseSpeed - delta
            return SyncCorrection(
                hardSeekToMs = null,
                targetSpeed = nudged.coerceIn(0.5f, 2.0f),
                driftMs = drift
            )
        }

        /**
         * Builds a clickable HTTPS/HTTP Jam Invite URL derived dynamically from the user's
         * configured sync server (zero secrets, zero hardcoded domains).
         */
        fun buildJamInviteUrl(serverUrl: String, roomCode: String): String {
            val code = roomCode.filter { it.isDigit() }.take(6)
            if (code.length != 6) return ""
            val norm = normalizeServerUrl(serverUrl).trimEnd('/')
            if (norm.isBlank()) return "velox://jam?room=$code"
            val httpBase = when {
                norm.startsWith("wss://", ignoreCase = true) -> "https://" + norm.substring(6)
                norm.startsWith("ws://", ignoreCase = true) -> "http://" + norm.substring(5)
                else -> norm
            }
            return "$httpBase/join/$code"
        }

        /**
         * Parses both `velox://jam?room=123456&server=...` and clickable
         * `https://<host>/velox-sync/join/123456` links (even embedded inside chat text).
         */
        fun parseJamInviteUri(raw: String): JamInviteTarget? {
            val text = raw.trim()
            if (text.isBlank()) return null

            val veloxMatch = Regex("""velox://jam\?[^\s]+""", RegexOption.IGNORE_CASE).find(text)
            if (veloxMatch != null) {
                val query = veloxMatch.value.substringAfter("?", "")
                var room = ""
                var server = ""
                for (part in query.split("&")) {
                    val k = part.substringBefore("=").lowercase()
                    val v = runCatching {
                        java.net.URLDecoder.decode(part.substringAfter("=", ""), "UTF-8")
                    }.getOrDefault(part.substringAfter("=", ""))
                    when (k) {
                        "room", "code" -> room = v.filter { it.isDigit() }.take(6)
                        "server", "s" -> server = normalizeServerUrl(v)
                    }
                }
                if (room.length == 6) return JamInviteTarget(roomCode = room, serverUrl = server)
            }

            val httpMatch = Regex("""(https?://[^\s/]+(?:/[^\s?#]*)?)/join/(\d{6})(?:[/?#]|$)""", RegexOption.IGNORE_CASE).find(text)
            if (httpMatch != null) {
                val base = httpMatch.groupValues[1].trimEnd('/')
                val room = httpMatch.groupValues[2]
                return JamInviteTarget(roomCode = room, serverUrl = normalizeServerUrl(base))
            }
            return null
        }

        fun computeReconnectDelayMs(attempt: Int): Long {
            return when {
                attempt <= 1 -> 1_000L
                attempt == 2 -> 2_000L
                attempt == 3 -> 4_000L
                attempt == 4 -> 8_000L
                attempt == 5 -> 12_000L
                else -> 15_000L
            }
        }

        fun computeClockOffset(t0Ms: Long, t1Ms: Long, serverTimeMs: Long): Pair<Long, Long> {
            val rtt = (t1Ms - t0Ms).coerceAtLeast(0L)
            val offset = serverTimeMs - (t0Ms + rtt / 2L)
            return rtt to offset
        }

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
                trimmed.firstOrNull()?.isDigit() == true -> "ws://$trimmed"
                else -> "wss://$trimmed"
            }
        }
    }

    fun connectOnline(
        serverUrl: String,
        accessKey: String,
        myVeloxId: String,
        displayName: String,
        friendIds: List<String>,
        bio: String = activeBio,
        statusBadge: String = activeStatusBadge,
        avatarRingHex: String = activeAvatarRingHex,
        avatarB64: String = activeAvatarB64,
        pinnedTrack: PinnedTrackInfo? = activePinnedTrack
    ) {
        val norm = normalizeServerUrl(serverUrl)
        if (norm.isBlank()) {
            _state.update { it.copy(errorMessage = "Sunucu adresi gerekli (ör. wss://...)") }
            return
        }
        val sameServerAndKey = _state.value.isOnline &&
            activeServerUrl == norm &&
            activeAccessKey == accessKey.trim() &&
            webSocket != null
        activeAccessKey = accessKey.trim()
        activeVeloxId = myVeloxId.trim().uppercase()
        activeDisplayName = displayName.trim().ifBlank { "VELOX" }
        activeBio = bio.trim().take(48)
        activeStatusBadge = statusBadge.trim().take(28)
        activeAvatarRingHex = avatarRingHex.trim().uppercase()
        activeAvatarB64 = avatarB64.trim().take(220_000)
        activePinnedTrack = pinnedTrack
        activeFriendIds = friendIds
        // Already online on the same server with same credentials? Just push profile update!
        if (sameServerAndKey) {
            updateProfile(activeDisplayName, activeBio, activeStatusBadge, activeAvatarRingHex, activeAvatarB64, activePinnedTrack)
            return
        }
        pendingAfterAuthAction = ""
        pendingRoomCode = ""
        connectInternal(norm)
    }

    fun updateProfile(
        displayName: String,
        bio: String,
        statusBadge: String,
        avatarRingHex: String,
        avatarB64: String = activeAvatarB64,
        pinnedTrack: PinnedTrackInfo? = activePinnedTrack
    ) {
        activeDisplayName = displayName.trim().ifBlank { activeDisplayName }
        activeBio = bio.trim().take(48)
        activeStatusBadge = statusBadge.trim().take(28)
        activeAvatarRingHex = avatarRingHex.trim().uppercase()
        activeAvatarB64 = avatarB64.trim().take(220_000)
        activePinnedTrack = pinnedTrack
        if (!_state.value.isOnline) return
        sendJson(buildJsonObject {
            put("type", "UPDATE_PROFILE")
            put("displayName", activeDisplayName)
            put("bio", activeBio)
            put("statusBadge", activeStatusBadge)
            put("avatarRingHex", activeAvatarRingHex)
            put("avatarB64", activeAvatarB64)
            if (pinnedTrack != null && pinnedTrack.videoId.isNotBlank()) {
                put("pinnedTrack", buildJsonObject {
                    put("videoId", pinnedTrack.videoId)
                    put("title", pinnedTrack.title)
                    put("artist", pinnedTrack.artist)
                    put("thumbnailUrl", pinnedTrack.thumbnailUrl)
                })
            } else {
                put("pinnedTrack", kotlinx.serialization.json.JsonNull)
            }
        }.toString())
    }

    fun createRoom(
        serverUrl: String,
        displayName: String,
        accessKey: String = "",
        myVeloxId: String = activeVeloxId,
        friendIds: List<String> = activeFriendIds,
        hostOnlyControl: Boolean = true
    ) {
        val norm = normalizeServerUrl(serverUrl)
        if (norm.isBlank()) {
            _state.update { it.copy(errorMessage = "Sunucu adresi gerekli") }
            return
        }
        activeAccessKey = accessKey.trim()
        if (myVeloxId.isNotBlank()) activeVeloxId = myVeloxId.trim().uppercase()
        activeDisplayName = displayName.trim().ifBlank { "Host" }
        activeFriendIds = friendIds
        pendingHostOnly = hostOnlyControl

        if (_state.value.isOnline && activeServerUrl == norm && webSocket != null) {
            sendCreateRoomFrame()
        } else {
            pendingAfterAuthAction = "CREATE"
            pendingRoomCode = ""
            connectInternal(norm)
        }
    }

    fun joinRoom(
        serverUrl: String,
        roomCode: String,
        displayName: String,
        accessKey: String = "",
        myVeloxId: String = activeVeloxId,
        friendIds: List<String> = activeFriendIds
    ) {
        val norm = normalizeServerUrl(serverUrl)
        val cleanCode = roomCode.filter { it.isDigit() }.take(6)
        if (norm.isBlank()) {
            _state.update { it.copy(errorMessage = "Sunucu adresi gerekli") }
            return
        }
        if (cleanCode.length != 6) {
            _state.update { it.copy(errorMessage = "6 haneli oda kodu gir") }
            return
        }
        activeAccessKey = accessKey.trim()
        if (myVeloxId.isNotBlank()) activeVeloxId = myVeloxId.trim().uppercase()
        activeDisplayName = displayName.trim().ifBlank { "Guest" }
        activeFriendIds = friendIds
        pendingRoomCode = cleanCode

        if (_state.value.isOnline && activeServerUrl == norm && webSocket != null) {
            sendJoinRoomFrame(cleanCode)
        } else {
            pendingAfterAuthAction = "JOIN"
            connectInternal(norm)
        }
    }

    fun updateWatchedFriends(friendIds: List<String>) {
        activeFriendIds = friendIds
        if (!_state.value.isOnline) return
        sendJson(buildJsonObject {
            put("type", "SET_FRIENDS")
            putJsonArray("friendIds") {
                friendIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            }
        }.toString())
    }

    fun updateNowPlayingPresence(trackTitle: String, trackArtist: String, isPlaying: Boolean) {
        if (!_state.value.isOnline) return
        sendJson(buildJsonObject {
            put("type", "UPDATE_PRESENCE")
            put("trackTitle", trackTitle.take(120))
            put("trackArtist", trackArtist.take(80))
            put("isPlaying", isPlaying)
        }.toString())
    }

    fun inviteFriend(targetVeloxId: String, trackTitle: String, hostOnlyControl: Boolean = true) {
        if (!_state.value.isOnline) {
            _state.update { it.copy(errorMessage = "Önce sunucuya bağlan") }
            return
        }
        sendJson(buildJsonObject {
            put("type", "INVITE_FRIEND")
            put("targetVeloxId", targetVeloxId.trim().uppercase())
            put("trackTitle", trackTitle.take(120))
            put("hostOnlyControl", hostOnlyControl)
        }.toString())
    }

    fun acceptPendingInvite() {
        val inv = _state.value.pendingInvite ?: return
        _state.update { it.copy(pendingInvite = null) }
        if (_state.value.isOnline && webSocket != null) {
            sendJoinRoomFrame(inv.roomCode)
        } else if (activeServerUrl.isNotBlank()) {
            joinRoom(activeServerUrl, inv.roomCode, activeDisplayName, activeAccessKey, activeVeloxId, activeFriendIds)
        }
    }

    fun dismissPendingInvite() {
        _state.update { it.copy(pendingInvite = null) }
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

    fun sendChatMessage(rawText: String) {
        if (!_state.value.isInRoom) return
        val clean = rawText.replace(Regex("\\s+"), " ").trim().take(240)
        if (clean.isBlank()) return
        sendJson(buildJsonObject {
            put("type", "CHAT")
            put("text", clean)
        }.toString())
    }

    fun markChatRead() {
        _state.update { cur ->
            if (cur.unreadChatCount == 0) cur else cur.copy(unreadChatCount = 0)
        }
    }

    fun addToSharedQueue(
        videoId: String,
        title: String,
        artist: String,
        durationSeconds: Long,
        thumbnailUrl: String,
        playNext: Boolean = false
    ) {
        if (!_state.value.isInRoom || videoId.isBlank()) return
        sendJson(buildJsonObject {
            put("type", "QUEUE_ADD")
            put("playNext", playNext)
            put("item", buildJsonObject {
                put("videoId", videoId)
                put("title", title.take(160))
                put("artist", artist.take(120))
                put("durationSeconds", durationSeconds)
                put("thumbnailUrl", thumbnailUrl.take(260))
            })
        }.toString())
    }

    fun addBatchToSharedQueue(items: List<TogetherQueueItem>) {
        if (!_state.value.isInRoom || items.isEmpty()) return
        sendJson(buildJsonObject {
            put("type", "QUEUE_ADD_BATCH")
            putJsonArray("items") {
                items.take(40).forEach { it ->
                    add(buildJsonObject {
                        put("videoId", it.videoId)
                        put("title", it.title.take(160))
                        put("artist", it.artist.take(120))
                        put("durationSeconds", it.durationSeconds)
                        put("thumbnailUrl", it.thumbnailUrl.take(260))
                    })
                }
            }
        }.toString())
    }

    fun removeFromSharedQueue(videoId: String) {
        if (!_state.value.isInRoom || videoId.isBlank()) return
        sendJson(buildJsonObject {
            put("type", "QUEUE_REMOVE")
            put("videoId", videoId)
        }.toString())
    }

    fun clearSharedQueue() {
        if (!_state.value.isInRoom) return
        sendJson("""{"type":"QUEUE_CLEAR"}""")
    }

    fun reportSyncDrift(absDriftMs: Long) {
        val clamped = absDriftMs.coerceAtLeast(0L)
        val locked = clamped <= PLL_DEADZONE_MS + 25L
        _state.update { cur ->
            if (cur.syncDriftMs == clamped && cur.isSyncLocked == locked) cur
            else cur.copy(syncDriftMs = clamped, isSyncLocked = locked)
        }
    }

    fun broadcastPlaybackState(
        videoId: String,
        title: String,
        artist: String,
        durationSeconds: Long,
        thumbnailUrl: String,
        isPlaying: Boolean,
        positionMs: Long,
        isHeartbeat: Boolean = false,
        nextVideoId: String = "",
        isVideoMode: Boolean = false
    ) {
        val st = _state.value
        if (videoId.isBlank()) return
        if (isHeartbeat && !st.canSendHeartbeat) return
        if (!isHeartbeat && !st.canControlPlayback) return
        val hasClock = bestRttMs < Long.MAX_VALUE
        val sampledAtServerMs = System.currentTimeMillis() + st.clockOffsetMs
        sendJson(buildJsonObject {
            put("type", if (isHeartbeat) "HEARTBEAT" else "UPDATE_STATE")
            put("videoId", videoId)
            if (nextVideoId.length == 11) put("nextVideoId", nextVideoId)
            put("title", title)
            put("artist", artist)
            put("durationSeconds", durationSeconds)
            put("thumbnailUrl", thumbnailUrl)
            put("isPlaying", isPlaying)
            put("isVideoMode", isVideoMode)
            put("positionMs", positionMs.coerceAtLeast(0L))
            if (hasClock) put("sampledAtServerTimeMs", sampledAtServerMs)
        }.toString())
    }

    fun leaveRoom() {
        val hadRoom = _state.value.roomCode.isNotBlank()
        pendingRoomCode = ""
        pendingAfterAuthAction = ""
        wasHostInRoom = false
        if (hadRoom) {
            sendJson("""{"type":"LEAVE_ROOM"}""")
            _state.update { cur ->
                cur.copy(
                    connectionState = if (webSocket != null && !cur.isReconnecting) {
                        TogetherConnectionState.ONLINE
                    } else {
                        TogetherConnectionState.DISCONNECTED
                    },
                    isReconnecting = false,
                    roomCode = "",
                    hostId = "",
                    members = emptyList(),
                    chatMessages = emptyList(),
                    unreadChatCount = 0,
                    sharedQueue = emptyList(),
                    syncDriftMs = 0L,
                    isSyncLocked = false,
                    errorMessage = ""
                )
            }
            onRoomLeft?.invoke()
            if (webSocket == null) {
                disconnectAll()
            }
        } else {
            disconnectAll()
        }
    }

    fun disconnectAll() {
        manualDisconnect = true
        reconnectJob?.cancel()
        pingJob?.cancel()
        try {
            webSocket?.close(1000, "User disconnected")
        } catch (t: Throwable) {
            VeloxLog.warn("Together", "Close warning", "WS_CLOSE", t)
        }
        webSocket = null
        bestRttMs = Long.MAX_VALUE
        synchronized(ntpLock) { ntpSamples.clear() }
        pendingRoomCode = ""
        pendingAfterAuthAction = ""
        wasHostInRoom = false
        reconnectAttempts = 0
        _state.value = TogetherUiState(serverUrl = activeServerUrl)
        onRoomLeft?.invoke()
    }

    /**
     * Called from MainActivity.onResume(): snaps an interrupted or background-paused
     * WebSocket straight back into the active room in <300ms.
     */
    fun onAppForegrounded() {
        if (manualDisconnect || activeServerUrl.isBlank()) return
        val st = _state.value
        val staleMs = if (lastActivityMs > 0L) System.currentTimeMillis() - lastActivityMs else 0L
        // Never abort a freshly started cold-start or Jam deep-link WebSocket handshake!
        if (st.connectionState == TogetherConnectionState.CONNECTING && webSocket != null && !st.isReconnecting && staleMs < 10_000L) {
            return
        }
        val preservePendingAction = pendingAfterAuthAction == "JOIN" || pendingAfterAuthAction == "CREATE"
        if (webSocket == null || st.isReconnecting || st.connectionState == TogetherConnectionState.DISCONNECTED) {
            VeloxLog.info("Together", "Foreground resume -> immediate reconnect", "WS_FG_RECONN")
            reconnectAttempts = 0
            reconnectJob?.cancel()
            val room = st.roomCode.ifBlank { pendingRoomCode }
            if (room.length == 6 && !preservePendingAction) {
                pendingAfterAuthAction = "REJOIN"
                pendingRoomCode = room
            }
            connectInternal(activeServerUrl, preserveRoomUi = room.length == 6 && st.roomCode.length == 6)
        } else if (lastActivityMs > 0L && staleMs > 20_000L) {
            // Android Doze may have silently frozen TCP socket without firing onFailure yet
            VeloxLog.info("Together", "Foreground resume after ${staleMs}ms silence -> verifying/reconnecting", "WS_FG_STALE")
            reconnectAttempts = 0
            val room = st.roomCode.ifBlank { pendingRoomCode }
            if (room.length == 6 && !preservePendingAction) {
                pendingAfterAuthAction = "REJOIN"
                pendingRoomCode = room
            }
            connectInternal(activeServerUrl, preserveRoomUi = room.length == 6 && st.roomCode.length == 6)
        } else {
            sendPing()
        }
    }

    /** Called when ConnectivityManager reports Wi-Fi <-> 4G handoff or internet restored. */
    fun onNetworkAvailable() {
        if (manualDisconnect || activeServerUrl.isBlank()) return
        val st = _state.value
        if (webSocket == null || st.isReconnecting || st.connectionState == TogetherConnectionState.DISCONNECTED) {
            VeloxLog.info("Together", "Network restored -> reconnecting Together", "WS_NET_RECONN")
            reconnectAttempts = 0
            reconnectJob?.cancel()
            val room = st.roomCode.ifBlank { pendingRoomCode }
            if (room.length == 6) {
                pendingAfterAuthAction = "REJOIN"
                pendingRoomCode = room
            }
            connectInternal(activeServerUrl, preserveRoomUi = room.length == 6)
        }
    }

    private fun sendCreateRoomFrame() {
        sendJson(buildJsonObject {
            put("type", "CREATE_ROOM")
            put("displayName", activeDisplayName)
            put("accessKey", activeAccessKey)
            put("veloxId", activeVeloxId)
            put("hostOnlyControl", pendingHostOnly)
        }.toString())
    }

    private fun sendJoinRoomFrame(code: String) {
        sendJson(buildJsonObject {
            put("type", "JOIN_ROOM")
            put("roomCode", code)
            put("displayName", activeDisplayName)
            put("accessKey", activeAccessKey)
            put("veloxId", activeVeloxId)
        }.toString())
    }

    private fun sendRejoinRoomFrame(code: String) {
        sendJson(buildJsonObject {
            put("type", "REJOIN_ROOM")
            put("roomCode", code)
            put("displayName", activeDisplayName)
            put("accessKey", activeAccessKey)
            put("veloxId", activeVeloxId)
            put("preferHost", wasHostInRoom)
            put("hostOnlyControl", lastHostOnlyControl)
        }.toString())
    }

    private fun connectInternal(url: String, preserveRoomUi: Boolean = false) {
        manualDisconnect = false
        reconnectJob?.cancel()
        pingJob?.cancel()

        activeServerUrl = url
        bestRttMs = Long.MAX_VALUE
        lastActivityMs = System.currentTimeMillis()
        _state.update { cur ->
            val keepRoom = preserveRoomUi && cur.roomCode.length == 6
            cur.copy(
                connectionState = if (keepRoom) TogetherConnectionState.IN_ROOM else TogetherConnectionState.CONNECTING,
                isReconnecting = keepRoom || reconnectAttempts > 0,
                serverUrl = url,
                errorMessage = ""
            )
        }

        val req = try {
            Request.Builder().url(url).build()
        } catch (t: Throwable) {
            VeloxLog.error("Together", "Invalid WebSocket URL: $url", "WS_URL_ERR", t)
            _state.update {
                it.copy(
                    connectionState = TogetherConnectionState.DISCONNECTED,
                    isReconnecting = false,
                    errorMessage = "Geçersiz sunucu adresi: ${t.message}"
                )
            }
            return
        }

        synchronized(wsLock) {
            val myGen = connectionGen.incrementAndGet()
            try {
                webSocket?.cancel()
            } catch (_: Throwable) {
                // Cleanup old socket
            }
            webSocket = wsHttpClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (myGen != connectionGen.get()) return
                    reconnectAttempts = 0
                    lastActivityMs = System.currentTimeMillis()
                    VeloxLog.info("Together", "Connected to private server", "WS_OPEN")
                    // Authenticate immediately within the 5s fail-closed server deadline
                    val authFrame = buildJsonObject {
                        put("type", "AUTH")
                        put("accessKey", activeAccessKey)
                        put("veloxId", activeVeloxId)
                        put("displayName", activeDisplayName)
                        if (activeBio.isNotBlank()) put("bio", activeBio)
                        if (activeStatusBadge.isNotBlank()) put("statusBadge", activeStatusBadge)
                        if (activeAvatarRingHex.isNotBlank()) put("avatarRingHex", activeAvatarRingHex)
                        if (activeAvatarB64.isNotBlank()) put("avatarB64", activeAvatarB64)
                        activePinnedTrack?.takeIf { it.videoId.isNotBlank() }?.let { pt ->
                            put("pinnedTrack", buildJsonObject {
                                put("videoId", pt.videoId)
                                put("title", pt.title)
                                put("artist", pt.artist)
                                put("thumbnailUrl", pt.thumbnailUrl)
                            })
                        }
                        putJsonArray("friendIds") {
                            activeFriendIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                        }
                    }.toString()
                    webSocket.send(authFrame)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (myGen != connectionGen.get()) return
                    lastActivityMs = System.currentTimeMillis()
                    handleIncomingMessage(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (myGen != connectionGen.get()) return
                    synchronized(wsLock) {
                        if (myGen == connectionGen.get()) this@TogetherSyncClient.webSocket = null
                    }
                    VeloxLog.warn("Together", "WebSocket drop: ${t.message}", "WS_DROP", t)
                    pingJob?.cancel()
                    if (!manualDisconnect) {
                        scheduleReconnect(t.message ?: "Connection lost")
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (myGen != connectionGen.get()) return
                    synchronized(wsLock) {
                        if (myGen == connectionGen.get()) this@TogetherSyncClient.webSocket = null
                    }
                    pingJob?.cancel()
                    if (code == 1008) {
                        // Explicit auth rejection — do NOT spam reconnect and trigger IP ban!
                        val wasInRoom = _state.value.roomCode.isNotBlank()
                        manualDisconnect = true
                        wasHostInRoom = false
                        pendingRoomCode = ""
                        _state.update {
                            it.copy(
                                connectionState = TogetherConnectionState.DISCONNECTED,
                                isReconnecting = false,
                                roomCode = "",
                                hostId = "",
                                members = emptyList(),
                                onlineUsers = emptyList(),
                                syncDriftMs = 0L,
                                isSyncLocked = false,
                                errorMessage = if (reason.contains("Unauthorized", ignoreCase = true) || reason.isBlank()) {
                                    "Şifre hatalı veya erişim reddedildi"
                                } else reason
                            )
                        }
                        if (wasInRoom) onRoomLeft?.invoke()
                        return
                    }
                    if (!manualDisconnect) {
                        scheduleReconnect(reason.ifBlank { "Disconnected ($code)" })
                    }
                }
            })
        }
    }

    private fun startClockSyncPings() {
        pingJob?.cancel()
        synchronized(ntpLock) { ntpSamples.clear() }
        pingJob = scope.launch {
            repeat(6) {
                if (!isActive) return@launch
                sendPing()
                delay(180L)
            }
            while (isActive) {
                delay(8_000L)
                // Proactive zombie-socket watchdog: if Android NAT/4G silently dropped TCP
                // without firing onFailure, force a seamless REJOIN_ROOM right away!
                val silentMs = System.currentTimeMillis() - lastActivityMs
                if (!manualDisconnect && lastActivityMs > 0L && silentMs > 24_000L) {
                    VeloxLog.warn("Together", "Watchdog: ${silentMs}ms silence -> recycling socket", "WS_WATCHDOG")
                    val room = _state.value.roomCode.ifBlank { pendingRoomCode }
                    if (room.length == 6) {
                        pendingAfterAuthAction = "REJOIN"
                        pendingRoomCode = room
                    }
                    connectInternal(activeServerUrl, preserveRoomUi = room.length == 6)
                    return@launch
                }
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
        if (activeServerUrl.isBlank() || manualDisconnect) {
            _state.update {
                it.copy(
                    connectionState = TogetherConnectionState.DISCONNECTED,
                    isReconnecting = false,
                    errorMessage = reason
                )
            }
            return
        }
        val existingRoom = _state.value.roomCode.ifBlank { pendingRoomCode }
        val inRoom = existingRoom.length == 6
        if (inRoom) {
            pendingAfterAuthAction = "REJOIN"
            pendingRoomCode = existingRoom
        }
        // Battery & Log Guard: if app is in background AND not inside an active Jam room,
        // stop hammering DNS/network while Android Doze restricts background sockets.
        // onAppForegrounded() / onNetworkAvailable() will reconnect instantly in <200ms!
        if (!com.velox.studio.VeloxApp.isAppInForeground && !inRoom) {
            reconnectJob?.cancel()
            _state.update {
                it.copy(
                    connectionState = TogetherConnectionState.DISCONNECTED,
                    isReconnecting = false,
                    errorMessage = ""
                )
            }
            return
        }
        reconnectAttempts++
        val isDnsOffline = reason.contains("Unable to resolve host", ignoreCase = true) ||
            reason.contains("UnknownHostException", ignoreCase = true)
        val baseDelay = computeReconnectDelayMs(reconnectAttempts)
        val waitMs = if (isDnsOffline && !com.velox.studio.VeloxApp.isAppInForeground) {
            maxOf(baseDelay * 3L, 30_000L).coerceAtMost(60_000L)
        } else {
            baseDelay
        }
        val keepRoom = inRoom
        _state.update {
            it.copy(
                connectionState = if (keepRoom) TogetherConnectionState.IN_ROOM else TogetherConnectionState.CONNECTING,
                isReconnecting = true,
                errorMessage = ""
            )
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(waitMs)
            if (!manualDisconnect) {
                connectInternal(activeServerUrl, preserveRoomUi = keepRoom)
            }
        }
    }

    private fun handleIncomingMessage(text: String) {
        try {
            val root = json.parseToJsonElement(text).jsonObject
            when (root["type"]?.jsonPrimitive?.contentOrNull.orEmpty()) {
                "AUTH_OK" -> {
                    val myId = root["clientId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val willRejoin = pendingAfterAuthAction == "REJOIN" && pendingRoomCode.length == 6
                    _state.update { cur ->
                        cur.copy(
                            connectionState = if (willRejoin && cur.roomCode.length == 6) {
                                TogetherConnectionState.IN_ROOM
                            } else {
                                TogetherConnectionState.ONLINE
                            },
                            isReconnecting = willRejoin,
                            myClientId = myId,
                            errorMessage = ""
                        )
                    }
                    startClockSyncPings()
                    onOnlineConnected?.invoke()
                    when (pendingAfterAuthAction) {
                        "CREATE" -> {
                            pendingAfterAuthAction = ""
                            sendCreateRoomFrame()
                        }
                        "JOIN" -> {
                            val code = pendingRoomCode
                            pendingAfterAuthAction = ""
                            if (code.length == 6) sendJoinRoomFrame(code)
                        }
                        "REJOIN" -> {
                            val code = pendingRoomCode
                            pendingAfterAuthAction = ""
                            if (code.length == 6) sendRejoinRoomFrame(code)
                        }
                    }
                }
                "PONG" -> {
                    val t0 = root["t0"]?.jsonPrimitive?.longOrNull ?: return
                    val serverTime = root["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: return
                    val t1 = System.currentTimeMillis()
                    val (rtt, offset) = computeClockOffset(t0, t1, serverTime)
                    val filteredOffset = synchronized(ntpLock) {
                        val prevBest = bestRttMs
                        val isOutlierSpike = ntpSamples.size >= 3 &&
                            prevBest < Long.MAX_VALUE &&
                            rtt > maxOf(prevBest * 3L + 250L, 1_200L)
                        if (!isOutlierSpike) {
                            if (ntpSamples.size >= 10) ntpSamples.removeFirst()
                            ntpSamples.addLast(rtt to offset)
                        }
                        val lowestOffsets = ntpSamples.sortedBy { it.first }.take(3).map { it.second }.sorted()
                        val median = if (lowestOffsets.isNotEmpty()) lowestOffsets[lowestOffsets.size / 2] else offset
                        val prevOffset = _state.value.clockOffsetMs
                        if (ntpSamples.size >= 4 && prevBest < Long.MAX_VALUE && abs(median - prevOffset) < 2_000L) {
                            // Smooth slew so mobile RTT jitter never teleports the playhead
                            (prevOffset * 3L + median) / 4L
                        } else {
                            median
                        }
                    }
                    bestRttMs = minOf(bestRttMs, rtt)
                    _state.update { it.copy(rttMs = rtt, clockOffsetMs = filteredOffset) }
                }
                "ONLINE_USERS_SNAPSHOT" -> {
                    val arr = root["users"] as? JsonArray ?: return
                    val list = arr.mapNotNull { el ->
                        parseFriendPresence(el as? JsonObject)
                    }
                    _state.update { cur ->
                        val mergedMap = cur.friendPresence.toMutableMap()
                        for (u in list) mergedMap[u.veloxId] = u
                        cur.copy(onlineUsers = list, friendPresence = mergedMap)
                    }
                }
                "FRIENDS_SNAPSHOT" -> {
                    val arr = root["friends"] as? JsonArray ?: return
                    val map = mutableMapOf<String, FriendPresence>()
                    for (el in arr) {
                        parseFriendPresence(el as? JsonObject)?.let { map[it.veloxId] = it }
                    }
                    _state.update { it.copy(friendPresence = map) }
                }
                "FRIEND_PRESENCE" -> {
                    val fp = parseFriendPresence(root["friend"] as? JsonObject) ?: return
                    _state.update { cur ->
                        val next = cur.friendPresence.toMutableMap()
                        next[fp.veloxId] = fp
                        cur.copy(friendPresence = next)
                    }
                }
                "ROOM_INVITE" -> {
                    val inv = PendingInvite(
                        fromName = root["fromName"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Friend" },
                        fromVeloxId = root["fromVeloxId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        roomCode = root["roomCode"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        trackTitle = root["trackTitle"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        fromStatusBadge = root["fromStatusBadge"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        fromAvatarRingHex = root["fromAvatarRingHex"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    )
                    if (inv.roomCode.length == 6) {
                        _state.update { it.copy(pendingInvite = inv) }
                        onInviteReceived?.invoke(inv)
                    }
                }
                "INVITE_SENT" -> {
                    val toName = root["toName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val offlineQueued = root["offlineQueued"]?.jsonPrimitive?.booleanOrNull == true
                    val msg = if (offlineQueued) {
                        "Davet sıraya alındı ($toName) · açınca anında görünecek"
                    } else {
                        "Davet gönderildi -> $toName"
                    }
                    onInfoBanner?.invoke(msg)
                }
                "ROOM_JOINED" -> {
                    val code = root["roomCode"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val myId = root["clientId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val hostId = root["hostId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val hostOnly = root["hostOnlyControl"]?.jsonPrimitive?.booleanOrNull ?: true
                    val members = parseMembers(root["members"] as? JsonArray)
                    val initialChat = parseChatList(root["chat"] as? JsonArray)
                    val initialQueue = parseQueueList(root["queue"] as? JsonArray)
                    val amHost = myId.isNotBlank() && myId == hostId
                    pendingRoomCode = code
                    wasHostInRoom = amHost
                    lastHostOnlyControl = hostOnly
                    _state.update { cur ->
                        cur.copy(
                            connectionState = TogetherConnectionState.IN_ROOM,
                            isReconnecting = false,
                            roomCode = code,
                            myClientId = myId,
                            hostId = hostId,
                            hostOnlyControl = hostOnly,
                            members = members,
                            chatMessages = if (initialChat.isNotEmpty()) initialChat else cur.chatMessages,
                            sharedQueue = initialQueue,
                            pendingInvite = null,
                            errorMessage = ""
                        )
                    }
                    onRoomJoined?.invoke(amHost)
                    val rejoined = root["rejoined"]?.jsonPrimitive?.booleanOrNull == true
                    if (!amHost && !rejoined) {
                        val hostName = members.firstOrNull { it.isHost }?.name.orEmpty()
                        val bannerText = if (hostName.isNotBlank()) {
                            "$hostName ile birlikte dinleniyor"
                        } else {
                            "Birlikte dinleme başladı · #$code"
                        }
                        onInfoBanner?.invoke(bannerText)
                    }
                    // Only apply stored room state as a Guest (Host pushes its own fresh live state!)
                    if (!amHost) {
                        (root["state"] as? JsonObject)?.let { stateObj ->
                            parseRemoteState(stateObj)?.let { remote ->
                                onRemoteStateReceived?.invoke(remote, _state.value.clockOffsetMs)
                            }
                        }
                    }
                }
                "ROOM_MEMBERS" -> {
                    val hostId = root["hostId"]?.jsonPrimitive?.contentOrNull ?: _state.value.hostId
                    val hostOnly = root["hostOnlyControl"]?.jsonPrimitive?.booleanOrNull ?: _state.value.hostOnlyControl
                    val members = parseMembers(root["members"] as? JsonArray)
                    val myId = _state.value.myClientId
                    if (myId.isNotBlank() && hostId.isNotBlank()) {
                        wasHostInRoom = (myId == hostId)
                    }
                    lastHostOnlyControl = hostOnly
                    _state.update { cur ->
                        cur.copy(
                            hostId = hostId,
                            hostOnlyControl = hostOnly,
                            members = members
                        )
                    }
                }
                "REQUEST_STATE" -> {
                    onStateRequested?.invoke()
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
                    _state.update { it.copy(lastReaction = label) }
                    onReactionReceived?.invoke(label)
                }
                "CHAT" -> {
                    val msgObj = root["message"] as? JsonObject ?: return
                    val chatMsg = parseChatMessage(msgObj) ?: return
                    var addedNew = false
                    _state.update { cur ->
                        if (cur.chatMessages.any { it.id == chatMsg.id }) {
                            cur
                        } else {
                            addedNew = true
                            val nextList = (cur.chatMessages + chatMsg).takeLast(50)
                            val fromOther = chatMsg.senderId.isNotBlank() && chatMsg.senderId != cur.myClientId
                            cur.copy(
                                chatMessages = nextList,
                                unreadChatCount = if (fromOther) cur.unreadChatCount + 1 else cur.unreadChatCount
                            )
                        }
                    }
                    if (addedNew) {
                        onChatMessageReceived?.invoke(chatMsg)
                    }
                }
                "ROOM_QUEUE" -> {
                    val q = parseQueueList(root["queue"] as? JsonArray)
                    _state.update { it.copy(sharedQueue = q) }
                }
                "ERROR" -> {
                    val msg = root["message"]?.jsonPrimitive?.contentOrNull ?: "Sync error"
                    VeloxLog.warn("Together", "Server error: $msg", "WS_SRV_ERR")
                    val roomGone = msg.contains("not found", ignoreCase = true)
                    if (roomGone && _state.value.isReconnecting) {
                        pendingRoomCode = ""
                        wasHostInRoom = false
                        _state.update { cur ->
                            cur.copy(
                                connectionState = TogetherConnectionState.ONLINE,
                                isReconnecting = false,
                                roomCode = "",
                                hostId = "",
                                members = emptyList(),
                                syncDriftMs = 0L,
                                isSyncLocked = false,
                                errorMessage = msg
                            )
                        }
                        onRoomLeft?.invoke()
                    } else {
                        _state.update { it.copy(isReconnecting = false, errorMessage = msg) }
                    }
                }
                else -> Unit
            }
        } catch (t: Throwable) {
            VeloxLog.warn("Together", "Failed parsing WebSocket message", "WS_PARSE", t)
        }
    }

    private fun parsePinnedTrack(o: JsonObject?): PinnedTrackInfo? {
        if (o == null) return null
        val vid = o["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (vid.isBlank() || title.isBlank()) return null
        return PinnedTrackInfo(
            videoId = vid,
            title = title,
            artist = o["artist"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            thumbnailUrl = o["thumbnailUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    private fun parseQueueList(arr: JsonArray?): List<TogetherQueueItem> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val vid = o["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (vid.isBlank() || title.isBlank()) return@mapNotNull null
            TogetherQueueItem(
                videoId = vid,
                title = title,
                artist = o["artist"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                durationSeconds = o["durationSeconds"]?.jsonPrimitive?.longOrNull ?: 0L,
                thumbnailUrl = o["thumbnailUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" },
                addedById = o["addedById"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                addedByName = o["addedByName"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }.take(50)
    }

    private fun parseFriendPresence(o: JsonObject?): FriendPresence? {
        if (o == null) return null
        val vid = o["veloxId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (vid.isBlank()) return null
        return FriendPresence(
            veloxId = vid,
            name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            bio = o["bio"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            statusBadge = o["statusBadge"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            avatarRingHex = o["avatarRingHex"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            avatarB64 = o["avatarB64"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            pinnedTrack = parsePinnedTrack(o["pinnedTrack"] as? JsonObject),
            online = o["online"]?.jsonPrimitive?.booleanOrNull ?: false,
            roomCode = o["roomCode"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            trackTitle = o["trackTitle"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            trackArtist = o["trackArtist"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            isPlaying = o["isPlaying"]?.jsonPrimitive?.booleanOrNull ?: false
        )
    }

    private fun parseMembers(arr: JsonArray?): List<TogetherMember> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            TogetherMember(
                id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                veloxId = o["veloxId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Listener" },
                bio = o["bio"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                statusBadge = o["statusBadge"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                avatarRingHex = o["avatarRingHex"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                avatarB64 = o["avatarB64"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                pinnedTrack = parsePinnedTrack(o["pinnedTrack"] as? JsonObject),
                isHost = o["isHost"]?.jsonPrimitive?.booleanOrNull ?: false
            )
        }
    }

    private fun parseChatMessage(o: JsonObject?): TogetherChatMessage? {
        if (o == null) return null
        val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        if (text.isBlank()) return null
        return TogetherChatMessage(
            id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "${System.currentTimeMillis()}_${text.hashCode()}" },
            senderId = o["senderId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            senderName = o["senderName"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Listener" },
            text = text,
            timestampMs = o["timestampMs"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()
        )
    }

    private fun parseChatList(arr: JsonArray?): List<TogetherChatMessage> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { el -> parseChatMessage(el as? JsonObject) }.takeLast(50)
    }

    private fun parseRemoteState(o: JsonObject): RemoteSyncState? {
        val vid = o["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (vid.isBlank()) return null
        return RemoteSyncState(
            videoId = vid,
            nextVideoId = o["nextVideoId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Track $vid" },
            artist = o["artist"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "YouTube" },
            durationSeconds = o["durationSeconds"]?.jsonPrimitive?.longOrNull ?: 0L,
            thumbnailUrl = o["thumbnailUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" },
            isPlaying = o["isPlaying"]?.jsonPrimitive?.booleanOrNull ?: false,
            positionMs = o["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            updatedAtServerTimeMs = o["updatedAtServerTimeMs"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis(),
            isHeartbeat = o["isHeartbeat"]?.jsonPrimitive?.booleanOrNull ?: false,
            stateSeq = o["stateSeq"]?.jsonPrimitive?.longOrNull ?: 0L,
            isVideoMode = o["isVideoMode"]?.jsonPrimitive?.booleanOrNull ?: false
        )
    }

    private fun sendJson(payload: String) {
        val ws = webSocket
        if (ws == null) {
            if (!manualDisconnect && activeServerUrl.isNotBlank() && reconnectJob?.isActive != true) {
                scheduleReconnect("Socket unavailable")
            }
            return
        }
        try {
            val accepted = ws.send(payload)
            if (!accepted && !manualDisconnect) {
                VeloxLog.warn("Together", "WebSocket send returned false -> scheduling reconnect", "WS_SEND_FALSE")
                this.webSocket = null
                scheduleReconnect("Socket closed")
            }
        } catch (t: Throwable) {
            VeloxLog.warn("Together", "WebSocket send failed", "WS_SEND_ERR", t)
            if (!manualDisconnect) {
                this.webSocket = null
                scheduleReconnect(t.message ?: "Send failed")
            }
        }
    }
}
