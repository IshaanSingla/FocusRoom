package io.github.ishaansingla.focusroom.domain

/** Where a room is in its focus/break cycle. Mirrors `Room.phase_at` on the server. */
data class Phase(val isFocus: Boolean, val remainingMs: Long, val lengthMs: Long) {
    /** 0.0 at the start of the phase, 1.0 at the end. */
    val progress: Float get() = if (lengthMs <= 0) 0f else 1f - remainingMs.toFloat() / lengthMs
}

fun phaseAt(cycleStart: Long, focusMs: Long, breakMs: Long, now: Long): Phase {
    val period = focusMs + breakMs
    if (period <= 0) return Phase(isFocus = true, remainingMs = 0, lengthMs = 0)
    val position = Math.floorMod(now - cycleStart, period)
    return if (position < focusMs) {
        Phase(isFocus = true, remainingMs = focusMs - position, lengthMs = focusMs)
    } else {
        Phase(isFocus = false, remainingMs = period - position, lengthMs = breakMs)
    }
}

/** "24:59" / "4:05": rounds up so the display never shows 0:00 while time is left. */
fun formatCountdown(ms: Long): String {
    val totalSeconds = ((ms.coerceAtLeast(0) + 999) / 1000)
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

/** The room's current phase, or null while a private room waits to be started. */
fun roomPhase(room: io.github.ishaansingla.focusroom.net.RoomDto, serverNow: Long): Phase? =
    room.cycleStart?.let { phaseAt(it, room.focusMs, room.breakMs, serverNow) }

/** Which focus/break cycle we're in: lets the app ask "what did you get done?" once per break. */
fun cycleIndex(cycleStart: Long, focusMs: Long, breakMs: Long, now: Long): Long =
    Math.floorDiv(now - cycleStart, focusMs + breakMs)

/** Progress of someone's task against their guess, for the room list. */
data class TaskProgress(val elapsedMin: Int, val estimateMin: Int?) {
    val fraction: Float get() = if (estimateMin == null || estimateMin <= 0) 0f else elapsedMin.toFloat() / estimateMin
    val isOver: Boolean get() = estimateMin != null && elapsedMin > estimateMin
    val label: String get() = when {
        estimateMin == null -> "$elapsedMin min"
        isOver -> "$elapsedMin min · ${elapsedMin - estimateMin} over the guess"
        else -> "$elapsedMin of $estimateMin min"
    }
}

fun taskProgress(startedAt: Long, estimateMin: Int?, serverNow: Long): TaskProgress =
    TaskProgress(((serverNow - startedAt).coerceAtLeast(0) / 60_000).toInt(), estimateMin)
