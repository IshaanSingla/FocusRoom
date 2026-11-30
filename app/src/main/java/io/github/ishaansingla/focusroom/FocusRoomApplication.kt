package io.github.ishaansingla.focusroom

import android.app.Application
import io.github.ishaansingla.focusroom.call.CallManager
import io.github.ishaansingla.focusroom.data.FocusDatabase
import io.github.ishaansingla.focusroom.data.Prefs
import io.github.ishaansingla.focusroom.net.Api
import io.github.ishaansingla.focusroom.net.RoomClient
import io.github.ishaansingla.focusroom.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Hand-wired dependencies: small enough that a DI framework would be overkill. */
class FocusRoomApplication : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // A sleeping free-tier server can take ~50 s to answer its first request.
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(70, TimeUnit.SECONDS)
            // WebSocket-level pings keep proxies from dropping a quiet connection.
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    val prefs by lazy { Prefs(this) }
    val database by lazy { FocusDatabase.create(this) }
    val api by lazy { Api(http) }
    val sessions by lazy { SessionManager(this, prefs, database.sessions(), RoomClient(http, appScope)) }
    val calls by lazy { CallManager(this, sessions.client, appScope) }
}
