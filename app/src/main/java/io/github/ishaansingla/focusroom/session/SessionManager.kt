package io.github.ishaansingla.focusroom.session

import android.content.Context
import androidx.core.content.ContextCompat
import io.github.ishaansingla.focusroom.data.FocusSessionEntity
import io.github.ishaansingla.focusroom.data.Outcome
import io.github.ishaansingla.focusroom.data.Prefs
import io.github.ishaansingla.focusroom.data.SessionDao
import io.github.ishaansingla.focusroom.net.Hello
import io.github.ishaansingla.focusroom.net.RoomClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import android.content.Intent

data class ActiveSession(
    val roomCode: String,
    val goal: String,
    val estimateMin: Int,
    val startedAt: Long,
    val markedDone: Boolean = false,
)

/** The one focus session in progress, if any. Lives as long as the app process. */
class SessionManager(
    private val context: Context,
    private val prefs: Prefs,
    private val sessions: SessionDao,
    val client: RoomClient,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _active = MutableStateFlow<ActiveSession?>(null)
    val active: StateFlow<ActiveSession?> = _active.asStateFlow()

    suspend fun start(server: String, roomCode: String, goal: String, estimateMin: Int) {
        val startedAt = clock()
        val hello = Hello(prefs.deviceId(), prefs.name.first(), goal, estimateMin, startedAt)
        _active.value = ActiveSession(roomCode, goal, estimateMin, startedAt)
        client.connect(server, roomCode, hello)
        ContextCompat.startForegroundService(context, Intent(context, FocusService::class.java))
    }

    fun markDone() {
        _active.update { it?.copy(markedDone = true) }
        client.setStatus("done")
    }

    fun elapsedMinutes(now: Long = clock()): Int {
        val started = _active.value?.startedAt ?: return 0
        return (((now - started) + 30_000) / 60_000).toInt().coerceAtLeast(1)
    }

    /** Save the check-in and leave the room. */
    suspend fun finish(outcome: Outcome, actualMin: Int) {
        val session = _active.value ?: return
        sessions.insert(
            FocusSessionEntity(
                roomCode = session.roomCode,
                goal = session.goal,
                estimateMin = session.estimateMin,
                actualMin = actualMin,
                outcome = outcome,
                startedAt = session.startedAt,
                endedAt = clock(),
            ),
        )
        end()
    }

    /** Leave without saving anything. */
    fun abandon() = end()

    private fun end() {
        (context.applicationContext as io.github.ishaansingla.focusroom.FocusRoomApplication).calls.hangUp()
        _active.value = null
        client.leave()
        context.stopService(Intent(context, FocusService::class.java))
    }
}
