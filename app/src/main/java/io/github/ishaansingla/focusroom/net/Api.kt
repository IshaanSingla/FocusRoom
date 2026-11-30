package io.github.ishaansingla.focusroom.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class ApiException(message: String) : Exception(message)

/** The few plain HTTP calls: create a room, check a code exists, health. */
class Api(private val http: OkHttpClient) {

    suspend fun createRoom(server: String, focusMin: Int, breakMin: Int): String = call(
        Request.Builder()
            .url("$server/rooms")
            .post("""{"focus_min":$focusMin,"break_min":$breakMin}""".toRequestBody("application/json".toMediaType()))
            .build(),
    ) { code, body ->
        if (code != 201) throw ApiException("The server couldn't create a room right now.")
        ProtocolJson.parseToJsonElement(body).jsonObject.getValue("code").jsonPrimitive.content
    }

    /** People currently connected, or null if no such room. */
    suspend fun roomPeople(server: String, roomCode: String): Int? = call(
        Request.Builder().url("$server/rooms/$roomCode").build(),
    ) { code, body ->
        when (code) {
            200 -> ProtocolJson.parseToJsonElement(body).jsonObject.getValue("people").jsonPrimitive.int
            404 -> null
            else -> throw ApiException("The server answered with an error ($code).")
        }
    }

    suspend fun health(server: String): Boolean = call(Request.Builder().url("$server/health").build()) { code, _ -> code == 200 }

    private suspend fun <T> call(request: Request, parse: (Int, String) -> T): T = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { response -> parse(response.code, response.body?.string().orEmpty()) }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException(
                "Can't reach the FocusRoom server. Check your internet. " +
                    "A free hosted server sleeps when unused and takes up to a minute to wake: try again.",
            )
        } catch (e: Exception) {
            throw ApiException("Unexpected answer from the server.")
        }
    }
}
