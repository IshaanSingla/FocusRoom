package io.github.ishaansingla.focusroom.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Wire format shared with server/app/main.py (see the protocol notes at the top of that file). */

val ProtocolJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

val REACTIONS = listOf("👏", "🔥", "💪", "☕")

@Serializable
data class ParticipantDto(
    val id: String,
    val name: String,
    val goal: String = "",
    @SerialName("estimate_min") val estimateMin: Int? = null,
    val status: String = "focusing",
    @SerialName("joined_at") val joinedAt: Long = 0,
    @SerialName("started_at") val startedAt: Long = 0,
    val connected: Boolean = true,
    val cheers: Int = 0,
) {
    val isDone: Boolean get() = status == "done"
}

@Serializable
data class FeedItemDto(
    val id: Int,
    val by: String,
    val name: String,
    val text: String,
    val at: Long,
)

@Serializable
data class CallDto(
    val id: String,
    val by: String,
    @SerialName("by_name") val byName: String,
    val video: Boolean = false,
    @SerialName("started_at") val startedAt: Long = 0,
    val joined: List<String> = emptyList(),
    val declined: List<String> = emptyList(),
)

@Serializable
data class RoomDto(
    val code: String,
    /** Null while a private room waits for its host to start. */
    @SerialName("cycle_start") val cycleStart: Long? = null,
    @SerialName("focus_ms") val focusMs: Long,
    @SerialName("break_ms") val breakMs: Long,
    val host: String? = null,
    @SerialName("call_url") val callUrl: String? = null,
    val participants: List<ParticipantDto> = emptyList(),
    val feed: List<FeedItemDto> = emptyList(),
    /** In-app calls available here (the server has LiveKit keys and this is a private room). */
    val calls: Boolean = false,
    val call: CallDto? = null,
) {
    val isWaiting: Boolean get() = cycleStart == null
}

sealed interface ServerMessage {
    data class Welcome(val you: String, val room: RoomDto, val serverNow: Long) : ServerMessage
    data class RoomUpdate(val room: RoomDto, val serverNow: Long) : ServerMessage
    data class Event(val kind: String, val id: String, val name: String, val serverNow: Long) : ServerMessage
    data class Cheer(val from: String, val fromName: String, val to: String, val toName: String, val emoji: String, val serverNow: Long) : ServerMessage
    data class CallToken(val callId: String, val url: String, val token: String) : ServerMessage
    data class Pong(val serverNow: Long) : ServerMessage
    data class Error(val code: String, val message: String) : ServerMessage
    data object Unknown : ServerMessage
}

fun parseServerMessage(text: String): ServerMessage = try {
    val obj = ProtocolJson.parseToJsonElement(text).jsonObject
    fun str(key: String) = obj[key]?.jsonPrimitive?.content.orEmpty()
    fun long(key: String) = obj[key]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
    fun room() = ProtocolJson.decodeFromJsonElement<RoomDto>(obj.getValue("room"))
    when (str("type")) {
        "welcome" -> ServerMessage.Welcome(str("you"), room(), long("server_now"))
        "room" -> ServerMessage.RoomUpdate(room(), long("server_now"))
        "event" -> ServerMessage.Event(str("kind"), str("id"), str("name"), long("server_now"))
        "cheer" -> ServerMessage.Cheer(
            str("from"), str("from_name"), str("to"), str("to_name"),
            str("emoji").takeIf { it in REACTIONS } ?: REACTIONS[0],
            long("server_now"),
        )
        "call_token" -> ServerMessage.CallToken(str("call_id"), str("url"), str("token"))
        "pong" -> ServerMessage.Pong(long("server_now"))
        "error" -> ServerMessage.Error(str("code"), str("message"))
        else -> ServerMessage.Unknown
    }
} catch (e: Exception) {
    ServerMessage.Unknown
}

data class Hello(val id: String, val name: String, val goal: String, val estimateMin: Int?, val startedAt: Long? = null)

object ClientMessages {
    /** [restore]: on a reconnect, the room as we last saw it, so a restarted server can rebuild it. */
    fun hello(h: Hello, restore: RoomDto? = null): String = buildJsonObject {
        put("type", "hello")
        put("id", h.id)
        put("name", h.name)
        put("goal", h.goal)
        h.estimateMin?.let { put("estimate_min", it) }
        h.startedAt?.let { put("started_at", it) }
        if (restore != null) {
            put("restore_cycle_start", restore.cycleStart ?: -1L)
            put("restore_focus_min", restore.focusMs / 60_000)
            put("restore_break_min", restore.breakMs / 60_000)
        }
    }.toString()

    fun update(goal: String? = null, estimateMin: Int? = null, status: String? = null): String = buildJsonObject {
        put("type", "update")
        goal?.let { put("goal", it) }
        estimateMin?.let { put("estimate_min", it) }
        status?.let { put("status", it) }
    }.toString()

    fun cheer(to: String, emoji: String = REACTIONS[0]): String = buildJsonObject {
        put("type", "cheer")
        put("to", to)
        put("emoji", emoji)
    }.toString()

    fun note(text: String): String = buildJsonObject {
        put("type", "note")
        put("text", text)
    }.toString()

    fun timer(focusMin: Int, breakMin: Int): String = buildJsonObject {
        put("type", "timer")
        put("focus_min", focusMin)
        put("break_min", breakMin)
    }.toString()

    fun callStart(video: Boolean): String = buildJsonObject {
        put("type", "call_start")
        put("video", video)
    }.toString()

    val callJoin: String = """{"type":"call_join"}"""
    val callDecline: String = """{"type":"call_decline"}"""
    val callLeave: String = """{"type":"call_leave"}"""
    val start: String = """{"type":"start"}"""
    val ping: String = """{"type":"ping"}"""
    val leave: String = """{"type":"leave"}"""
}
