package io.github.ishaansingla.focusroom

import io.github.ishaansingla.focusroom.net.ClientMessages
import io.github.ishaansingla.focusroom.net.Hello
import io.github.ishaansingla.focusroom.net.RoomDto
import io.github.ishaansingla.focusroom.net.ServerMessage
import io.github.ishaansingla.focusroom.net.parseServerMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    // Copied from a real server response (server/app/main.py).
    private val welcome = """
        {"type":"welcome","you":"device-aaaa","server_now":1796052536010,
         "room":{"code":"MAIN","cycle_start":0,"host":null,"call_url":null,
           "feed":[{"id":1,"by":"device-aaaa","name":"Asha","text":"Q1 done","at":7}],"focus_ms":1500000,"break_ms":300000,"phase":"focus",
           "phase_remaining_ms":12,"participants":[
             {"id":"device-aaaa","name":"Asha","goal":"Essay","estimate_min":40,"status":"focusing",
              "joined_at":1,"started_at":5,"connected":true,"cheers":2},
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
        assertEquals(5, asha.startedAt)
        assertEquals("Q1 done", msg.room.feed.single().text)
        assertTrue(!msg.room.isWaiting)
    }

    @Test fun parsesWaitingPrivateRoom() {
        val msg = parseServerMessage(
            """{"type":"room","server_now":1,"room":{"code":"K7P2QX","cycle_start":null,"focus_ms":3000000,
               "break_ms":600000,"host":"device-aaaa","call_url":"https://meet.example/FocusRoom-abc","participants":[],"feed":[]}}""",
        ) as ServerMessage.RoomUpdate
        assertTrue(msg.room.isWaiting)
        assertEquals("device-aaaa", msg.room.host)
        assertEquals("https://meet.example/FocusRoom-abc", msg.room.callUrl)
    }

    @Test fun parsesEventsAndReactions() {
        assertEquals(
            ServerMessage.Event("joined", "b", "Ben", 3),
            parseServerMessage("""{"type":"event","kind":"joined","id":"b","name":"Ben","server_now":3}"""),
        )
        val fire = parseServerMessage("""{"type":"cheer","from":"a","from_name":"A","to":"b","to_name":"B","emoji":"🔥","server_now":1}""")
        assertEquals("🔥", (fire as ServerMessage.Cheer).emoji)
        val weird = parseServerMessage("""{"type":"cheer","from":"a","from_name":"A","to":"b","to_name":"B","emoji":"💩","server_now":1}""")
        assertEquals("👏", (weird as ServerMessage.Cheer).emoji)
    }

    @Test fun parsesOtherMessages() {
        assertEquals(ServerMessage.Pong(5), parseServerMessage("""{"type":"pong","server_now":5}"""))
        assertEquals(
            ServerMessage.Cheer("a", "Asha", "b", "Ben", "👏", 9),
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
            """{"type":"hello","id":"device-aaaa","name":"Asha \"A\"","goal":"Essay","estimate_min":40,"started_at":99}""",
            ClientMessages.hello(Hello("device-aaaa", "Asha \"A\"", "Essay", 40, 99)),
        )
        val waiting = RoomDto("K7P2QX", cycleStart = null, focusMs = 3_000_000, breakMs = 600_000)
        assertTrue(
            ClientMessages.hello(Hello("device-aaaa", "Asha", "", null), restore = waiting)
                .endsWith(""""restore_cycle_start":-1,"restore_focus_min":50,"restore_break_min":10}"""),
        )
        assertEquals("""{"type":"update","status":"done"}""", ClientMessages.update(status = "done"))
        assertEquals("""{"type":"cheer","to":"b","emoji":"🔥"}""", ClientMessages.cheer("b", "🔥"))
        assertEquals("""{"type":"note","text":"Q1 \"done\""}""", ClientMessages.note("Q1 \"done\""))
        assertEquals("""{"type":"timer","focus_min":50,"break_min":10}""", ClientMessages.timer(50, 10))
    }
}
