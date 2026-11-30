package io.github.ishaansingla.focusroom.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ishaansingla.focusroom.FocusRoomApplication
import io.github.ishaansingla.focusroom.data.FocusSessionEntity
import io.github.ishaansingla.focusroom.data.Outcome
import io.github.ishaansingla.focusroom.domain.EstimateSample
import io.github.ishaansingla.focusroom.domain.EstimateStats
import io.github.ishaansingla.focusroom.domain.ROOM_CODE_REGEX
import io.github.ishaansingla.focusroom.domain.cleanRoomCode
import io.github.ishaansingla.focusroom.domain.estimateStats
import io.github.ishaansingla.focusroom.domain.normalizeServerUrl
import io.github.ishaansingla.focusroom.net.ApiException
import io.github.ishaansingla.focusroom.net.RoomState
import io.github.ishaansingla.focusroom.session.ActiveSession
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

const val MAIN_ROOM = "MAIN"

sealed interface Screen {
    data object Name : Screen
    data object Home : Screen
    data class Goal(val roomCode: String) : Screen
    data object Room : Screen
    data object CheckIn : Screen
    data object History : Screen
    data object Settings : Screen
}

fun roomLabel(code: String) = if (code == MAIN_ROOM) "Main room" else "Room $code"

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app as FocusRoomApplication
    private val prefs = graph.prefs
    private val sessions = graph.sessions
    private val dao = graph.database.sessions()

    var screen by mutableStateOf<Screen>(Screen.Home)
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var mainRoomPeople by mutableStateOf<Int?>(null)
        private set

    val name: StateFlow<String> = prefs.name.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val serverUrl: StateFlow<String> = prefs.serverUrl.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val active: StateFlow<ActiveSession?> = sessions.active
    val room: StateFlow<RoomState> = sessions.client.state

    val history: StateFlow<List<FocusSessionEntity>> =
        dao.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Your time-guessing pattern, from sessions you finished. */
    val stats: StateFlow<EstimateStats?> = dao.observeAll()
        .map { all ->
            estimateStats(all.filter { it.outcome == Outcome.DONE }.map { EstimateSample(it.estimateMin, it.actualMin) })
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            screen = when {
                prefs.name.first().isBlank() -> Screen.Name
                sessions.active.value != null -> Screen.Room
                else -> Screen.Home
            }
            ready = true
            refreshMainRoom()
        }
    }

    fun go(to: Screen) {
        message = null
        screen = to
        if (to == Screen.Home) refreshMainRoom()
    }

    fun back() = when (screen) {
        Screen.Name, Screen.Home -> false
        Screen.CheckIn -> { screen = Screen.Room; true }
        else -> { go(Screen.Home); true }
    }

    fun dismissMessage() { message = null }

    fun saveName(value: String) {
        val clean = value.trim().replace(Regex("\\s+"), " ").take(24)
        if (clean.isEmpty()) {
            message = "Type a name so people know who's here."
            return
        }
        viewModelScope.launch {
            prefs.setName(clean)
            if (screen == Screen.Name) go(Screen.Home) else message = "Saved."
        }
    }

    fun saveServer(raw: String) {
        val url = normalizeServerUrl(raw)
        if (url == null) {
            message = "That doesn't look like a server address."
            return
        }
        viewModelScope.launch {
            prefs.setServerUrl(url)
            testServer(url)
        }
    }

    fun resetServer() = viewModelScope.launch {
        prefs.setServerUrl(null)
        message = "Back to the default server."
    }

    fun testServer(url: String = serverUrl.value) = launchBusy {
        graph.api.health(url)
        message = "Connected to $url ✓"
    }

    fun refreshMainRoom() = viewModelScope.launch {
        mainRoomPeople = try {
            graph.api.roomPeople(serverUrl.value.ifEmpty { prefs.serverUrl.first() }, MAIN_ROOM)
        } catch (e: ApiException) {
            null
        }
    }

    fun createRoom(focusMin: Int, breakMin: Int) = launchBusy {
        val code = graph.api.createRoom(serverUrl.value, focusMin, breakMin)
        go(Screen.Goal(code))
    }

    fun joinCode(raw: String) {
        val code = cleanRoomCode(raw)
        if (!ROOM_CODE_REGEX.matches(code)) {
            message = "Room codes are 6 letters and numbers."
            return
        }
        launchBusy {
            if (graph.api.roomPeople(serverUrl.value, code) == null) {
                message = "No room with code $code. Check it with your friend."
            } else {
                go(Screen.Goal(code))
            }
        }
    }

    fun start(roomCode: String, goal: String, estimateMin: Int) {
        val cleanGoal = goal.trim().replace(Regex("\\s+"), " ").take(80)
        if (cleanGoal.isEmpty()) {
            message = "Write one thing you'll work on. Small is fine."
            return
        }
        if (sessions.active.value != null) {
            go(Screen.Room)
            return
        }
        viewModelScope.launch {
            sessions.start(serverUrl.value, roomCode, cleanGoal, estimateMin)
            go(Screen.Room)
        }
    }

    fun cheer(participantId: String, emoji: String) = sessions.client.cheer(participantId, emoji)

    /** Posts to the room feed. Returns false if there's nothing to post. */
    fun postNote(text: String): Boolean {
        val clean = text.trim().replace(Regex("\\s+"), " ").take(120)
        if (clean.isEmpty()) return false
        sessions.client.note(clean)
        return true
    }

    fun startTogether() = sessions.client.startTogether()

    fun setTimer(focusMin: Int, breakMin: Int) = sessions.client.setTimer(focusMin, breakMin)

    val roomEvents = sessions.client.events

    val calls = graph.calls

    fun showCallError(text: String) {
        message = text
    }

    val myName: String get() = name.value

    fun retryConnection() = sessions.client.reconnectNow()

    /** "I'm done": tell the room, then ask how it went. */
    fun finishedTask() {
        sessions.markDone()
        go(Screen.CheckIn)
    }

    /** Leaving before finishing still gets a check-in (it still teaches you something). */
    fun leaveRoom() = go(Screen.CheckIn)

    fun elapsedMinutes() = sessions.elapsedMinutes()

    fun saveCheckIn(outcome: Outcome, actualMin: Int) = viewModelScope.launch {
        sessions.finish(outcome, actualMin)
        go(Screen.History)
    }

    fun discardSession() {
        sessions.abandon()
        go(Screen.Home)
    }

    fun deleteHistory(id: Long) = viewModelScope.launch { dao.delete(id) }

    private fun launchBusy(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: ApiException) {
                message = e.message
            } finally {
                busy = false
            }
        }
    }
}
