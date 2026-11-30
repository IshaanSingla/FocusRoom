package io.github.ishaansingla.focusroom.call

import android.content.Context
import com.twilio.audioswitch.AudioDevice
import io.github.ishaansingla.focusroom.domain.roomPhase
import io.github.ishaansingla.focusroom.net.RoomClient
import io.github.ishaansingla.focusroom.net.RoomState
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.room.Room
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the phone is doing call-wise. */
enum class CallPhase {
    NONE,

    /** Someone in your room is calling. [CallUiState.ring] says whether to actually ring. */
    INCOMING,

    /** You started a call; waiting for someone to pick up. */
    OUTGOING,

    /** You answered; joining the media connection. */
    CONNECTING,
    IN_CALL,
}

data class CallPeer(val identity: String, val name: String, val video: VideoTrack?, val speaking: Boolean)

data class CallUiState(
    val phase: CallPhase = CallPhase.NONE,
    val callId: String? = null,
    val callerName: String = "",
    val video: Boolean = false,
    /** Ring loudly (break time) or just show a quiet "join" banner (focus time). */
    val ring: Boolean = false,
    val micOn: Boolean = true,
    val cameraOn: Boolean = false,
    val speakerOn: Boolean = false,
    val peers: List<CallPeer> = emptyList(),
    val localVideo: VideoTrack? = null,
    /** In a call but looking at the room screen instead of the call screen. */
    val minimized: Boolean = false,
    val connectedAt: Long = 0,
    val error: String? = null,
)

/**
 * Voice/video calls inside a private room.
 *
 * Signalling (who's calling, who answered) goes over our own room WebSocket; the audio and
 * video go through LiveKit, which our server lets you into with a short-lived token.
 * Calls ring only during breaks: during a focus block they show as a quiet banner, because
 * a ringing phone is exactly the distraction FocusRoom exists to prevent.
 */
class CallManager(
    private val context: Context,
    private val client: RoomClient,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(CallUiState())
    val state: StateFlow<CallUiState> = _state.asStateFlow()

    private var room: Room? = null
    private var eventsJob: Job? = null
    /** Calls you declined or that ended for you, so they don't ring again. */
    private val dismissed = mutableSetOf<String>()

    init {
        scope.launch { client.state.collect(::onRoomState) }
        scope.launch {
            client.callTokens.collect { pass ->
                if (_state.value.phase == CallPhase.OUTGOING || _state.value.phase == CallPhase.CONNECTING) {
                    connect(pass.url, pass.token)
                }
            }
        }
    }

    // --- actions --------------------------------------------------------------

    fun startCall(video: Boolean, roomLabel: String) {
        if (_state.value.phase != CallPhase.NONE) return
        _state.value = CallUiState(
            phase = CallPhase.OUTGOING,
            callerName = roomLabel,
            video = video,
            cameraOn = video,
            speakerOn = video,
        )
        client.startCall(video)
    }

    fun accept() {
        val current = _state.value
        if (current.phase != CallPhase.INCOMING) return
        _state.update { it.copy(phase = CallPhase.CONNECTING, cameraOn = it.video, speakerOn = it.video, minimized = false) }
        client.joinCall()
    }

    /** Join a call that's already going on in your room (you missed the ring, or hung up and want back in). */
    fun joinOngoing() {
        val call = client.state.value.room?.call ?: return
        if (_state.value.phase != CallPhase.NONE && _state.value.phase != CallPhase.INCOMING) return
        dismissed -= call.id
        _state.value = CallUiState(
            phase = CallPhase.CONNECTING,
            callId = call.id,
            callerName = call.byName,
            video = call.video,
            cameraOn = call.video,
            speakerOn = call.video,
        )
        client.joinCall()
    }

    fun decline() {
        val current = _state.value
        if (current.phase != CallPhase.INCOMING) return
        current.callId?.let { dismissed += it }
        client.declineCall()
        _state.value = CallUiState()
    }

    fun hangUp() {
        val current = _state.value
        if (current.phase == CallPhase.NONE || current.phase == CallPhase.INCOMING) return
        current.callId?.let { dismissed += it }
        client.leaveCall()
        tearDown()
        _state.value = CallUiState()
    }

    fun setMinimized(value: Boolean) = _state.update { it.copy(minimized = value) }

    fun toggleMic() = scope.launch {
        val on = !_state.value.micOn
        runCatching { room?.localParticipant?.setMicrophoneEnabled(on) }
        _state.update { it.copy(micOn = on) }
    }

    fun toggleCamera() = scope.launch {
        val on = !_state.value.cameraOn
        runCatching { room?.localParticipant?.setCameraEnabled(on) }
        _state.update { it.copy(cameraOn = on) }
        refreshTracks()
    }

    fun flipCamera() {
        val track = room?.localParticipant?.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack
        runCatching { track?.switchCamera() }
    }

    fun toggleSpeaker() {
        val on = !_state.value.speakerOn
        applySpeaker(on)
        _state.update { it.copy(speakerOn = on) }
    }

    /** For video renderers, which must be initialised against the call's media engine. */
    fun currentRoom(): Room? = room

    // --- signalling: watch the room for calls ---------------------------------

    private fun onRoomState(roomState: RoomState) {
        val call = roomState.room?.call
        val me = roomState.you
        val current = _state.value

        if (call == null) {
            // The call ended (or never existed). If we were in it, leave LiveKit too.
            if (current.phase != CallPhase.NONE) {
                val message = when (current.phase) {
                    CallPhase.OUTGOING -> "No answer"
                    CallPhase.IN_CALL, CallPhase.CONNECTING -> "Call ended"
                    else -> null // a call you never answered: the room shows "Missed call"
                }
                tearDown()
                _state.value = CallUiState(error = message)
            }
            return
        }
        if (me == null || call.id in dismissed) return

        when (current.phase) {
            CallPhase.NONE -> if (call.by != me && me !in call.joined && me !in call.declined) {
                val room = roomState.room
                val phase = roomPhase(room, clock() + roomState.clockOffsetMs)
                _state.value = CallUiState(
                    phase = CallPhase.INCOMING,
                    callId = call.id,
                    callerName = call.byName,
                    video = call.video,
                    ring = phase == null || !phase.isFocus, // waiting room or break: ring
                )
            }
            CallPhase.OUTGOING -> {
                if (current.callId == null) _state.update { it.copy(callId = call.id) }
                // Someone else joined: stop "Calling…".
                if (call.joined.any { it != me }) _state.update { it.copy(phase = CallPhase.IN_CALL, connectedAt = clock()) }
            }
            CallPhase.INCOMING -> {
                // Answered on another device, or the caller gave up and started a new call.
                if (call.id != current.callId) _state.value = CallUiState()
            }
            else -> Unit
        }
    }

    // --- media: LiveKit -------------------------------------------------------

    private fun connect(url: String, token: String) {
        tearDown()
        val lk = LiveKit.create(context.applicationContext)
        room = lk
        eventsJob = scope.launch {
            lk.events.events.collect { event ->
                when (event) {
                    is RoomEvent.Disconnected -> if (_state.value.phase == CallPhase.IN_CALL || _state.value.phase == CallPhase.CONNECTING) {
                        // Network gone for good; the room socket will tell us if the call is over.
                        _state.update { it.copy(error = "Call connection lost") }
                    }
                    else -> Unit
                }
                refreshTracks()
            }
        }
        scope.launch {
            try {
                lk.connect(url, token)
                val wantsVideo = _state.value.cameraOn
                lk.localParticipant.setMicrophoneEnabled(_state.value.micOn)
                if (wantsVideo) lk.localParticipant.setCameraEnabled(true)
                applySpeaker(_state.value.speakerOn)
                _state.update {
                    if (it.phase == CallPhase.CONNECTING) it.copy(phase = CallPhase.IN_CALL, connectedAt = clock()) else it
                }
                refreshTracks()
            } catch (e: Exception) {
                client.leaveCall()
                tearDown()
                _state.value = CallUiState(error = "Couldn't join the call. Check your internet and try again.")
            }
        }
    }

    private fun refreshTracks() {
        val lk = room ?: return
        // LiveKit identities are our participant ids, so names come from the room list.
        val names = client.state.value.room?.participants?.associate { it.id to it.name }.orEmpty()
        val peers = lk.remoteParticipants.values.map { p ->
            val identity = p.identity?.value.orEmpty()
            CallPeer(
                identity = identity,
                name = names[identity] ?: p.name?.takeIf { it.isNotBlank() } ?: "Someone",
                video = cameraTrack(p),
                speaking = p.isSpeaking,
            )
        }.sortedBy { it.name }
        _state.update { it.copy(peers = peers, localVideo = cameraTrack(lk.localParticipant)) }
    }

    private fun cameraTrack(p: Participant): VideoTrack? {
        val publication = p.getTrackPublication(Track.Source.CAMERA) ?: return null
        if (publication.muted) return null
        return publication.track as? VideoTrack
    }

    private fun applySpeaker(on: Boolean) {
        val handler = room?.audioSwitchHandler ?: return
        val wanted = handler.availableAudioDevices.firstOrNull {
            if (on) it is AudioDevice.Speakerphone else it !is AudioDevice.Speakerphone
        }
        if (wanted != null) runCatching { handler.selectDevice(wanted) }
    }

    private fun tearDown() {
        eventsJob?.cancel()
        eventsJob = null
        room?.let {
            runCatching { it.disconnect() }
            runCatching { it.release() }
        }
        room = null
    }

    fun clearError() = _state.update { it.copy(error = null) }
}
