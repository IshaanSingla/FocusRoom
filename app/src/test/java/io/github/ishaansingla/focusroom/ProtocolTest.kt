package io.github.ishaansingla.focusroom

import io.github.ishaansingla.focusroom.net.ClientMessages
import io.github.ishaansingla.focusroom.net.Hello
import io.github.ishaansingla.focusroom.net.ServerMessage
import io.github.ishaansingla.focusroom.net.parseServerMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    // Copied from a real server response (server/app/main.py).
    private val welcome = """
        {"type":"welcome","you":"device-aaaa","server_now":1796052536010,
         "room":{"code":"MAIN","cycle_start":0,"focus_ms":1500000,"break_ms":300000,"phase":"focus",
           "phase_remaining_ms":12,"participants":[
             {"id":"device-aaaa","name":"Asha","goal":"Essay","estimate_min":40,"status":"focusing",
              "joined_at":1,"connected":true,"cheers":2},
             {"id":"device-bbbb","name":"Ben","goal":"","estimate_min":null,"status":"done",
              "joined_at":2,"connected":false,"cheers":0}]}}
    """.trimIndent()

    @Test fun parsesWelcome() {
        val msg = parseServerMessage(welcome) as ServerMessage.Welcome
        assertEquals("device-aaaa", msg.you)
        assertEquals(1796052536010, msg.serverNow)
        assertEquals(1_500_000, msg.room.focusMs)
        val (asha, ben) = msg.room.participants
        assertEquals(40, asha.estimateMin)
        assertEquals(2, asha.cheers)
        assertTrue(ben.isDone)
        assertEquals(null, ben.estimateMin)
    }

    @Test fun parsesOtherMessages() {
        assertEquals(ServerMessage.Pong(5), parseServerMessage("""{"type":"pong","server_now":5}"""))
        assertEquals(
            ServerMessage.Cheer("a", "Asha", "b", "Ben", 9),
            parseServerMessage("""{"type":"cheer","from":"a","from_name":"Asha","to":"b","to_name":"Ben","server_now":9}"""),
        )
        assertEquals(ServerMessage.Error("room_full", "full"), parseServerMessage("""{"type":"error","code":"room_full","message":"full"}"""))
    }

    @Test fun garbageIsUnknownNotACrash() {
        listOf("", "nope", "[1]", """{"type":"room"}""", """{"type":"welcome","room":{"code":1}}""", """{"type":"later"}""")
            .forEach { assertEquals(it, ServerMessage.Unknown, parseServerMessage(it)) }
    }

    @Test fun clientMessages() {
        assertEquals(
            """{"type":"hello","id":"device-aaaa","name":"Asha \"A\"","goal":"Essay","estimate_min":40}""",
            ClientMessages.hello(Hello("device-aaaa", "Asha \"A\"", "Essay", 40)),
        )
        assertEquals("""{"type":"update","status":"done"}""", ClientMessages.update(status = "done"))
        assertEquals("""{"type":"cheer","to":"b"}""", ClientMessages.cheer("b"))
    }
}
