"""Room state for FocusRoom.

Pure logic, no networking, so it can be unit-tested without a server.

Timer design: the server never "ticks". Each room only stores when its
focus/break cycle started (``cycle_start``). Anyone can work out the current
phase and time left from that and the current time, so every phone shows the
same countdown even if it joined late, reconnected, or missed messages.

A private room starts *waiting* (``cycle_start`` is None) until its host taps
"Start together", so friends begin their first focus block at the same moment.
"""

from __future__ import annotations

import re
import secrets
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Callable

FOCUS_MS = 25 * 60_000
BREAK_MS = 5 * 60_000

MAIN_CODE = "MAIN"
CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"  # no 0/O, 1/I/L: easy to read aloud
CODE_LENGTH = 6

MAX_PARTICIPANTS = 50
MAX_ROOMS = 2_000
NAME_MAX = 24
GOAL_MAX = 80
NOTE_MAX = 120
FEED_LENGTH = 30
NOTE_COOLDOWN_MS = 10_000
ESTIMATE_MIN, ESTIMATE_MAX = 1, 600
STATUSES = ("focusing", "done")
REACTIONS = ("👏", "🔥", "💪", "☕")
FOCUS_MIN_RANGE = (5, 120)  # minutes
BREAK_MIN_RANGE = (1, 30)
DAY_MS = 24 * 3_600_000

# An unanswered call stops ringing after this long.
RING_TIMEOUT_MS = 30_000

# A participant whose connection dropped is kept this long, so a flaky network
# or a quick app switch doesn't make them vanish and reappear.
RECONNECT_GRACE_MS = 90_000
# A private room nobody has joined yet is kept this long after creation.
EMPTY_ROOM_TTL_MS = 30 * 60_000

PARTICIPANT_ID = re.compile(r"^[A-Za-z0-9-]{8,64}$")


def now_ms() -> int:
    return int(time.time() * 1000)


def clean_text(value: object, limit: int) -> str:
    """Collapse whitespace, drop control characters, cap the length."""
    if not isinstance(value, str):
        return ""
    text = " ".join(value.split())
    text = "".join(ch for ch in text if ch.isprintable())
    return text[:limit].strip()


def clean_estimate(value: object) -> int | None:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    minutes = int(value)
    if minutes < ESTIMATE_MIN or minutes > ESTIMATE_MAX:
        return None
    return minutes


def clean_past_time(value: object, now: int, max_age_ms: int) -> int | None:
    """A client-supplied timestamp, if it's plausible (not in the future, not ancient)."""
    if isinstance(value, bool) or not isinstance(value, int):
        return None
    # Allow a minute of clock skew between phone and server.
    return value if now - max_age_ms <= value <= now + 60_000 else None


def clean_minutes(value: object, bounds: tuple[int, int], default: int) -> int:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return default
    return max(bounds[0], min(bounds[1], int(value)))


def normalize_code(code: str) -> str:
    return code.strip().upper()


class RoomFull(Exception):
    pass


class TooManyRooms(Exception):
    pass


@dataclass
class Participant:
    id: str
    name: str
    goal: str = ""
    estimate_min: int | None = None
    status: str = "focusing"
    joined_at: int = 0
    started_at: int = 0
    connected: bool = True
    last_seen: int = 0
    cheers: int = 0
    last_note_at: int = 0

    def public(self) -> dict:
        return {
            "id": self.id,
            "name": self.name,
            "goal": self.goal,
            "estimate_min": self.estimate_min,
            "status": self.status,
            "joined_at": self.joined_at,
            "started_at": self.started_at,
            "connected": self.connected,
            "cheers": self.cheers,
        }


@dataclass
class Call:
    """A voice/video call in a private room. The media itself goes through LiveKit."""

    id: str
    by: str
    by_name: str
    video: bool
    started_at: int
    joined: set[str] = field(default_factory=set)
    declined: set[str] = field(default_factory=set)
    # Someone other than the caller picked up at some point.
    answered: bool = False

    def public(self) -> dict:
        return {
            "id": self.id,
            "by": self.by,
            "by_name": self.by_name,
            "video": self.video,
            "started_at": self.started_at,
            "joined": sorted(self.joined),
            "declined": sorted(self.declined),
        }


@dataclass
class Room:
    code: str
    cycle_start: int | None
    created_at: int
    permanent: bool = False
    focus_ms: int = FOCUS_MS
    break_ms: int = BREAK_MS
    host: str | None = None
    call_id: str | None = None
    participants: dict[str, Participant] = field(default_factory=dict)
    feed: deque = field(default_factory=lambda: deque(maxlen=FEED_LENGTH))
    next_note_id: int = 1
    call: Call | None = None

    @property
    def call_room_name(self) -> str | None:
        """The LiveKit room for the current call: unique per call, so old passes are useless."""
        return f"fr-{self.code}-{self.call.id}" if self.call else None

    def phase_at(self, now: int) -> tuple[str, int]:
        """("focus" | "break" | "waiting", milliseconds left in that phase)."""
        if self.cycle_start is None:
            return "waiting", 0
        period = self.focus_ms + self.break_ms
        position = (now - self.cycle_start) % period
        if position < self.focus_ms:
            return "focus", self.focus_ms - position
        return "break", period - position

    def snapshot(self, now: int, call_base: str | None = None) -> dict:
        phase, remaining = self.phase_at(now)
        people = sorted(self.participants.values(), key=lambda p: (p.joined_at, p.id))
        call_url = f"{call_base}/FocusRoom-{self.call_id}" if call_base and self.call_id else None
        return {
            "code": self.code,
            "cycle_start": self.cycle_start,
            "focus_ms": self.focus_ms,
            "break_ms": self.break_ms,
            "phase": phase,
            "phase_remaining_ms": remaining,
            "host": self.host,
            "call_url": call_url,
            "participants": [p.public() for p in people],
            "feed": list(self.feed),
            "call": self.call.public() if self.call else None,
        }

    def pick_new_host(self) -> None:
        """Hand hosting to whoever has been here longest, preferring people still connected."""
        if self.permanent:
            return
        if self.host in self.participants and self.participants[self.host].connected:
            return
        candidates = sorted(self.participants.values(), key=lambda p: (not p.connected, p.joined_at, p.id))
        self.host = candidates[0].id if candidates else None


class Registry:
    def __init__(self, clock: Callable[[], int] = now_ms) -> None:
        self.clock = clock
        # The main room's cycle starts at the Unix epoch, so its focus blocks line up
        # with the wall clock: :00–:25 focus, :25–:30 break, :30–:55, :55–:00.
        self.rooms: dict[str, Room] = {
            MAIN_CODE: Room(MAIN_CODE, cycle_start=0, created_at=0, permanent=True)
        }

    def get(self, code: str) -> Room | None:
        return self.rooms.get(normalize_code(code))

    def _new_private_room(self, code: str, cycle_start: int | None, focus_min: object = None, break_min: object = None) -> Room:
        now = self.clock()
        room = Room(
            code,
            cycle_start=cycle_start,
            created_at=now,
            call_id=secrets.token_hex(6),
            focus_ms=clean_minutes(focus_min, FOCUS_MIN_RANGE, FOCUS_MS // 60_000) * 60_000,
            break_ms=clean_minutes(break_min, BREAK_MIN_RANGE, BREAK_MS // 60_000) * 60_000,
        )
        self.rooms[code] = room
        return room

    def create_room(self, focus_min: object = None, break_min: object = None) -> Room:
        if len(self.rooms) >= MAX_ROOMS:
            raise TooManyRooms()
        while True:
            code = "".join(secrets.choice(CODE_ALPHABET) for _ in range(CODE_LENGTH))
            if code not in self.rooms:
                break
        # Waiting until the host taps "Start together".
        return self._new_private_room(code, cycle_start=None, focus_min=focus_min, break_min=break_min)

    def restore_room(self, code: str, cycle_start: object, focus_min: object = None, break_min: object = None) -> Room | None:
        """Re-create a private room after a server restart, keeping its timer.

        Only reconnecting apps ask for this (they remember the room's cycle start, or
        -1 if it was still waiting), so a mistyped code from the join screen can't
        create rooms: that path checks GET /rooms/{code} first.
        """
        code = normalize_code(code)
        if code in self.rooms:
            return self.rooms[code]
        if len(code) != CODE_LENGTH or any(ch not in CODE_ALPHABET for ch in code):
            return None
        if len(self.rooms) >= MAX_ROOMS:
            return None
        now = self.clock()
        if cycle_start == -1:
            start = None
        else:
            start = clean_past_time(cycle_start, now, 7 * DAY_MS)
            if start is None or start > now:
                start = now
        return self._new_private_room(code, cycle_start=start, focus_min=focus_min, break_min=break_min)

    def join(
        self,
        room: Room,
        pid: str,
        name: str,
        goal: object = "",
        estimate: object = None,
        started_at: object = None,
    ) -> tuple[Participant, bool]:
        """Add someone, or re-attach them if they're reconnecting. Returns (participant, is_new)."""
        now = self.clock()
        started = clean_past_time(started_at, now, DAY_MS)
        existing = room.participants.get(pid)
        if existing is not None:
            # Same person reconnecting (or a second tab): keep their place and cheers.
            existing.name = name
            existing.goal = clean_text(goal, GOAL_MAX)
            existing.estimate_min = clean_estimate(estimate)
            existing.connected = True
            existing.last_seen = now
            if started is not None:
                existing.started_at = min(started, now)
            room.pick_new_host()
            return existing, False
        if len(room.participants) >= MAX_PARTICIPANTS:
            raise RoomFull()
        participant = Participant(
            id=pid,
            name=name,
            goal=clean_text(goal, GOAL_MAX),
            estimate_min=clean_estimate(estimate),
            joined_at=now,
            started_at=min(started, now) if started is not None else now,
            last_seen=now,
        )
        room.participants[pid] = participant
        if not room.permanent and room.host is None:
            room.host = pid
        room.pick_new_host()
        return participant, True

    def start(self, room: Room, pid: str) -> bool:
        """Start a waiting room's timer. The host can; anyone can if the host is away."""
        if room.cycle_start is not None or pid not in room.participants:
            return False
        host = room.participants.get(room.host) if room.host else None
        if host is not None and host.connected and host.id != pid:
            return False
        room.cycle_start = self.clock()
        return True

    def set_timer(self, room: Room, pid: str, focus_min: object, break_min: object) -> bool:
        """Host changes focus/break length. Only before starting, so nobody's block jumps."""
        if room.permanent or room.cycle_start is not None or pid != room.host:
            return False
        before = (room.focus_ms, room.break_ms)
        room.focus_ms = clean_minutes(focus_min, FOCUS_MIN_RANGE, room.focus_ms // 60_000) * 60_000
        room.break_ms = clean_minutes(break_min, BREAK_MIN_RANGE, room.break_ms // 60_000) * 60_000
        return (room.focus_ms, room.break_ms) != before

    def update(self, room: Room, pid: str, data: dict) -> tuple[bool, bool]:
        """Apply the fields present in ``data``. Returns (anything changed, just became done)."""
        participant = room.participants.get(pid)
        if participant is None:
            return False, False
        before = participant.public()
        if "goal" in data:
            participant.goal = clean_text(data["goal"], GOAL_MAX)
        if "estimate_min" in data:
            participant.estimate_min = clean_estimate(data["estimate_min"])
        if data.get("status") in STATUSES:
            participant.status = data["status"]
        participant.last_seen = self.clock()
        became_done = before["status"] != "done" and participant.status == "done"
        return participant.public() != before, became_done

    def add_note(self, room: Room, pid: str, text: object) -> dict | None:
        """A one-line update for the room feed ("Finished Q1 and Q2"). Rate-limited."""
        participant = room.participants.get(pid)
        note = clean_text(text, NOTE_MAX)
        now = self.clock()
        if participant is None or not note or now - participant.last_note_at < NOTE_COOLDOWN_MS:
            return None
        participant.last_note_at = now
        item = {"id": room.next_note_id, "by": pid, "name": participant.name, "text": note, "at": now}
        room.next_note_id += 1
        room.feed.append(item)
        return item

    # --- calls -------------------------------------------------------------

    def start_call(self, room: Room, pid: str, video: object) -> Call | None:
        """Start a call that rings everyone else in the room. One call per room at a time."""
        caller = room.participants.get(pid)
        if room.permanent or caller is None or room.call is not None:
            return None
        room.call = Call(
            id=secrets.token_hex(4),
            by=pid,
            by_name=caller.name,
            video=video is True,
            started_at=self.clock(),
            joined={pid},
        )
        return room.call

    def join_call(self, room: Room, pid: str) -> bool:
        if room.call is None or pid not in room.participants:
            return False
        room.call.joined.add(pid)
        room.call.declined.discard(pid)
        if pid != room.call.by:
            room.call.answered = True
        return True

    def decline_call(self, room: Room, pid: str) -> bool:
        call = room.call
        if call is None or pid not in room.participants or pid in call.joined or pid in call.declined:
            return False
        call.declined.add(pid)
        return True

    def leave_call(self, room: Room, pid: str) -> bool:
        """Hang up. Returns True if that ended the call.

        A call ends when nobody is left, or, once it has been answered, when only one
        person is left (nobody to talk to, like a phone call).
        """
        call = room.call
        if call is None or pid not in call.joined:
            return False
        call.joined.discard(pid)
        if not call.joined or (call.answered and len(call.joined) < 2):
            room.call = None
            return True
        return False

    def sweep_calls(self) -> list[tuple[Room, Call]]:
        """End calls nobody answered within RING_TIMEOUT_MS. Returns (room, missed call)."""
        now = self.clock()
        missed = []
        for room in self.rooms.values():
            call = room.call
            if call is not None and not call.answered and now - call.started_at > RING_TIMEOUT_MS:
                room.call = None
                missed.append((room, call))
        return missed

    def disconnect(self, room: Room, pid: str) -> bool:
        participant = room.participants.get(pid)
        if participant is None or not participant.connected:
            return False
        participant.connected = False
        participant.last_seen = self.clock()
        room.pick_new_host()
        return True

    def leave(self, room: Room, pid: str) -> Participant | None:
        self.leave_call(room, pid)
        removed = room.participants.pop(pid, None)
        if not room.participants and not room.permanent:
            self.rooms.pop(room.code, None)
        else:
            room.pick_new_host()
        return removed

    def sweep(self) -> dict[str, list[Participant]]:
        """Drop people who never came back and abandoned rooms.

        Returns, for rooms that still exist, the people who were removed.
        """
        now = self.clock()
        removed: dict[str, list[Participant]] = {}
        for code, room in list(self.rooms.items()):
            gone = [
                p
                for p in room.participants.values()
                if not p.connected and now - p.last_seen > RECONNECT_GRACE_MS
            ]
            for p in gone:
                self.leave_call(room, p.id)
                del room.participants[p.id]
            if not room.permanent and not room.participants and (gone or now - room.created_at > EMPTY_ROOM_TTL_MS):
                del self.rooms[code]
                continue
            if gone:
                room.pick_new_host()
                removed[code] = gone
        return removed
