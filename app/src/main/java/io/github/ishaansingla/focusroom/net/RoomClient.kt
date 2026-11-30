package io.github.ishaansingla.focusroom.net

import io.github.ishaansingla.focusroom.domain.roomSocketUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

enum class ConnectionStatus { IDLE, CONNECTING, CONNECTED, RECONNECTING, FAILED }

/** Moments worth a pop-up: someone joined, finished, cheered... */
sealed interface RoomEvent {
    data class Joined(val name: String) : RoomEvent
    data class Left(val name: String) : RoomEvent
    data class Done(val name: String) : RoomEvent
    data class Started(val name: String) : RoomEvent
    data class TimerChanged(val name: String) : RoomEvent
    data class Cheer(val fromName: String, val toName: String, val toMe: Boolean, val emoji: String) : RoomEvent
    data class CallStarted(val name: String) : RoomEvent
    data class CallDeclined(val name: String) : RoomEvent
    data class CallEnded(val name: String) : RoomEvent
    data class CallMissed(val name: String) : RoomEvent
}

data class RoomState(
    val status: ConnectionStatus = ConnectionStatus.IDLE,
    val room: RoomDto? = null,
    val you: String? = null,
    /** serverTime ≈ localTime + offset. Phones' clocks are often a few seconds off. */
    val clockOffsetMs: Long = 0,
    /** Set when the server refused us for good (bad code, room full...). */
    val error: String? = null,
    val attempt: Int = 0,
)

/**
 * One live room connection with automatic reconnects.
 *
 * OkHttp calls the listener on its own threads; all state goes through a
 * [MutableStateFlow], and a generation counter makes callbacks from an old,
 * replaced socket harmless.
 */
class RoomClient(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(RoomState())
    val state: StateFlow<RoomState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<RoomEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<RoomEvent> = _events.asSharedFlow()

    private val _callTokens = MutableSharedFlow<ServerMessage.CallToken>(extraBufferCapacity = 4)
    /** Passes into a LiveKit call, sent after we start or answer one. */
    val callTokens: SharedFlow<ServerMessage.CallToken> = _callTokens.asSharedFlow()

    private val lock = Any()
    private var socket: WebSocket? = null
    private var generation = 0
    private var target: Pair<String, String>? = null // server URL, room code
    private var hello: Hello? = null
    private var status: String = "focusing"
    private var retryJob: Job? = null
    private var pingJob: Job? = null

    fun connect(serverUrl: String, code: String, hello: Hello) {
        synchronized(lock) {
            target = serverUrl to code
            this.hello = hello
            status = "focusing"
        }
        _state.value = RoomState(status = ConnectionStatus.CONNECTING)
        open()
    }

    fun updateGoal(goal: String, estimateMin: Int?) {
        synchronized(lock) { hello = hello?.copy(goal = goal, estimateMin = estimateMin) }
        send(ClientMessages.update(goal = goal, estimateMin = estimateMin))
    }

    fun setStatus(value: String) {
        synchronized(lock) { status = value }
        send(ClientMessages.update(status = value))
    }

    fun cheer(participantId: String, emoji: String) = send(ClientMessages.cheer(participantId, emoji))

    fun note(text: String) = send(ClientMessages.note(text))

    fun startTogether() = send(ClientMessages.start)

    fun setTimer(focusMin: Int, breakMin: Int) = send(ClientMessages.timer(focusMin, breakMin))

    fun startCall(video: Boolean) = send(ClientMessages.callStart(video))
    fun joinCall() = send(ClientMessages.callJoin)
    fun declineCall() = send(ClientMessages.callDecline)
    fun leaveCall() = send(ClientMessages.callLeave)

    /** Tell the room we're leaving on purpose, then close. */
    fun leave() {
        send(ClientMessages.leave)
        close()
    }

    fun close() {
        val old = synchronized(lock) {
            generation++
            target = null
            retryJob?.cancel()
            pingJob?.cancel()
            socket.also { socket = null }
        }
        old?.close(1000, "bye")
        _state.value = RoomState()
    }

    /** Reconnect right away (e.g. the network came back or the app returned to the front). */
    fun reconnectNow() {
        if (_state.value.status == ConnectionStatus.RECONNECTING) {
            retryJob?.cancel()
            open()
        }
    }

    private fun send(text: String): Boolean = synchronized(lock) { socket }?.send(text) ?: false

    private fun open() {
        val (url, myGeneration) = synchronized(lock) {
            val (server, code) = target ?: return
            socket?.cancel()
            generation++
            roomSocketUrl(server, code) to generation
        }
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: IllegalArgumentException) {
            fail("That server address doesn't look right.")
            return
        }
        val ws = http.newWebSocket(request, Listener(myGeneration))
        synchronized(lock) {
            if (generation == myGeneration) socket = ws else ws.cancel()
        }
    }

    private fun current(gen: Int) = synchronized(lock) { gen == generation && target != null }

    private fun fail(message: String) {
        synchronized(lock) {
            target = null
            retryJob?.cancel()
            pingJob?.cancel()
        }
        _state.update { it.copy(status = ConnectionStatus.FAILED, error = message) }
    }

    private fun scheduleReconnect() {
        val attempt = _state.value.attempt + 1
        _state.update { it.copy(status = ConnectionStatus.RECONNECTING, attempt = attempt) }
        pingJob?.cancel()
        retryJob?.cancel()
        retryJob = scope.launch {
            // 1, 2, 4, 8, 15, 15... seconds
            delay(minOf(1000L shl minOf(attempt - 1, 4), 15_000L))
            if (isActive) open()
        }
    }

    private fun startPinging(gen: Int) {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive && current(gen)) {
                delay(25_000)
                send(ClientMessages.ping)
            }
        }
    }

    private inner class Listener(private val gen: Int) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!current(gen)) return
            val h = synchronized(lock) { hello } ?: return
            // Only set when reconnecting: we've been in this room before.
            webSocket.send(ClientMessages.hello(h, restore = _state.value.room))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!current(gen)) return
            val now = clock()
            when (val message = parseServerMessage(text)) {
                is ServerMessage.Welcome -> {
                    _state.update {
                        it.copy(
                            status = ConnectionStatus.CONNECTED,
                            room = message.room,
                            you = message.you,
                            clockOffsetMs = message.serverNow - now,
                            error = null,
                            attempt = 0,
                        )
                    }
                    val myStatus = synchronized(lock) { status }
                    if (myStatus != "focusing") webSocket.send(ClientMessages.update(status = myStatus))
                    startPinging(gen)
                }
                is ServerMessage.RoomUpdate -> _state.update {
                    it.copy(room = message.room, clockOffsetMs = message.serverNow - now)
                }
                is ServerMessage.CallToken -> _callTokens.tryEmit(message)
                is ServerMessage.Pong -> _state.update { it.copy(clockOffsetMs = message.serverNow - now) }
                is ServerMessage.Cheer -> {
                    val you = _state.value.you
                    if (message.from != you) {
                        _events.tryEmit(RoomEvent.Cheer(message.fromName, message.toName, message.to == you, message.emoji))
                    }
                }
                is ServerMessage.Event -> {
                    if (message.id != _state.value.you) {
                        when (message.kind) {
                            "joined" -> RoomEvent.Joined(message.name)
                            "left" -> RoomEvent.Left(message.name)
                            "done" -> RoomEvent.Done(message.name)
                            "started" -> RoomEvent.Started(message.name)
                            "timer" -> RoomEvent.TimerChanged(message.name)
                            "call_started" -> RoomEvent.CallStarted(message.name)
                            "call_declined" -> RoomEvent.CallDeclined(message.name)
                            "call_ended" -> RoomEvent.CallEnded(message.name)
                            "call_missed" -> RoomEvent.CallMissed(message.name)
                            else -> null
                        }?.let { _events.tryEmit(it) }
                    }
                }
                is ServerMessage.Error -> when (message.code) {
                    "room_not_found" -> fail("That room doesn't exist any more.")
                    "room_full" -> fail("That room is full.")
                    "replaced" -> fail("You joined this room from another device.")
                    "bad_hello" -> fail("The server didn't accept your name. Try a different one.")
                    else -> Unit // bad_message / unknown_type: our bug, not worth dropping the room over
                }
                ServerMessage.Unknown -> Unit
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!current(gen)) return
            // 4xxx = the server refused us on purpose; onMessage already recorded why.
            if (code in 4000..4999) {
                if (_state.value.status != ConnectionStatus.FAILED) fail("The room closed the connection.")
                return
            }
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!current(gen)) return
            scheduleReconnect()
        }
    }
}
