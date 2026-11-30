package io.github.ishaansingla.focusroom

import io.github.ishaansingla.focusroom.domain.cleanRoomCode
import io.github.ishaansingla.focusroom.domain.normalizeServerUrl
import io.github.ishaansingla.focusroom.domain.roomSocketUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerUrlTest {
    @Test fun normalizesWhatPeopleType() {
        assertEquals("http://192.168.1.5:8000", normalizeServerUrl(" 192.168.1.5:8000/ "))
        assertEquals("http://localhost:8000", normalizeServerUrl("localhost:8000"))
        assertEquals("https://focusroom.onrender.com", normalizeServerUrl("focusroom.onrender.com/"))
        assertEquals("http://x.y", normalizeServerUrl("http://x.y"))
        assertNull(normalizeServerUrl(""))
        assertNull(normalizeServerUrl("my server"))
        assertNull(normalizeServerUrl("https://"))
    }

    @Test fun socketUrl() {
        assertEquals("wss://a.b/ws/K7P2QX", roomSocketUrl("https://a.b", "k7p2qx"))
        assertEquals("ws://10.0.2.2:8000/ws/MAIN", roomSocketUrl("http://10.0.2.2:8000", "MAIN"))
    }

    @Test fun roomCodeCleanup() {
        assertEquals("K7P2QX", cleanRoomCode(" k7p-2qx "))
        assertEquals("ABCDEFGH", cleanRoomCode("abcdefghijk"))
    }
}
