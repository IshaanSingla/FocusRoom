"""Room state for FocusRoom.

Pure logic, no networking, so it can be unit-tested without a server.

Timer design: the server never "ticks". Each room only stores when its
focus/break cycle started (``cycle_start``). Anyone can work out the current
phase and time left from that and the current time, so every phone shows the
same countdown even if it joined late, reconnected, or missed messages.
"""

from __future__ import annotations

import re
import secrets
import time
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
ESTIMATE_MIN, ESTIMATE_MAX = 1, 600
STATUSES = ("focusing", "done")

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
    connected: bool = True
    last_seen: int = 0
    cheers: int = 0

    def public(self) -> dict:
        return {
            "id": self.id,
            "name": self.name,
            "goal": self.goal,
            "estimate_min": self.estimate_min,
            "status": self.status,
            "joined_at": self.joined_at,
            "connected": self.connected,
            "cheers": self.cheers,
        }


@dataclass
class Room:
    code: str
    cycle_start: int
    created_at: int
    permanent: bool = False
    focus_ms: int = FOCUS_MS
    break_ms: int = BREAK_MS
    participants: dict[str, Participant] = field(default_factory=dict)

    def phase_at(self, now: int) -> tuple[str, int]:
        """("focus" | "break", milliseconds left in that phase)."""
        period = self.focus_ms + self.break_ms
        position = (now - self.cycle_start) % period
        if position < self.focus_ms:
            return "focus", self.focus_ms - position
        return "break", period - position

    def snapshot(self, now: int) -> dict:
        phase, remaining = self.phase_at(now)
        people = sorted(self.participants.values(), key=lambda p: (p.joined_at, p.id))
        return {
            "code": self.code,
            "cycle_start": self.cycle_start,
            "focus_ms": self.focus_ms,
            "break_ms": self.break_ms,
            "phase": phase,
            "phase_remaining_ms": remaining,
            "participants": [p.public() for p in people],
        }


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

    def create_room(self) -> Room:
        if len(self.rooms) >= MAX_ROOMS:
            raise TooManyRooms()
        while True:
            code = "".join(secrets.choice(CODE_ALPHABET) for _ in range(CODE_LENGTH))
            if code not in self.rooms:
                break
        now = self.clock()
        # A private room starts a fresh 25-minute focus block the moment it's made.
        room = Room(code, cycle_start=now, created_at=now)
        self.rooms[code] = room
        return room

    def restore_room(self, code: str, cycle_start: object) -> Room | None:
        """Re-create a private room after a server restart, keeping its timer.

        Only reconnecting apps ask for this (they remember the room's cycle start), so a
        mistyped code from the join screen can't create rooms: that path checks
        GET /rooms/{code} first.
        """
        code = normalize_code(code)
        if code in self.rooms:
            return self.rooms[code]
        if len(code) != CODE_LENGTH or any(ch not in CODE_ALPHABET for ch in code):
            return None
        if len(self.rooms) >= MAX_ROOMS:
            return None
        now = self.clock()
        start = cycle_start if isinstance(cycle_start, int) and not isinstance(cycle_start, bool) else now
        if not (now - 7 * 24 * 3_600_000 <= start <= now):
            start = now
        room = Room(code, cycle_start=start, created_at=now)
        self.rooms[code] = room
        return room

    def join(self, room: Room, pid: str, name: str, goal: object = "", estimate: object = None) -> Participant:
        now = self.clock()
        existing = room.participants.get(pid)
        if existing is not None:
            # Same person reconnecting (or a second tab): keep their place and cheers.
            existing.name = name
            existing.goal = clean_text(goal, GOAL_MAX)
            existing.estimate_min = clean_estimate(estimate)
            existing.connected = True
            existing.last_seen = now
            return existing
        if len(room.participants) >= MAX_PARTICIPANTS:
            raise RoomFull()
        participant = Participant(
            id=pid,
            name=name,
            goal=clean_text(goal, GOAL_MAX),
            estimate_min=clean_estimate(estimate),
            joined_at=now,
            last_seen=now,
        )
        room.participants[pid] = participant
        return participant

    def update(self, room: Room, pid: str, data: dict) -> bool:
        """Apply the fields present in ``data``. Returns True if anything changed."""
        participant = room.participants.get(pid)
        if participant is None:
            return False
        before = participant.public()
        if "goal" in data:
            participant.goal = clean_text(data["goal"], GOAL_MAX)
        if "estimate_min" in data:
            participant.estimate_min = clean_estimate(data["estimate_min"])
        if data.get("status") in STATUSES:
            participant.status = data["status"]
        participant.last_seen = self.clock()
        return participant.public() != before

    def disconnect(self, room: Room, pid: str) -> bool:
        participant = room.participants.get(pid)
        if participant is None or not participant.connected:
            return False
        participant.connected = False
        participant.last_seen = self.clock()
        return True

    def leave(self, room: Room, pid: str) -> bool:
        removed = room.participants.pop(pid, None) is not None
        if not room.participants and not room.permanent:
            self.rooms.pop(room.code, None)
        return removed

    def sweep(self) -> set[str]:
        """Drop people who never came back and abandoned rooms.

        Returns the codes of rooms that still exist and whose member list changed.
        """
        now = self.clock()
        changed: set[str] = set()
        for code, room in list(self.rooms.items()):
            gone = [
                pid
                for pid, p in room.participants.items()
                if not p.connected and now - p.last_seen > RECONNECT_GRACE_MS
            ]
            for pid in gone:
                del room.participants[pid]
            if room.permanent:
                if gone:
                    changed.add(code)
                continue
            if not room.participants and (gone or now - room.created_at > EMPTY_ROOM_TTL_MS):
                del self.rooms[code]
            elif gone:
                changed.add(code)
        return changed
