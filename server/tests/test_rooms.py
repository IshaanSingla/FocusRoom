import pytest

from app.rooms import (
    BREAK_MS,
    EMPTY_ROOM_TTL_MS,
    FOCUS_MS,
    MAIN_CODE,
    MAX_PARTICIPANTS,
    RECONNECT_GRACE_MS,
    Registry,
    RoomFull,
    clean_estimate,
    clean_text,
)


class Clock:
    def __init__(self, t: int = 1_000_000_000_000) -> None:
        self.t = t

    def __call__(self) -> int:
        return self.t


@pytest.fixture
def clock():
    return Clock()


@pytest.fixture
def reg(clock):
    return Registry(clock)


def test_phase_starts_with_focus_then_break(reg, clock):
    room = reg.create_room()
    assert room.phase_at(clock.t) == ("focus", FOCUS_MS)
    assert room.phase_at(clock.t + FOCUS_MS - 1) == ("focus", 1)
    assert room.phase_at(clock.t + FOCUS_MS) == ("break", BREAK_MS)
    assert room.phase_at(clock.t + FOCUS_MS + BREAK_MS) == ("focus", FOCUS_MS)


def test_main_room_lines_up_with_the_wall_clock(reg):
    main = reg.get(MAIN_CODE)
    half_hour = 30 * 60_000
    assert main.phase_at(7 * half_hour) == ("focus", FOCUS_MS)
    assert main.phase_at(7 * half_hour + FOCUS_MS) == ("break", BREAK_MS)


def test_codes_are_case_insensitive_and_readable(reg):
    room = reg.create_room()
    assert len(room.code) == 6
    assert not set(room.code) & set("01OIL")
    assert reg.get(room.code.lower()) is room
    assert reg.get(" " + room.code + " ") is room


def test_rejoining_keeps_one_entry(reg, clock):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha", "essay", 30)
    reg.disconnect(room, "device-aaaa")
    clock.t += 5_000
    again = reg.join(room, "device-aaaa", "Asha", "essay part 2", 20)
    assert len(room.participants) == 1
    assert again.connected and again.goal == "essay part 2" and again.estimate_min == 20


def test_room_full(reg):
    room = reg.create_room()
    for i in range(MAX_PARTICIPANTS):
        reg.join(room, f"device-{i:04d}", f"P{i}")
    with pytest.raises(RoomFull):
        reg.join(room, "device-late", "Late")
    # Someone already inside can still reconnect.
    reg.join(room, "device-0001", "P1")


def test_update_only_reports_real_changes(reg):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha", "essay", 30)
    assert reg.update(room, "device-aaaa", {"status": "done"})
    assert not reg.update(room, "device-aaaa", {"status": "done"})
    assert not reg.update(room, "device-aaaa", {"status": "hacking"})
    assert reg.update(room, "device-aaaa", {"goal": "  read   ch 3 "})
    assert room.participants["device-aaaa"].goal == "read ch 3"
    assert not reg.update(room, "nobody-xxxx", {"goal": "x"})


def test_last_person_leaving_deletes_private_room_not_main(reg):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha")
    reg.leave(room, "device-aaaa")
    assert reg.get(room.code) is None

    main = reg.get(MAIN_CODE)
    reg.join(main, "device-aaaa", "Asha")
    reg.leave(main, "device-aaaa")
    assert reg.get(MAIN_CODE) is main


def test_sweep_drops_people_who_never_came_back(reg, clock):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha")
    reg.join(room, "device-bbbb", "Ben")
    reg.disconnect(room, "device-bbbb")

    clock.t += RECONNECT_GRACE_MS  # exactly at the limit: still kept
    assert reg.sweep() == set()
    clock.t += 1
    assert reg.sweep() == {room.code}
    assert list(room.participants) == ["device-aaaa"]


def test_sweep_deletes_abandoned_rooms(reg, clock):
    unused = reg.create_room()
    deserted = reg.create_room()
    reg.join(deserted, "device-aaaa", "Asha")
    reg.disconnect(deserted, "device-aaaa")

    clock.t += RECONNECT_GRACE_MS + 1
    reg.sweep()
    assert reg.get(deserted.code) is None
    assert reg.get(unused.code) is unused  # nobody has joined yet, give them time

    clock.t += EMPTY_ROOM_TTL_MS
    reg.sweep()
    assert reg.get(unused.code) is None
    assert reg.get(MAIN_CODE) is not None


@pytest.mark.parametrize(
    "raw, expected",
    [
        ("  Finish  DBMS\nassignment ", "Finish DBMS assignment"),
        ("a\x00b\x07c", "abc"),
        ("x" * 200, "x" * 80),
        (None, ""),
        (42, ""),
    ],
)
def test_clean_text(raw, expected):
    assert clean_text(raw, 80) == expected


@pytest.mark.parametrize("raw, expected", [(30, 30), (30.7, 30), (0, None), (601, None), ("30", None), (True, None), (None, None)])
def test_clean_estimate(raw, expected):
    assert clean_estimate(raw) == expected


def test_restore_room_keeps_a_sane_timer(reg, clock):
    week = 7 * 24 * 3_600_000
    assert reg.restore_room("ABCDEF", clock.t - 60_000).cycle_start == clock.t - 60_000
    assert reg.restore_room("ABCDEG", clock.t + 60_000).cycle_start == clock.t  # future: reset
    assert reg.restore_room("ABCDEH", clock.t - week - 1).cycle_start == clock.t  # ancient: reset
    assert reg.restore_room("ABCDEJ", "soon").cycle_start == clock.t
    existing = reg.create_room()
    assert reg.restore_room(existing.code, 0) is existing
    assert reg.restore_room("MAIN", 0) is reg.get("MAIN")
    assert reg.restore_room("abc", 0) is None
