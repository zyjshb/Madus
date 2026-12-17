package com.madus.mobile.together

import android.content.Context
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.madus.mobile.data.BilibiliApi
import com.madus.mobile.domain.PlayerCommand
import com.madus.mobile.domain.Track
import com.madus.mobile.player.PlayerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

class TogetherRoomManager(
    context: Context,
    private val scope: CoroutineScope,
    private val playerEngine: PlayerEngine,
    private val biliApi: BilibiliApi,
    private val qualityQnProvider: () -> Int,
    private val ensurePlaybackService: () -> Unit,
) {
    private val appContext = context.applicationContext
    val prefs = TogetherPrefs(appContext)

    private val _ui = MutableStateFlow(TogetherUiState())
    val ui: StateFlow<TogetherUiState> = _ui.asStateFlow()

    private var voiceEngine: TogetherVoiceEngine? = null
    private var syncLoopJob: Job? = null
    private var resolveMediaJob: Job? = null
    private var bufferTimeoutJob: Job? = null
    private var duckRestoreJob: Job? = null
    private var pendingInitialTrack: Track? = null
    private var lastLoadedMediaKey: String = ""
    private var pendingSelfPlayForUrl: String? = null
    private var applyingRemoteSync: Boolean = false
    private var localBufferingReported: Boolean = false
    private var rateCorrectionActive: Boolean = false
    private var isDucked: Boolean = false
    private var mediaErrorRetriedForKey: Boolean = false
    private var syncGraceUntilMs: Long = 0L
    private var lastCorrectiveSeekAtMs: Long = 0L
    private var mediaLoadGeneration: Int = 0
    private val metaCache = HashMap<String, Track>()
    private val resolvedTrackCache = LinkedHashMap<String, Pair<Long, Track>>()

    private val wsListener: TogetherWsClient.Listener = object : TogetherWsClient.Listener {
        override fun onConnecting(reconnecting: Boolean) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update {
                    it.copy(
                        connectionState = if (reconnecting) {
                            TogetherConnectionState.RECONNECTING
                        } else {
                            TogetherConnectionState.CONNECTING
                        },
                        isJoining = !reconnecting,
                        errorBanner = null,
                    )
                }
            }
        }

        override fun onRoomState(state: TogetherWsClient.RoomStateMessage) {
            scope.launch(Dispatchers.Main.immediate) {
                val turnPromise = wsClient.fetchIceServers(_ui.value.serverUrl)
                val isFirstJoin = !_ui.value.isJoined
                val selfIsHost = state.selfUserId.isNotBlank() && state.selfUserId == state.hostId
                val videoWanted = TogetherMediaCodec.isVideoRequested(state.playback.videoUrl)
                _ui.update { cur ->
                    cur.copy(
                        connectionState = TogetherConnectionState.CONNECTED,
                        isJoining = false,
                        isJoined = true,
                        roomId = state.roomId,
                        selfUserId = state.selfUserId,
                        hostId = state.hostId,
                        // 新版房间默认全员可点歌；旧房间若为仅房主，房主进入后立即自动切换
                        controlMode = if (selfIsHost && state.controlMode != TogetherControlMode.EVERYONE) {
                            TogetherControlMode.EVERYONE
                        } else {
                            state.controlMode
                        },
                        maxMembers = state.maxMembers,
                        members = state.members,
                        chatMessages = state.chatHistory.ifEmpty { cur.chatMessages },
                        playback = state.playback,
                        videoExpanded = videoWanted,
                        roomClosedReason = null,
                        errorBanner = null,
                    )
                }

                if (selfIsHost && state.controlMode != TogetherControlMode.EVERYONE) {
                    wsClient.sendControlMode(TogetherControlMode.EVERYONE)
                }

                // 初始化语音引擎（即使用户先闭麦，也能收听队友说话）
                ensureVoiceInitialized(state.selfUserId, turnPromise, state.members)

                val initial = pendingInitialTrack
                pendingInitialTrack = null
                if (isFirstJoin && initial != null && state.playback.videoUrl.isNullOrBlank()) {
                    pickTrack(initial)
                } else {
                    handlePlaybackChanged(state.playback, forceReload = false)
                }
                startSyncLoop()
            }
        }

        override fun onMemberJoined(member: TogetherMember) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    val list = cur.members.filterNot { it.userId == member.userId } + member
                    cur.copy(members = list)
                }
                appendSystemMessage("${member.nickname} 加入了房间")
                voiceEngine?.syncMembers(_ui.value.members, _ui.value.selfUserId)
            }
        }

        override fun onMemberLeft(userId: String, nickname: String, newHostId: String?) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    val updated = cur.members
                        .filterNot { it.userId == userId }
                        .map { m -> if (newHostId != null) m.copy(isHost = m.userId == newHostId) else m }
                    cur.copy(
                        members = updated,
                        hostId = newHostId ?: cur.hostId,
                    )
                }
                if (nickname.isNotBlank()) {
                    appendSystemMessage("$nickname 离开了房间")
                }
                if (newHostId != null && newHostId == _ui.value.selfUserId) {
                    ensureEveryoneCanControl()
                }
                updateVoiceDucking(_ui.value.members, _ui.value.selfUserId)
                voiceEngine?.syncMembers(_ui.value.members, _ui.value.selfUserId)
            }
        }

        override fun onHostChanged(hostId: String, nickname: String) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    cur.copy(
                        hostId = hostId,
                        members = cur.members.map { it.copy(isHost = it.userId == hostId) },
                    )
                }
                if (nickname.isNotBlank()) {
                    appendSystemMessage("$nickname 成为新房主")
                }
                if (hostId == _ui.value.selfUserId) {
                    ensureEveryoneCanControl()
                }
            }
        }

        override fun onSyncAction(action: TogetherWsClient.SyncActionMessage) {
            scope.launch(Dispatchers.Main.immediate) {
                val cur = _ui.value
                val fromSelf = (action.senderId.isNotBlank() && action.senderId == cur.selfUserId) ||
                    (action.byUserId.isNotBlank() && action.byUserId == cur.selfUserId)
                val curPb = cur.playback

                if (action.action == "change_media" && action.mediaInfo != null) {
                    val incomingMedia = action.mediaInfo
                    val keepPlayingForSelf = fromSelf && pendingSelfPlayForUrl == incomingMedia.videoUrl
                    val nextPb = incomingMedia.copy(
                        isPlaying = if (keepPlayingForSelf) true else incomingMedia.isPlaying,
                    )
                    val videoWanted = TogetherMediaCodec.isVideoRequested(nextPb.videoUrl)
                    _ui.update { stateNow ->
                        val base = if (!fromSelf) {
                            stateNow.copy(
                                roomQueue = emptyList(),
                                roomQueueIndex = -1,
                                roomQueueTitle = "",
                            )
                        } else {
                            stateNow
                        }
                        base.copy(
                            playback = nextPb,
                            videoExpanded = if (!fromSelf) videoWanted else base.videoExpanded,
                        )
                    }
                    if (!fromSelf) {
                        val label = nextPb.title ?: nextPb.bvid.ifBlank { "新曲目" }
                        if (action.byNickname.isNotBlank()) {
                            appendSystemMessage("${action.byNickname} 点播了《$label》")
                        }
                        syncGraceUntilMs = System.currentTimeMillis() + 1_200L
                        handlePlaybackChanged(nextPb, forceReload = true)
                    }
                    return@launch
                }

                if (action.action == "play" && fromSelf) {
                    pendingSelfPlayForUrl = null
                }

                val nextIsPlaying = when (action.action) {
                    "play" -> true
                    "pause" -> false
                    else -> curPb.isPlaying
                }
                val nextTimeSec = if (action.action == "rate") curPb.anchorTimeSec else action.currentTimeSec
                val nextPb = curPb.copy(
                    isPlaying = nextIsPlaying,
                    anchorTimeSec = nextTimeSec,
                    anchorServerTimeMs = action.serverTimeMs,
                    playbackRate = action.playbackRate.coerceIn(0.25f, 4.0f),
                )
                _ui.update { it.copy(playback = nextPb) }

                if (!fromSelf && !cur.localIsLoading) {
                    syncGraceUntilMs = System.currentTimeMillis() + 700L
                    applyAnchorImmediate(nextPb)
                }
            }
        }

        override fun onHeartbeatSync(
            playback: TogetherPlaybackInfo,
            members: List<TogetherMember>,
            serverTimeMs: Long,
        ) {
            scope.launch(Dispatchers.Main.immediate) {
                val cur = _ui.value
                // 若本地还没切过媒体或媒体变了，按房态补加载
                val urlChanged = !playback.videoUrl.isNullOrBlank() && playback.videoUrl != cur.playback.videoUrl
                val mergedPlayback = mergeTransportPlayback(playback, cur.playback, serverTimeMs)
                val mergedMembers = mergeHeartbeatMembers(cur.members, members, cur.hostId)
                val videoWanted = TogetherMediaCodec.isVideoRequested(mergedPlayback.videoUrl)
                _ui.update {
                    it.copy(
                        playback = mergedPlayback,
                        members = mergedMembers,
                        connectionState = TogetherConnectionState.CONNECTED,
                        videoExpanded = if (urlChanged) videoWanted else it.videoExpanded,
                    )
                }
                updateVoiceDucking(mergedMembers, cur.selfUserId)
                if (urlChanged) {
                    handlePlaybackChanged(mergedPlayback, forceReload = true)
                } else {
                    evaluateAndApplyDrift(_ui.value)
                }
            }
        }

        override fun onBufferWait(bufferingMembers: List<String>, playback: TogetherPlaybackInfo?) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    cur.copy(
                        bufferingMembers = bufferingMembers,
                        playback = if (playback != null) {
                            mergeTransportPlayback(
                                playback,
                                cur.playback,
                                System.currentTimeMillis() + cur.serverClockOffsetMs,
                            ).copy(isPlaying = false)
                        } else {
                            cur.playback.copy(isPlaying = false)
                        },
                    )
                }
                if (playerEngine.isPlayerPlaying()) {
                    withRemoteSyncGuard { playerEngine.dispatch(PlayerCommand.Pause) }
                }
            }
        }

        override fun onBufferResumed(playback: TogetherPlaybackInfo?) {
            scope.launch(Dispatchers.Main.immediate) {
                val cur = _ui.value
                val pb = if (playback != null) {
                    mergeTransportPlayback(playback, cur.playback, System.currentTimeMillis() + cur.serverClockOffsetMs)
                } else {
                    cur.playback
                }
                _ui.update { stateNow ->
                    stateNow.copy(
                        bufferingMembers = emptyList(),
                        playback = pb,
                    )
                }
                syncGraceUntilMs = System.currentTimeMillis() + 900L
                applyAnchorImmediate(pb)
            }
        }

        /**
         * 服务端心跳/缓冲事件只携带时间锚点，不携带媒体信息。
         * 用时间字段覆盖本地，但保留当前视频地址、标题与已解析的 Track；
         * 否则视频房在看视频时会被心跳清空 videoUrl，导致视频画面/“看视频”入口消失。
         */
        private fun mergeTransportPlayback(
            incoming: TogetherPlaybackInfo,
            current: TogetherPlaybackInfo,
            serverNowMs: Long,
        ): TogetherPlaybackInfo {
            val incomingHasMedia = !incoming.videoUrl.isNullOrBlank()
            if (incomingHasMedia) {
                val sameMedia = incoming.videoUrl == current.videoUrl
                return incoming.copy(
                    headers = if (incoming.headers.isNotEmpty()) incoming.headers else if (sameMedia) current.headers else emptyMap(),
                    title = incoming.title?.takeIf { it.isNotBlank() } ?: current.title.takeIf { sameMedia },
                    durationSec = incoming.durationSec ?: current.durationSec.takeIf { sameMedia },
                    bvid = incoming.bvid.ifBlank { if (sameMedia) current.bvid else "" },
                    cid = incoming.cid.ifBlank { if (sameMedia) current.cid else "" },
                    track = incoming.track ?: current.track?.takeIf { sameMedia && incoming.track == null },
                )
            }
            return current.copy(
                isPlaying = incoming.isPlaying,
                anchorTimeSec = incoming.anchorTimeSec,
                anchorServerTimeMs = if (incoming.anchorServerTimeMs > 0L) incoming.anchorServerTimeMs else serverNowMs,
                playbackRate = if (incoming.playbackRate > 0f) incoming.playbackRate else current.playbackRate,
                durationSec = incoming.durationSec ?: current.durationSec,
            )
        }

        override fun onChatMessage(msg: TogetherChatMessage) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    if (cur.chatMessages.any { it.id == msg.id }) return@update cur
                    val updated = (cur.chatMessages + msg).takeLast(120)
                    cur.copy(chatMessages = updated)
                }
            }
        }

        override fun onVoiceState(userId: String, isMuted: Boolean, isSpeaking: Boolean, isAway: Boolean) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    cur.copy(
                        members = cur.members.map { m ->
                            if (m.userId == userId) {
                                m.copy(isMuted = isMuted, isSpeaking = isSpeaking, isAway = isAway)
                            } else {
                                m
                            }
                        },
                    )
                }
                updateVoiceDucking(_ui.value.members, _ui.value.selfUserId)
            }
        }

        override fun onControlModeChanged(mode: TogetherControlMode, byNickname: String) {
            scope.launch(Dispatchers.Main.immediate) {
                val cur = _ui.value
                if (cur.isHost && mode == TogetherControlMode.HOST_ONLY) {
                    // 房间统一保持全员可点歌
                    if (cur.controlMode != TogetherControlMode.EVERYONE) {
                        _ui.update { it.copy(controlMode = TogetherControlMode.EVERYONE) }
                    }
                    wsClient.sendControlMode(TogetherControlMode.EVERYONE)
                    return@launch
                }
                if (cur.controlMode != mode) {
                    _ui.update { it.copy(controlMode = mode) }
                    appendSystemMessage(
                        if (byNickname.isNotBlank()) "$byNickname 切换为「${mode.label}」" else "房间模式：${mode.label}",
                    )
                }
            }
        }

        override fun onRtcOffer(fromUserId: String, sdpType: String, sdp: String) {
            scope.launch(Dispatchers.Main.immediate) {
                voiceEngine?.handleOffer(fromUserId, sdpType, sdp)
            }
        }

        override fun onRtcAnswer(fromUserId: String, sdpType: String, sdp: String) {
            scope.launch(Dispatchers.Main.immediate) {
                voiceEngine?.handleAnswer(fromUserId, sdpType, sdp)
            }
        }

        override fun onRtcIce(fromUserId: String, candidate: String, sdpMid: String?, sdpMLineIndex: Int) {
            scope.launch(Dispatchers.Main.immediate) {
                voiceEngine?.handleIce(fromUserId, candidate, sdpMid, sdpMLineIndex)
            }
        }

        override fun onPong(rttMs: Int, clockOffsetMs: Long) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { it.copy(rttMs = rttMs, serverClockOffsetMs = clockOffsetMs) }
            }
        }

        override fun onRoomClosed(reason: String) {
            scope.launch(Dispatchers.Main.immediate) {
                cleanupLocalRoomResources()
                _ui.update { cur ->
                    cur.copy(
                        isJoined = false,
                        isJoining = false,
                        connectionState = TogetherConnectionState.DISCONNECTED,
                        roomClosedReason = reason,
                        members = emptyList(),
                        bufferingMembers = emptyList(),
                    )
                }
            }
        }

        override fun onServerError(code: String, message: String) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    cur.copy(
                        isJoining = if (code == "WRONG_PASSWORD" || code == "ROOM_FULL") false else cur.isJoining,
                        errorBanner = message,
                    )
                }
            }
        }

        override fun onDisconnected(willReconnect: Boolean, reason: String) {
            scope.launch(Dispatchers.Main.immediate) {
                _ui.update { cur ->
                    cur.copy(
                        connectionState = if (willReconnect) {
                            TogetherConnectionState.RECONNECTING
                        } else {
                            TogetherConnectionState.DISCONNECTED
                        },
                        isJoining = false,
                        errorBanner = if (!willReconnect && cur.isJoined) reason else cur.errorBanner,
                    )
                }
            }
        }
    }

    private val wsClient: TogetherWsClient = TogetherWsClient(scope, wsListener)

    init {
        playerEngine.onRoomPlayerError = { err ->
            scope.launch(Dispatchers.Main.immediate) {
                onLocalPlaybackError(err)
            }
        }
        scope.launch {
            prefs.flow.collect { s ->
                _ui.update { cur ->
                    cur.copy(
                        serverUrl = s.serverUrl,
                        selfNickname = cur.selfNickname.ifBlank { s.nickname },
                        mediaVolume = s.mediaVolume,
                        voiceGain = s.voiceGain,
                        recentRooms = s.recentRooms,
                    )
                }
            }
        }
    }

    fun isInRoom(): Boolean = _ui.value.isJoined

    fun updateServerUrl(url: String) {
        scope.launch { prefs.setServerUrl(url) }
    }

    fun clearError() {
        _ui.update { it.copy(errorBanner = null, roomClosedReason = null) }
    }

    fun joinRoom(
        roomId: String,
        nickname: String,
        password: String? = null,
        initialTrack: Track? = null,
    ) {
        val cleanId = roomId.trim()
        val cleanNick = nickname.trim()
        if (!ROOM_ID_REGEX.matches(cleanId)) {
            _ui.update { it.copy(errorBanner = "房间号需为 3~32 位字母、数字、下划线或短横线") }
            return
        }
        if (cleanNick.isEmpty() || cleanNick.length > 24) {
            _ui.update { it.copy(errorBanner = "昵称需为 1~24 个字") }
            return
        }

        if (_ui.value.isJoined) {
            leaveRoom()
        }

        pendingInitialTrack = initialTrack
        lastLoadedMediaKey = ""
        playerEngine.setRoomMode(true)
        playerEngine.dispatch(PlayerCommand.Stop)
        playerEngine.setVolume(_ui.value.mediaVolume)

        _ui.update {
            it.copy(
                roomId = cleanId,
                selfNickname = cleanNick,
                chatMessages = emptyList(),
                errorBanner = null,
                roomClosedReason = null,
                playback = TogetherPlaybackInfo(),
                roomQueue = emptyList(),
                roomQueueIndex = -1,
                roomQueueTitle = "",
            )
        }

        scope.launch {
            prefs.setNickname(cleanNick)
            prefs.recordRecentRoom(cleanId, cleanNick)
        }
        wsClient.connect(
            serverHttpUrl = _ui.value.serverUrl,
            roomId = cleanId,
            nickname = cleanNick,
            password = password,
            isReconnect = false,
        )
    }

    fun leaveRoom() {
        wsClient.leaveAndClose()
        cleanupLocalRoomResources()
        _ui.update { cur ->
            TogetherUiState(
                serverUrl = cur.serverUrl,
                selfNickname = cur.selfNickname,
                mediaVolume = cur.mediaVolume,
                voiceGain = cur.voiceGain,
                recentRooms = cur.recentRooms,
            )
        }
    }

    private fun cleanupLocalRoomResources() {
        syncLoopJob?.cancel()
        syncLoopJob = null
        resolveMediaJob?.cancel()
        resolveMediaJob = null
        bufferTimeoutJob?.cancel()
        bufferTimeoutJob = null
        duckRestoreJob?.cancel()
        duckRestoreJob = null
        pendingInitialTrack = null
        lastLoadedMediaKey = ""
        pendingSelfPlayForUrl = null
        localBufferingReported = false
        rateCorrectionActive = false
        isDucked = false
        mediaErrorRetriedForKey = false
        syncGraceUntilMs = 0L
        lastCorrectiveSeekAtMs = 0L

        runCatching { voiceEngine?.release() }
        voiceEngine = null

        playerEngine.dispatch(PlayerCommand.Stop)
        playerEngine.setPlaybackSpeed(1.0f)
        playerEngine.setVolume(1.0f)
        playerEngine.setRoomMode(false)
    }

    private fun ensureVoiceInitialized(
        selfUserId: String,
        iceServers: List<org.webrtc.PeerConnection.IceServer>,
        members: List<TogetherMember>,
    ) {
        if (voiceEngine == null) {
            voiceEngine = TogetherVoiceEngine(
                context = appContext,
                scope = scope,
                callbacks = object : TogetherVoiceEngine.Callbacks {
                    override fun onSendOffer(targetUserId: String, type: String, sdp: String) {
                        wsClient.sendRtcOffer(targetUserId, type, sdp)
                    }

                    override fun onSendAnswer(targetUserId: String, type: String, sdp: String) {
                        wsClient.sendRtcAnswer(targetUserId, type, sdp)
                    }

                    override fun onSendIce(
                        targetUserId: String,
                        candidate: String,
                        sdpMid: String?,
                        sdpMLineIndex: Int,
                    ) {
                        wsClient.sendRtcIce(targetUserId, candidate, sdpMid, sdpMLineIndex)
                    }

                    override fun onLocalSpeakingChanged(speaking: Boolean) {
                        val muted = !_ui.value.micEnabled
                        wsClient.sendVoiceState(isMuted = muted, isSpeaking = speaking)
                        _ui.update { cur ->
                            cur.copy(
                                members = cur.members.map { m ->
                                    if (m.userId == cur.selfUserId) {
                                        m.copy(isMuted = muted, isSpeaking = speaking)
                                    } else m
                                },
                            )
                        }
                    }

                    override fun onRemoteSpeakingMap(map: Map<String, Boolean>) {
                        _ui.update { cur ->
                            cur.copy(
                                members = cur.members.map { m ->
                                    if (m.userId == cur.selfUserId) m
                                    else m.copy(isSpeaking = map[m.userId] == true)
                                },
                            )
                        }
                    }

                    override fun onVoiceReadyChanged(ready: Boolean) {
                        _ui.update { cur ->
                            cur.copy(
                                voiceReady = ready,
                                micPermissionGranted = voiceEngine?.hasMicPermission() == true,
                            )
                        }
                    }

                    override fun onVoiceError(message: String) {
                        _ui.update { it.copy(errorBanner = message) }
                    }
                },
            )
        }
        val engine = voiceEngine ?: return
        val hasPerm = engine.hasMicPermission()
        val cur = _ui.value
        val micOn = cur.micEnabled && hasPerm
        _ui.update { it.copy(micPermissionGranted = hasPerm, micEnabled = micOn) }
        engine.initialize(
            selfUserId = selfUserId,
            iceServers = iceServers,
            micEnabled = micOn,
            speakerOn = cur.speakerOn,
            voiceGain = cur.voiceGain,
        )
        engine.syncMembers(members, selfUserId)
        wsClient.sendVoiceState(isMuted = !micOn, isSpeaking = false)
    }

    fun toggleMic(requestPermission: () -> Unit) {
        val cur = _ui.value
        val engine = voiceEngine
        if (!cur.micEnabled) {
            if (engine == null || !engine.hasMicPermission()) {
                requestPermission()
                return
            }
            engine.onMicPermissionGrantedAndEnable()
            _ui.update { curState ->
                curState.copy(
                    micEnabled = true,
                    micPermissionGranted = true,
                    members = curState.members.map { m ->
                        if (m.userId == curState.selfUserId) m.copy(isMuted = false) else m
                    },
                )
            }
            wsClient.sendVoiceState(isMuted = false, isSpeaking = false)
        } else {
            engine?.setMicEnabled(false)
            _ui.update { curState ->
                curState.copy(
                    micEnabled = false,
                    members = curState.members.map { m ->
                        if (m.userId == curState.selfUserId) m.copy(isMuted = true, isSpeaking = false) else m
                    },
                )
            }
            wsClient.sendVoiceState(isMuted = true, isSpeaking = false)
        }
    }

    fun onMicPermissionGranted() {
        val engine = voiceEngine ?: return
        engine.onMicPermissionGrantedAndEnable()
        _ui.update { cur ->
            cur.copy(
                micEnabled = true,
                micPermissionGranted = true,
                members = cur.members.map { m ->
                    if (m.userId == cur.selfUserId) m.copy(isMuted = false) else m
                },
            )
        }
        wsClient.sendVoiceState(isMuted = false, isSpeaking = false)
    }

    fun toggleSpeaker() {
        val next = !_ui.value.speakerOn
        _ui.update { it.copy(speakerOn = next) }
        voiceEngine?.setSpeakerOn(next)
    }

    fun toggleVolumeDrawer() {
        _ui.update { it.copy(showVolumeDrawer = !it.showVolumeDrawer) }
    }

    fun toggleDanmaku() {
        _ui.update { it.copy(danmakuEnabled = !it.danmakuEnabled) }
    }

    fun setMediaVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        _ui.update { it.copy(mediaVolume = v) }
        applyEffectiveMediaVolume()
        scope.launch { prefs.setVolumes(v, _ui.value.voiceGain) }
    }

    fun setVoiceGain(gain: Float) {
        val g = gain.coerceIn(0f, 2f)
        _ui.update { it.copy(voiceGain = g) }
        voiceEngine?.setVoiceGain(g)
        scope.launch { prefs.setVolumes(_ui.value.mediaVolume, g) }
    }

    fun toggleVideoExpanded() {
        setVideoExpanded(!_ui.value.videoExpanded)
    }

    /** 听歌/看视频切换：更新本地并广播给房间，所有人同步切换当前曲目的音/视频流。 */
    fun setVideoExpanded(expanded: Boolean) {
        val cur = _ui.value
        if (cur.videoExpanded == expanded) return
        val pb = cur.playback
        if (!cur.isJoined || pb.videoUrl.isNullOrBlank()) {
            _ui.update { it.copy(videoExpanded = expanded) }
            return
        }
        val track = pb.track ?: TogetherMediaCodec.decodeTrack(pb)
        if (track == null) {
            _ui.update { it.copy(videoExpanded = expanded) }
            return
        }
        val keepPosSec = (playerEngine.currentPositionMs() / 1000.0).coerceAtLeast(0.0)
        val media = TogetherMediaCodec.encodeTrack(track, videoMode = expanded)
        val newPb = pb.copy(
            videoUrl = media.videoUrl,
            headers = media.headers,
            title = media.title ?: pb.title,
            durationSec = media.durationSec ?: pb.durationSec,
            source = media.source ?: pb.source,
            track = track,
        )
        pendingSelfPlayForUrl = if (pb.isPlaying) media.videoUrl else null
        syncGraceUntilMs = System.currentTimeMillis() + 2_000L
        mediaErrorRetriedForKey = false
        _ui.update { it.copy(videoExpanded = expanded, playback = newPb) }
        wsClient.sendSyncAction("change_media", mediaPayload = media)
        if (pb.isPlaying) {
            wsClient.sendSyncAction("play", currentTimeSec = keepPosSec)
        } else {
            wsClient.sendSyncAction("seek", currentTimeSec = keepPosSec)
        }
        handlePlaybackChanged(newPb, forceReload = true, enrichedSeed = track)
    }

    fun toggleControlMode() {
        ensureEveryoneCanControl()
    }

    private fun ensureEveryoneCanControl() {
        val cur = _ui.value
        if (!cur.isHost) return
        if (cur.controlMode != TogetherControlMode.EVERYONE) {
            _ui.update { it.copy(controlMode = TogetherControlMode.EVERYONE) }
        }
        if (cur.isJoined) {
            wsClient.sendControlMode(TogetherControlMode.EVERYONE)
        }
    }

    fun pickTrack(track: Track) {
        startTrack(
            track = track,
            queue = emptyList(),
            queueIndex = -1,
            queueTitle = "",
            videoMode = _ui.value.videoExpanded,
        )
    }

    /** 任一成员从歌单/收藏夹一键连播：写入本地队列，并同步第一首给全房间 */
    fun playQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        queueTitle: String = "",
        videoMode: Boolean = false,
    ) {
        val playable = tracks.filter { it.bvid.isNotBlank() || !it.streamUrl.isNullOrBlank() }
        if (playable.isEmpty()) {
            _ui.update { it.copy(errorBanner = "该歌单暂无 B 站可点播曲目") }
            return
        }
        if (!_ui.value.isJoined) return
        val safeIndex = startIndex.coerceIn(0, playable.lastIndex)
        startTrack(
            track = playable[safeIndex],
            queue = playable,
            queueIndex = safeIndex,
            queueTitle = queueTitle,
            videoMode = videoMode,
        )
    }

    fun skipToNext() {
        val cur = _ui.value
        if (!cur.isJoined) return
        if (cur.roomQueue.isEmpty() || !cur.hasNextInQueue) return
        val nextIndex = cur.roomQueueIndex + 1
        val next = cur.roomQueue.getOrNull(nextIndex) ?: return
        startTrack(
            track = next,
            queue = cur.roomQueue,
            queueIndex = nextIndex,
            queueTitle = cur.roomQueueTitle,
            videoMode = cur.videoExpanded,
        )
    }

    fun skipToPrevious() {
        val cur = _ui.value
        if (!cur.isJoined) return
        if (cur.roomQueue.isEmpty() || !cur.hasPreviousInQueue) return
        val prevIndex = cur.roomQueueIndex - 1
        val prev = cur.roomQueue.getOrNull(prevIndex) ?: return
        startTrack(
            track = prev,
            queue = cur.roomQueue,
            queueIndex = prevIndex,
            queueTitle = cur.roomQueueTitle,
            videoMode = cur.videoExpanded,
        )
    }

    /** 从本地房间队列移除一首未在播放的曲目。 */
    fun removeRoomQueueItem(index: Int) {
        val cur = _ui.value
        if (!cur.isJoined || index !in cur.roomQueue.indices || index == cur.roomQueueIndex) return
        val updated = cur.roomQueue.toMutableList().also { it.removeAt(index) }
        val newIndex = if (cur.roomQueueIndex >= 0 && index < cur.roomQueueIndex) {
            cur.roomQueueIndex - 1
        } else {
            cur.roomQueueIndex
        }
        _ui.update {
            it.copy(
                roomQueue = updated,
                roomQueueIndex = if (updated.isEmpty()) -1 else newIndex,
                roomQueueTitle = if (updated.isEmpty()) "" else it.roomQueueTitle,
            )
        }
    }

    /** 清空本地房间连播队列，不影响当前正在播放的曲目。 */
    fun clearRoomQueue() {
        val cur = _ui.value
        if (!cur.isJoined) return
        _ui.update {
            it.copy(
                roomQueue = emptyList(),
                roomQueueIndex = -1,
                roomQueueTitle = "",
            )
        }
    }

    private fun startTrack(
        track: Track,
        queue: List<Track>,
        queueIndex: Int,
        queueTitle: String,
        videoMode: Boolean,
    ) {
        val cur = _ui.value
        if (!cur.isJoined) return
        if (track.bvid.isBlank() && track.streamUrl.isNullOrBlank()) {
            _ui.update { it.copy(errorBanner = "该曲目缺少 B 站稿件信息") }
            return
        }

        val media = TogetherMediaCodec.encodeTrack(track, videoMode = videoMode)
        val serverNow = System.currentTimeMillis() + cur.serverClockOffsetMs
        val newPb = TogetherPlaybackInfo(
            videoUrl = media.videoUrl,
            headers = media.headers,
            title = media.title,
            isPlaying = true,
            anchorTimeSec = 0.0,
            anchorServerTimeMs = serverNow,
            playbackRate = 1.0f,
            durationSec = media.durationSec,
            source = media.source,
            bvid = track.bvid,
            cid = track.cid,
            track = track,
        )
        pendingSelfPlayForUrl = media.videoUrl
        syncGraceUntilMs = System.currentTimeMillis() + 2_000L
        mediaErrorRetriedForKey = false
        _ui.update {
            it.copy(
                playback = newPb,
                errorBanner = null,
                localIsLoading = true,
                roomQueue = queue,
                roomQueueIndex = queueIndex,
                roomQueueTitle = queueTitle,
                videoExpanded = videoMode,
            )
        }
        wsClient.sendSyncAction("change_media", mediaPayload = media)
        wsClient.sendSyncAction("play", currentTimeSec = 0.0)
        handlePlaybackChanged(newPb, forceReload = true, enrichedSeed = track)
    }

    fun togglePlayPause() {
        val cur = _ui.value
        if (!cur.canControl) {
            _ui.update { it.copy(errorBanner = "当前仅房主可控制播放") }
            return
        }
        if (cur.playback.videoUrl.isNullOrBlank()) return
        val wantPlay = !cur.playback.isPlaying
        val posSec = playerEngine.currentPositionMs() / 1000.0
        val serverNow = System.currentTimeMillis() + cur.serverClockOffsetMs
        val updated = cur.playback.copy(
            isPlaying = wantPlay,
            anchorTimeSec = posSec,
            anchorServerTimeMs = serverNow,
        )
        _ui.update { it.copy(playback = updated) }
        wsClient.sendSyncAction(if (wantPlay) "play" else "pause", currentTimeSec = posSec)
        applyAnchorImmediate(updated)
    }

    fun setPlaybackRate(rate: Float) {
        val cur = _ui.value
        if (!cur.canControl) {
            _ui.update { it.copy(errorBanner = "当前仅房主可调整倍速") }
            return
        }
        if (cur.playback.videoUrl.isNullOrBlank()) return
        val clamped = rate.coerceIn(0.5f, 2.0f)
        val serverNow = System.currentTimeMillis() + cur.serverClockOffsetMs
        val posSec = playerEngine.currentPositionMs() / 1000.0
        val updated = cur.playback.copy(
            playbackRate = clamped,
            anchorTimeSec = posSec,
            anchorServerTimeMs = serverNow,
        )
        rateCorrectionActive = false
        syncGraceUntilMs = System.currentTimeMillis() + 800L
        _ui.update { it.copy(playback = updated) }
        withRemoteSyncGuard {
            playerEngine.setPlaybackSpeed(clamped)
        }
        wsClient.sendSyncAction("rate", playbackRate = clamped)
    }

    fun seekToMs(targetMs: Long) {
        val cur = _ui.value
        if (!cur.canControl) {
            _ui.update { it.copy(errorBanner = "当前仅房主可调整进度") }
            return
        }
        if (cur.playback.videoUrl.isNullOrBlank()) return
        val safeMs = targetMs.coerceAtLeast(0L)
        val sec = safeMs / 1000.0
        val serverNow = System.currentTimeMillis() + cur.serverClockOffsetMs
        val updated = cur.playback.copy(
            anchorTimeSec = sec,
            anchorServerTimeMs = serverNow,
        )
        syncGraceUntilMs = System.currentTimeMillis() + 800L
        _ui.update { it.copy(playback = updated, localPositionMs = safeMs) }
        withRemoteSyncGuard {
            playerEngine.dispatch(PlayerCommand.Seek(safeMs))
        }
        wsClient.sendSyncAction("seek", currentTimeSec = sec)
    }

    fun sendChat(content: String, sendAsDanmaku: Boolean) {
        val clean = content.trim()
        if (clean.isEmpty() || !_ui.value.isJoined) return
        val videoTsSec = playerEngine.currentPositionMs() / 1000.0
        wsClient.sendChatMessage(
            content = clean.take(200),
            sendAsDanmaku = sendAsDanmaku,
            videoTimestampSec = videoTsSec,
        )
    }

    fun onHostLifecycle(inBackground: Boolean) {
        voiceEngine?.ensureSystemMicNotMuted()
        if (!_ui.value.isJoined) return
        wsClient.sendVoiceState(
            isMuted = !_ui.value.micEnabled,
            isSpeaking = false,
            isAway = inBackground,
        )
        if (!inBackground) {
            wsClient.reconnectNow()
        }
    }

    fun ensureSystemMicSafe() {
        voiceEngine?.ensureSystemMicNotMuted()
        if (!_ui.value.isJoined) {
            voiceEngine?.restoreSystemAudioMode()
        }
    }

    private fun handlePlaybackChanged(
        playback: TogetherPlaybackInfo,
        forceReload: Boolean,
        enrichedSeed: Track? = null,
        bypassCache: Boolean = false,
    ) {
        val rawUrl = playback.videoUrl?.takeIf { it.isNotBlank() } ?: return
        val videoExpanded = _ui.value.videoExpanded
        val key = "$rawUrl#video=$videoExpanded"
        if (!forceReload && key == lastLoadedMediaKey) {
            applyAnchorImmediate(playback)
            return
        }
        lastLoadedMediaKey = key
        mediaErrorRetriedForKey = false
        val gen = ++mediaLoadGeneration

        resolveMediaJob?.cancel()
        bufferTimeoutJob?.cancel()
        resolveMediaJob = scope.launch {
            _ui.update { it.copy(localIsLoading = true, errorBanner = null) }
            if (_ui.value.members.size > 1) {
                setLocalBuffering(true)
                bufferTimeoutJob = scope.launch {
                    delay(10_000L)
                    if (gen == mediaLoadGeneration) {
                        setLocalBuffering(false)
                    }
                }
            }
            val baseTrack = enrichedSeed
                ?: playback.track
                ?: TogetherMediaCodec.decodeTrack(playback)
                ?: run {
                    bufferTimeoutJob?.cancel()
                    setLocalBuffering(false)
                    _ui.update { it.copy(localIsLoading = false) }
                    return@launch
                }

            val resolvedTrack = runCatching {
                resolveTrackWithMeta(baseTrack, videoExpanded, bypassCache = bypassCache)
            }.getOrElse { err ->
                Log.w(TAG, "Resolve room media failed: ${err.message}")
                bufferTimeoutJob?.cancel()
                setLocalBuffering(false)
                _ui.update {
                    it.copy(
                        localIsLoading = false,
                        errorBanner = "取流失败：${err.message ?: "请检查 B 站登录或网络"}",
                    )
                }
                return@launch
            }

            if (gen != mediaLoadGeneration || !_ui.value.isJoined) return@launch

            val serverNow = System.currentTimeMillis() + _ui.value.serverClockOffsetMs
            val latestPb = _ui.value.playback.copy(track = resolvedTrack)
            val startPosMs = latestPb.expectedPositionMs(serverNow)
                .let { target ->
                    val dur = resolvedTrack.durationMs
                    if (dur > 0L) target.coerceIn(0L, (dur - 500L).coerceAtLeast(0L)) else target
                }

            _ui.update {
                it.copy(
                    playback = latestPb,
                    localDurationMs = resolvedTrack.durationMs,
                    localIsLoading = false,
                )
            }

            ensurePlaybackService()
            val shouldPlay = latestPb.isPlaying && _ui.value.bufferingMembers.isEmpty()
            syncGraceUntilMs = System.currentTimeMillis() + 1_200L
            rateCorrectionActive = false
            withRemoteSyncGuard {
                applyEffectiveMediaVolume()
                playerEngine.setPlaybackSpeed(latestPb.playbackRate)
                playerEngine.prepareTrack(resolvedTrack, asVideo = videoExpanded)
                playerEngine.dispatch(
                    PlayerCommand.PlayTrack(
                        track = resolvedTrack,
                        queue = listOf(resolvedTrack),
                        startPositionMs = startPosMs,
                        playWhenReady = shouldPlay,
                    ),
                )
            }
        }
    }

    private fun onLocalPlaybackError(error: PlaybackException) {
        val cur = _ui.value
        if (!cur.isJoined || cur.playback.videoUrl.isNullOrBlank()) return
        if (mediaErrorRetriedForKey) {
            setLocalBuffering(false)
            _ui.update { it.copy(errorBanner = "播放失败：${error.errorCodeName}，请尝试切换听歌/看视频或换一首") }
            return
        }
        mediaErrorRetriedForKey = true
        val track = cur.playback.track ?: TogetherMediaCodec.decodeTrack(cur.playback) ?: return
        val cacheKey = cacheKeyFor(track, cur.videoExpanded)
        synchronized(resolvedTrackCache) { resolvedTrackCache.remove(cacheKey) }
        Log.w(TAG, "Room playback error (${error.errorCodeName}), retrying stream resolution")
        handlePlaybackChanged(cur.playback, forceReload = true, enrichedSeed = track, bypassCache = true)
    }

    private fun cacheKeyFor(track: Track, videoMode: Boolean): String =
        "${track.bvid}:${track.cid}:$videoMode:${qualityQnProvider()}"

    private suspend fun resolveTrackWithMeta(
        seed: Track,
        videoMode: Boolean,
        bypassCache: Boolean = false,
    ): Track =
        withContext(Dispatchers.IO) {
            if (seed.bvid.isBlank() && !seed.streamUrl.isNullOrBlank()) {
                return@withContext seed
            }
            val cacheKey = cacheKeyFor(seed, videoMode)
            if (!bypassCache && seed.bvid.isNotBlank()) {
                val now = System.currentTimeMillis()
                synchronized(resolvedTrackCache) {
                    val hit = resolvedTrackCache[cacheKey]
                    if (hit != null && now - hit.first < STREAM_CACHE_TTL_MS && !hit.second.streamUrl.isNullOrBlank()) {
                        return@withContext hit.second
                    }
                    resolvedTrackCache.remove(cacheKey)
                }
            }

            var enriched = metaCache[seed.bvid]?.let { cached ->
                seed.copy(
                    title = if (seed.title.isBlank() || seed.title == seed.bvid) cached.title else seed.title,
                    artist = if (seed.artist == "Bilibili" || seed.artist.isBlank()) cached.artist else seed.artist,
                    coverUrl = seed.coverUrl ?: cached.coverUrl,
                    durationMs = if (seed.durationMs <= 0L) cached.durationMs else seed.durationMs,
                    aid = seed.aid.ifBlank { cached.aid },
                    cid = seed.cid.ifBlank { cached.cid },
                    ownerMid = seed.ownerMid.ifBlank { cached.ownerMid },
                )
            } ?: seed

            if (enriched.bvid.isNotBlank() &&
                (enriched.coverUrl.isNullOrBlank() || enriched.cid.isBlank() || enriched.artist == "Bilibili")
            ) {
                val parts = runCatching { biliApi.listArchiveParts(enriched.bvid) }.getOrDefault(emptyList())
                val matched = if (enriched.cid.isNotBlank()) {
                    parts.firstOrNull { it.cid == enriched.cid } ?: parts.firstOrNull()
                } else {
                    parts.firstOrNull()
                }
                if (matched != null) {
                    metaCache[enriched.bvid] = matched
                    enriched = matched.copy(
                        title = if (enriched.title.isBlank() || enriched.title == enriched.bvid) matched.title else enriched.title,
                    )
                }
            }

            val resolved = biliApi.resolvePlayUrl(
                track = enriched,
                preferredQn = qualityQnProvider(),
                videoMode = videoMode,
            )
            if (resolved.bvid.isNotBlank() && !resolved.streamUrl.isNullOrBlank()) {
                val key = cacheKeyFor(resolved, videoMode)
                synchronized(resolvedTrackCache) {
                    resolvedTrackCache.remove(key)
                    resolvedTrackCache[key] = System.currentTimeMillis() to resolved
                    while (resolvedTrackCache.size > STREAM_CACHE_CAPACITY) {
                        val oldestKey = resolvedTrackCache.keys.iterator().next()
                        resolvedTrackCache.remove(oldestKey)
                    }
                }
            }
            resolved
        }

    private fun applyAnchorImmediate(pb: TogetherPlaybackInfo) {
        if (pb.videoUrl.isNullOrBlank()) return
        val serverNow = System.currentTimeMillis() + _ui.value.serverClockOffsetMs
        val expectedMs = pb.expectedPositionMs(serverNow)
        val curPos = playerEngine.currentPositionMs()
        val diff = abs(curPos - expectedMs)

        rateCorrectionActive = false
        withRemoteSyncGuard {
            if (diff > 1_000L) {
                playerEngine.dispatch(PlayerCommand.Seek(expectedMs))
            }
            playerEngine.setPlaybackSpeed(pb.playbackRate)
            if (pb.isPlaying && !playerEngine.isPlayerPlaying()) {
                playerEngine.dispatch(PlayerCommand.Play)
            } else if (!pb.isPlaying && playerEngine.isPlayerPlaying()) {
                playerEngine.dispatch(PlayerCommand.Pause)
            }
        }
    }

    private fun setLocalBuffering(buffering: Boolean) {
        val cur = _ui.value
        if (!cur.isJoined) {
            localBufferingReported = false
            return
        }
        val effective = buffering && cur.members.size > 1
        if (effective != localBufferingReported) {
            localBufferingReported = effective
            wsClient.sendBufferState(effective)
        }
    }

    private fun updateVoiceDucking(members: List<TogetherMember>, selfId: String) {
        val someoneSpeaking = members.any { it.userId != selfId && it.isSpeaking && !it.isMuted }
        if (someoneSpeaking) {
            duckRestoreJob?.cancel()
            duckRestoreJob = null
            if (!isDucked) {
                isDucked = true
                applyEffectiveMediaVolume()
            }
        } else if (isDucked && duckRestoreJob?.isActive != true) {
            duckRestoreJob = scope.launch {
                delay(1_000L)
                isDucked = false
                applyEffectiveMediaVolume()
            }
        }
    }

    private fun applyEffectiveMediaVolume() {
        val base = _ui.value.mediaVolume
        val factor = if (isDucked) 0.35f else 1.0f
        playerEngine.setVolume((base * factor).coerceIn(0f, 1f))
    }

    private fun startSyncLoop() {
        syncLoopJob?.cancel()
        syncLoopJob = scope.launch {
            while (isActive && _ui.value.isJoined) {
                delay(500L)
                val cur = _ui.value
                val posMs = playerEngine.currentPositionMs()
                val durMs = playerEngine.currentDurationMs().takeIf { it > 0L }
                    ?: cur.playback.track?.durationMs
                    ?: ((cur.playback.durationSec ?: 0.0) * 1000.0).toLong()
                val playing = playerEngine.isPlayerPlaying()
                val pbState = playerEngine.currentPlaybackState()
                val buffering = playerEngine.isPlayerBuffering() && !cur.playback.videoUrl.isNullOrBlank()

                if (!cur.localIsLoading) {
                    if (pbState == Player.STATE_READY && !buffering) {
                        bufferTimeoutJob?.cancel()
                        setLocalBuffering(false)
                    } else if (buffering) {
                        setLocalBuffering(true)
                    }
                }

                _ui.update {
                    it.copy(
                        localPositionMs = posMs,
                        localDurationMs = durMs,
                        localIsPlaying = playing,
                    )
                }

                if (cur.localIsLoading || cur.playback.videoUrl.isNullOrBlank() || applyingRemoteSync) {
                    continue
                }
                if (cur.bufferingMembers.isNotEmpty()) {
                    continue
                }

                val serverNow = System.currentTimeMillis() + cur.serverClockOffsetMs
                val expectedMs = cur.playback.expectedPositionMs(serverNow)
                val boundedExpected = if (durMs > 1_000L) {
                    expectedMs.coerceIn(0L, durMs)
                } else {
                    expectedMs
                }

                if (cur.playback.isPlaying) {
                    // 曲终：房主端自动切到本地队列下一首，并通过房间同步发给所有人
                    if (durMs > 1_000L && boundedExpected >= durMs - 400L) {
                        if (playing && posMs >= durMs - 300L) {
                            withRemoteSyncGuard { playerEngine.dispatch(PlayerCommand.Pause) }
                            if (cur.canControl && cur.hasNextInQueue) {
                                val nextIndex = cur.roomQueueIndex + 1
                                val next = cur.roomQueue.getOrNull(nextIndex)
                                if (next != null) {
                                    startTrack(
                                        track = next,
                                        queue = cur.roomQueue,
                                        queueIndex = nextIndex,
                                        queueTitle = cur.roomQueueTitle,
                                        videoMode = cur.videoExpanded,
                                    )
                                }
                            }
                        }
                        continue
                    }
                    if (!playing && !buffering && pbState == Player.STATE_READY) {
                        withRemoteSyncGuard { playerEngine.dispatch(PlayerCommand.Play) }
                    }
                } else if (playing) {
                    withRemoteSyncGuard { playerEngine.dispatch(PlayerCommand.Pause) }
                }

                evaluateAndApplyDrift(cur, posMs = posMs, expectedOverrideMs = boundedExpected)
            }
        }
    }

    private fun evaluateAndApplyDrift(
        cur: TogetherUiState,
        posMs: Long = playerEngine.currentPositionMs(),
        expectedOverrideMs: Long? = null,
    ) {
        if (cur.localIsLoading || cur.playback.videoUrl.isNullOrBlank() || applyingRemoteSync) return
        if (cur.bufferingMembers.isNotEmpty()) return

        val durMs = cur.localDurationMs
        val serverNow = System.currentTimeMillis() + cur.serverClockOffsetMs
        val rawExpected = expectedOverrideMs ?: cur.playback.expectedPositionMs(serverNow)
        val expectedMs = if (durMs > 1_000L) rawExpected.coerceIn(0L, durMs) else rawExpected
        val nowMs = System.currentTimeMillis()

        val decision = TogetherSyncDrift.evaluate(
            localPosMs = posMs,
            expectedMs = expectedMs,
            isPlaying = cur.playback.isPlaying,
            baseRate = cur.playback.playbackRate,
            rateCorrectionActive = rateCorrectionActive,
            inGraceWindow = nowMs < syncGraceUntilMs,
            canSeekNow = nowMs - lastCorrectiveSeekAtMs >= 2_500L,
        )

        when (decision) {
            TogetherSyncDrift.Decision.None -> Unit
            is TogetherSyncDrift.Decision.Seek -> {
                lastCorrectiveSeekAtMs = nowMs
                rateCorrectionActive = false
                withRemoteSyncGuard {
                    playerEngine.setPlaybackSpeed(cur.playback.playbackRate)
                    playerEngine.dispatch(PlayerCommand.Seek(decision.targetMs))
                }
            }
            is TogetherSyncDrift.Decision.NudgeRate -> {
                rateCorrectionActive = true
                withRemoteSyncGuard {
                    playerEngine.setPlaybackSpeed(decision.rate)
                }
            }
            is TogetherSyncDrift.Decision.RestoreRate -> {
                rateCorrectionActive = false
                withRemoteSyncGuard {
                    playerEngine.setPlaybackSpeed(decision.baseRate)
                }
            }
        }
    }

    private inline fun withRemoteSyncGuard(block: () -> Unit) {
        applyingRemoteSync = true
        try {
            block()
        } finally {
            applyingRemoteSync = false
        }
    }

    private fun appendSystemMessage(text: String) {
        val msg = TogetherChatMessage(
            id = "sys_${UUID.randomUUID()}",
            userId = "system",
            nickname = "系统",
            content = text,
            isSystem = true,
            timestamp = System.currentTimeMillis(),
        )
        _ui.update { cur ->
            cur.copy(chatMessages = (cur.chatMessages + msg).takeLast(120))
        }
    }

    companion object {
        private const val TAG = "TogetherRoomManager"
        private const val STREAM_CACHE_TTL_MS = 15 * 60 * 1000L
        private const val STREAM_CACHE_CAPACITY = 24
        private val ROOM_ID_REGEX = Regex("^[A-Za-z0-9_-]{3,32}$")

        internal fun mergeHeartbeatMembers(
            current: List<TogetherMember>,
            incoming: List<TogetherMember>,
            hostId: String,
        ): List<TogetherMember> {
            val prevById = current.associateBy { it.userId }
            return incoming.map { m ->
                val prev = prevById[m.userId]
                m.copy(
                    isHost = m.isHost || (hostId.isNotBlank() && m.userId == hostId) || (prev?.isHost == true && hostId.isBlank()),
                    isAway = m.isAway || (prev?.isAway == true),
                    joinedAt = if (m.joinedAt > 0L) m.joinedAt else (prev?.joinedAt ?: 0L),
                )
            }
        }
    }
}

internal object TogetherSyncDrift {
    sealed interface Decision {
        data object None : Decision
        data class Seek(val targetMs: Long) : Decision
        data class NudgeRate(val rate: Float) : Decision
        data class RestoreRate(val baseRate: Float) : Decision
    }

    fun evaluate(
        localPosMs: Long,
        expectedMs: Long,
        isPlaying: Boolean,
        baseRate: Float,
        rateCorrectionActive: Boolean,
        inGraceWindow: Boolean,
        canSeekNow: Boolean,
    ): Decision {
        if (inGraceWindow) return Decision.None
        val drift = localPosMs - expectedMs
        val absDrift = abs(drift)

        if (isPlaying) {
            if (absDrift > 2_000L && canSeekNow) {
                return Decision.Seek(expectedMs)
            }
            if (absDrift > 450L) {
                val factor = if (drift < 0L) 1.05f else 0.95f
                val nudge = (baseRate * factor).coerceIn(0.25f, 4.0f)
                return Decision.NudgeRate(nudge)
            }
            if (rateCorrectionActive && absDrift <= 180L) {
                return Decision.RestoreRate(baseRate)
            }
            return Decision.None
        }

        if (absDrift > 1_200L && canSeekNow) {
            return Decision.Seek(expectedMs)
        }
        return Decision.None
    }
}
