package io.github.ishaansingla.focusroom.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Wire format shared with server/app/main.py. */

val ProtocolJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

@Serializable
data class ParticipantDto(
    val id: String,
    val name: String,
    val goal: String = "",
    @SerialName("estimate_min") val estimateMin: Int? = null,
    val status: String = "focusing",
    @SerialName("joined_at") val joinedAt: Long = 0,
    val connected: Boolean = true,
    val cheers: Int = 0,
) {
    val isDone: Boolean get() = status == "done"
}

@Serializable
data class RoomDto(
    val code: String,
    @SerialName("cycle_start") val cycleStart: Long,
    @SerialName("focus_ms") val focusMs: Long,
    @SerialName("break_ms") val breakMs: Long,
    val participants: List<ParticipantDto> = emptyList(),
)

sealed interface ServerMessage {
    data class Welcome(val you: String, val room: RoomDto, val serverNow: Long) : ServerMessage
    data class RoomUpdate(val room: RoomDto, val serverNow: Long) : ServerMessage
    data class Cheer(val from: String, val fromName: String, val to: String, val toName: String, val serverNow: Long) : ServerMessage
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
        "cheer" -> ServerMessage.Cheer(str("from"), str("from_name"), str("to"), str("to_name"), long("server_now"))
        "pong" -> ServerMessage.Pong(long("server_now"))
        "error" -> ServerMessage.Error(str("code"), str("message"))
        else -> ServerMessage.Unknown
    }
} catch (e: Exception) {
    ServerMessage.Unknown
}

data class Hello(val id: String, val name: String, val goal: String, val estimateMin: Int?)

object ClientMessages {
    /** [restoreCycleStart]: on a reconnect, the room's timer as we last saw it, so a restarted server can rebuild the room. */
    fun hello(h: Hello, restoreCycleStart: Long? = null): String = buildJsonObject {
        put("type", "hello")
        put("id", h.id)
        put("name", h.name)
        put("goal", h.goal)
        h.estimateMin?.let { put("estimate_min", it) }
        restoreCycleStart?.let { put("restore_cycle_start", it) }
    }.toString()

    fun update(goal: String? = null, estimateMin: Int? = null, status: String? = null): String = buildJsonObject {
        put("type", "update")
        goal?.let { put("goal", it) }
        estimateMin?.let { put("estimate_min", it) }
        status?.let { put("status", it) }
    }.toString()

    fun cheer(to: String): String = JsonObject(mapOf("type" to json("cheer"), "to" to json(to))).toString()
    val ping: String = """{"type":"ping"}"""
    val leave: String = """{"type":"leave"}"""

    private fun json(s: String) = kotlinx.serialization.json.JsonPrimitive(s)
}
