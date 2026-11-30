import pytest

from app.rooms import (
    BREAK_MS,
    EMPTY_ROOM_TTL_MS,
    FEED_LENGTH,
    FOCUS_MS,
    MAIN_CODE,
    MAX_PARTICIPANTS,
    NOTE_COOLDOWN_MS,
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


def started_room(reg, clock):
    room = reg.create_room()
    reg.join(room, "device-host", "Host")
    assert reg.start(room, "device-host")
    return room


# --- timer -----------------------------------------------------------------


def test_private_room_waits_until_started(reg, clock):
    room = reg.create_room()
    assert room.phase_at(clock.t) == ("waiting", 0)
    assert room.snapshot(clock.t)["cycle_start"] is None


def test_phase_starts_with_focus_then_break(reg, clock):
    room = started_room(reg, clock)
    assert room.phase_at(clock.t) == ("focus", FOCUS_MS)
    assert room.phase_at(clock.t + FOCUS_MS - 1) == ("focus", 1)
    assert room.phase_at(clock.t + FOCUS_MS) == ("break", BREAK_MS)
    assert room.phase_at(clock.t + FOCUS_MS + BREAK_MS) == ("focus", FOCUS_MS)


def test_main_room_lines_up_with_the_wall_clock(reg):
    main = reg.get(MAIN_CODE)
    half_hour = 30 * 60_000
    assert main.phase_at(7 * half_hour) == ("focus", FOCUS_MS)
    assert main.phase_at(7 * half_hour + FOCUS_MS) == ("break", BREAK_MS)


def test_custom_timer_is_clamped(reg, clock):
    room = reg.create_room(50, 10)
    assert (room.focus_ms, room.break_ms) == (50 * 60_000, 10 * 60_000)
    tiny = reg.create_room(1, 0)
    assert (tiny.focus_ms, tiny.break_ms) == (5 * 60_000, 1 * 60_000)
    huge = reg.create_room(9999, 999)
    assert (huge.focus_ms, huge.break_ms) == (120 * 60_000, 30 * 60_000)
    junk = reg.create_room("lots", True)
    assert (junk.focus_ms, junk.break_ms) == (FOCUS_MS, BREAK_MS)


def test_only_the_host_changes_the_timer_and_only_before_start(reg, clock):
    room = reg.create_room()
    reg.join(room, "device-host", "Host")
    reg.join(room, "device-ben0", "Ben")
    assert not reg.set_timer(room, "device-ben0", 50, 10)
    assert reg.set_timer(room, "device-host", 50, 10)
    assert room.focus_ms == 50 * 60_000
    reg.start(room, "device-host")
    assert not reg.set_timer(room, "device-host", 15, 3)
    assert not reg.set_timer(reg.get(MAIN_CODE), "device-host", 15, 3)


# --- start together ----------------------------------------------------------


def test_first_joiner_hosts_and_only_host_starts(reg, clock):
    room = reg.create_room()
    reg.join(room, "device-host", "Host")
    reg.join(room, "device-ben0", "Ben")
    assert room.host == "device-host"
    assert not reg.start(room, "device-ben0")
    clock.t += 5_000
    assert reg.start(room, "device-host")
    assert room.cycle_start == clock.t
    assert not reg.start(room, "device-host")  # already running


def test_anyone_can_start_if_the_host_is_away(reg):
    room = reg.create_room()
    reg.join(room, "device-host", "Host")
    reg.join(room, "device-ben0", "Ben")
    reg.disconnect(room, "device-host")
    assert room.host == "device-ben0"  # hosting moves to someone who's here
    assert reg.start(room, "device-ben0")


def test_host_moves_on_when_they_leave(reg):
    room = reg.create_room()
    reg.join(room, "device-host", "Host")
    reg.join(room, "device-ben0", "Ben")
    reg.leave(room, "device-host")
    assert room.host == "device-ben0"


def test_main_room_has_no_host_or_call(reg, clock):
    main = reg.get(MAIN_CODE)
    reg.join(main, "device-aaaa", "Asha")
    snap = main.snapshot(clock.t, "https://meet.example")
    assert snap["host"] is None and snap["call_url"] is None


def test_private_room_call_link_is_unguessable_and_stable(reg, clock):
    room = reg.create_room()
    url = room.snapshot(clock.t, "https://meet.example")["call_url"]
    assert url.startswith("https://meet.example/FocusRoom-") and len(url.rsplit("-", 1)[1]) == 12
    assert room.code not in url
    assert room.snapshot(clock.t + 1, "https://meet.example")["call_url"] == url


# --- people ------------------------------------------------------------------


def test_codes_are_case_insensitive_and_readable(reg):
    room = reg.create_room()
    assert len(room.code) == 6
    assert not set(room.code) & set("01OIL")
    assert reg.get(room.code.lower()) is room
    assert reg.get(" " + room.code + " ") is room


def test_rejoining_keeps_one_entry(reg, clock):
    room = reg.create_room()
    _, first = reg.join(room, "device-aaaa", "Asha", "essay", 30)
    reg.disconnect(room, "device-aaaa")
    clock.t += 5_000
    again, is_new = reg.join(room, "device-aaaa", "Asha", "essay part 2", 20)
    assert first and not is_new
    assert len(room.participants) == 1
    assert again.connected and again.goal == "essay part 2" and again.estimate_min == 20


def test_started_at_comes_from_the_app_when_plausible(reg, clock):
    room = reg.create_room()
    ten_min_ago = clock.t - 10 * 60_000
    p, _ = reg.join(room, "device-aaaa", "Asha", started_at=ten_min_ago)
    assert p.started_at == ten_min_ago
    q, _ = reg.join(room, "device-bbbb", "Ben", started_at=clock.t + 3_600_000)  # future: ignored
    assert q.started_at == clock.t
    r, _ = reg.join(room, "device-cccc", "Cy", started_at="yesterday")
    assert r.started_at == clock.t


def test_room_full(reg):
    room = reg.create_room()
    for i in range(MAX_PARTICIPANTS):
        reg.join(room, f"device-{i:04d}", f"P{i}")
    with pytest.raises(RoomFull):
        reg.join(room, "device-late", "Late")
    reg.join(room, "device-0001", "P1")  # someone already inside can still reconnect


def test_update_reports_changes_and_finishing(reg):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha", "essay", 30)
    assert reg.update(room, "device-aaaa", {"status": "done"}) == (True, True)
    assert reg.update(room, "device-aaaa", {"status": "done"}) == (False, False)
    assert reg.update(room, "device-aaaa", {"status": "hacking"}) == (False, False)
    assert reg.update(room, "device-aaaa", {"goal": "  read   ch 3 "}) == (True, False)
    assert room.participants["device-aaaa"].goal == "read ch 3"
    assert reg.update(room, "nobody-xxxx", {"goal": "x"}) == (False, False)


# --- feed --------------------------------------------------------------------


def test_notes_are_cleaned_and_rate_limited(reg, clock):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha")
    note = reg.add_note(room, "device-aaaa", "  finished   Q1\n")
    assert note["text"] == "finished Q1" and note["name"] == "Asha"
    assert reg.add_note(room, "device-aaaa", "spam") is None
    clock.t += NOTE_COOLDOWN_MS
    assert reg.add_note(room, "device-aaaa", "Q2 done") is not None
    assert reg.add_note(room, "device-aaaa", "   ") is None
    assert reg.add_note(room, "nobody-xxxx", "hi") is None
    assert [n["id"] for n in room.snapshot(clock.t)["feed"]] == [1, 2]


def test_feed_never_grows_past_its_limit(reg, clock):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha")
    for i in range(FEED_LENGTH + 20):
        clock.t += NOTE_COOLDOWN_MS
        reg.add_note(room, "device-aaaa", f"note {i}")
    feed = room.snapshot(clock.t)["feed"]
    assert len(feed) == FEED_LENGTH
    assert feed[-1]["text"] == f"note {FEED_LENGTH + 19}"


# --- cleanup: rooms must not pile up -----------------------------------------


def test_last_person_leaving_deletes_private_room_not_main(reg):
    room = reg.create_room()
    reg.join(room, "device-aaaa", "Asha")
    assert reg.leave(room, "device-aaaa").name == "Asha"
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
    assert reg.sweep() == {}
    clock.t += 1
    removed = reg.sweep()
    assert [p.name for p in removed[room.code]] == ["Ben"]
    assert list(room.participants) == ["device-aaaa"]


def test_sweep_deletes_abandoned_rooms(reg, clock):
    unused = reg.create_room()
    deserted = reg.create_room()
    reg.join(deserted, "device-aaaa", "Asha")
    reg.disconnect(deserted, "device-aaaa")

    clock.t += RECONNECT_GRACE_MS + 1
    assert deserted.code not in reg.sweep()
    assert reg.get(deserted.code) is None
    assert reg.get(unused.code) is unused  # nobody has joined yet, give them time

    clock.t += EMPTY_ROOM_TTL_MS
    reg.sweep()
    assert reg.get(unused.code) is None
    assert reg.get(MAIN_CODE) is not None


def test_many_abandoned_rooms_all_get_cleaned_up(reg, clock):
    for _ in range(200):
        room = reg.create_room()
        reg.join(room, "device-aaaa", "Asha")
        reg.disconnect(room, "device-aaaa")
    for _ in range(100):
        reg.create_room()
    clock.t += EMPTY_ROOM_TTL_MS + 1
    reg.sweep()
    assert list(reg.rooms) == [MAIN_CODE]


# --- restore after a server restart -------------------------------------------


def test_restore_room_keeps_a_sane_timer(reg, clock):
    week = 7 * 24 * 3_600_000
    assert reg.restore_room("ABCDEF", clock.t - 60_000).cycle_start == clock.t - 60_000
    assert reg.restore_room("ABCDEG", clock.t + 3_600_000).cycle_start == clock.t  # future: reset
    assert reg.restore_room("ABCDEH", clock.t - week - 1).cycle_start == clock.t  # ancient: reset
    assert reg.restore_room("ABCDEJ", "soon").cycle_start == clock.t
    assert reg.restore_room("ABCDEK", -1).cycle_start is None  # was still waiting
    custom = reg.restore_room("ABCDEM", clock.t, 50, 10)
    assert (custom.focus_ms, custom.break_ms) == (50 * 60_000, 10 * 60_000)
    existing = reg.create_room()
    assert reg.restore_room(existing.code, 0) is existing
    assert reg.restore_room("MAIN", 0) is reg.get("MAIN")
    assert reg.restore_room("abc", 0) is None


# --- input cleaning -------------------------------------------------------------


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
