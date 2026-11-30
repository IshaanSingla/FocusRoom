package io.github.ishaansingla.focusroom

import io.github.ishaansingla.focusroom.net.ConnectionStatus
import io.github.ishaansingla.focusroom.net.Hello
import io.github.ishaansingla.focusroom.net.RoomClient
import io.github.ishaansingla.focusroom.net.RoomEvent
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Fake-server socket that answers close frames, so MockWebServer can shut down cleanly. */
open class PoliteListener : WebSocketListener() {
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
    }
}

/** RoomClient against a scripted fake server. */
class RoomClientTest {
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var client: RoomClient
    private val received = LinkedBlockingQueue<String>()

    private fun room(people: String = "") =
        """{"code":"MAIN","cycle_start":0,"focus_ms":1500000,"break_ms":300000,"participants":[$people]}"""

    private fun welcomeOnHello(serverNow: Long = 1_000_000) = MockResponse().withWebSocketUpgrade(object : PoliteListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            received += text
            if (text.contains("\"hello\"")) {
                webSocket.send("""{"type":"welcome","you":"device-aaaa","server_now":$serverNow,"room":${room()}}""")
            }
        }
    })

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        client = RoomClient(OkHttpClient(), scope, clock = { 400_000 })
    }

    @After fun tearDown() {
        client.close()
        scope.cancel()
        server.shutdown()
    }

    private fun url() = server.url("/").toString().trimEnd('/')
    private val hello = Hello("device-aaaa", "Asha", "Essay", 30)

    private fun awaitStatus(status: ConnectionStatus) = runBlocking {
        withTimeout(10_000) { client.state.first { it.status == status } }
    }

    @Test fun sendsHelloAndComputesClockOffset() {
        server.enqueue(welcomeOnHello(serverNow = 1_000_000))
        client.connect(url(), "main", hello)
        val state = awaitStatus(ConnectionStatus.CONNECTED)
        assertEquals("device-aaaa", state.you)
        assertEquals(600_000, state.clockOffsetMs) // server 1,000,000 vs phone 400,000
        val first = received.poll(5, TimeUnit.SECONDS)!!
        assertTrue(first.contains("\"estimate_min\":30"))
        assertTrue(!first.contains("restore_cycle_start")) // first join: nothing to restore
        assertEquals("/ws/MAIN", server.takeRequest().path)
    }

    @Test fun reconnectsAfterTheServerDropsUs_andRestoresDoneStatus() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : PoliteListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                webSocket.send("""{"type":"welcome","you":"device-aaaa","server_now":1,"room":${room()}}""")
                webSocket.close(1001, "server restarting")
            }
        }))
        server.enqueue(welcomeOnHello())
        client.connect(url(), "MAIN", hello)
        awaitStatus(ConnectionStatus.CONNECTED)
        client.setStatus("done")
        awaitStatus(ConnectionStatus.RECONNECTING)
        awaitStatus(ConnectionStatus.CONNECTED)
        // On the new connection: hello, then our "done" status is re-sent.
        val messages = generateSequence { received.poll(5, TimeUnit.SECONDS) }.take(2).toList()
        assertTrue(messages[0].contains("\"hello\""))
        assertTrue(messages[0].contains("\"restore_cycle_start\":0,\"restore_focus_min\":25,\"restore_break_min\":5"))
        assertEquals("""{"type":"update","status":"done"}""", messages[1])
    }

    @Test fun roomNotFoundIsFinal() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : PoliteListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"error","code":"room_not_found","message":"x"}""")
                webSocket.close(4404, null)
            }
        }))
        client.connect(url(), "NOPE99", hello)
        val state = awaitStatus(ConnectionStatus.FAILED)
        assertEquals("That room doesn't exist any more.", state.error)
        Thread.sleep(1_500)
        assertEquals(1, server.requestCount) // no retry loop
        assertEquals(ConnectionStatus.FAILED, client.state.value.status)
    }

    @Test fun closeStopsEverything() {
        server.enqueue(welcomeOnHello())
        client.connect(url(), "MAIN", hello)
        awaitStatus(ConnectionStatus.CONNECTED)
        client.leave()
        assertEquals(ConnectionStatus.IDLE, client.state.value.status)
        Thread.sleep(1_500)
        assertEquals(1, server.requestCount)
    }
}

class RoomClientEventsTest {
    @Test fun eventsAboutOthersArriveButNotAboutYourself() {
        val server = MockWebServer()
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = RoomClient(OkHttpClient(), scope)
        val room = """{"code":"MAIN","cycle_start":0,"focus_ms":1500000,"break_ms":300000,"participants":[]}"""
        server.enqueue(MockResponse().withWebSocketUpgrade(object : PoliteListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                webSocket.send("""{"type":"welcome","you":"me-000001","server_now":1,"room":$room}""")
                webSocket.send("""{"type":"event","kind":"done","id":"me-000001","name":"Me","server_now":1}""")
                webSocket.send("""{"type":"cheer","from":"me-000001","from_name":"Me","to":"b","to_name":"Ben","emoji":"🔥","server_now":1}""")
                webSocket.send("""{"type":"event","kind":"joined","id":"b","name":"Ben","server_now":1}""")
                webSocket.send("""{"type":"cheer","from":"b","from_name":"Ben","to":"me-000001","to_name":"Me","emoji":"💪","server_now":1}""")
            }
        }))
        try {
            val received = java.util.concurrent.CopyOnWriteArrayList<RoomEvent>()
            val job = scope.launch { client.events.collect { received += it } }
            Thread.sleep(200) // let the collector subscribe before anything is sent
            client.connect(server.url("/").toString().trimEnd('/'), "MAIN", Hello("me-000001", "Me", "", null))
            val deadline = System.currentTimeMillis() + 10_000
            while (received.size < 2 && System.currentTimeMillis() < deadline) Thread.sleep(50)
            job.cancel()
            val events = received.toList()
            assertEquals(
                listOf(RoomEvent.Joined("Ben"), RoomEvent.Cheer("Ben", "Me", toMe = true, emoji = "💪")),
                events,
            )
        } finally {
            client.close()
            scope.cancel()
            server.shutdown()
        }
    }
}
