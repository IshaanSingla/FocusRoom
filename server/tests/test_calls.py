import base64
import hashlib
import hmac
import json

import pytest
from fastapi.testclient import TestClient

from app import main
from app.livekit_token import make_token
from app.rooms import RING_TIMEOUT_MS, Registry

from .test_rooms import Clock


# --- token ---------------------------------------------------------------------


def decode(token: str, secret: str) -> dict:
    header, claims, signature = token.split(".")
    expected = hmac.new(secret.encode(), f"{header}.{claims}".encode(), hashlib.sha256).digest()
    assert base64.urlsafe_b64decode(signature + "==") == expected, "bad signature"
    return json.loads(base64.urlsafe_b64decode(claims + "=="))


def test_token_is_a_signed_pass_for_one_room():
    token = make_token("key", "s3cret", identity="device-aaaa", name="Asha", room="fr-K7P2QX-ab12", now=1_000)
    claims = decode(token, "s3cret")
    assert claims["iss"] == "key" and claims["sub"] == "device-aaaa" and claims["name"] == "Asha"
    assert claims["video"] == {
        "room": "fr-K7P2QX-ab12",
        "roomJoin": True,
        "canPublish": True,
        "canSubscribe": True,
        "canPublishData": True,
    }
    assert claims["nbf"] < 1_000 < claims["exp"]
    with pytest.raises(AssertionError):
        decode(token, "wrong-secret")


# --- call state ------------------------------------------------------------------


@pytest.fixture
def clock():
    return Clock()


@pytest.fixture
def reg(clock):
    return Registry(clock)


def room_with(reg, *names):
    room = reg.create_room()
    for n in names:
        reg.join(room, f"device-{n.lower():0<4}", n)
    return room


def pid(name):
    return f"device-{name.lower():0<4}"


def test_call_rings_answers_and_ends(reg):
    room = room_with(reg, "Asha", "Ben", "Cy")
    call = reg.start_call(room, pid("Asha"), video=True)
    assert call.video and call.joined == {pid("Asha")} and not call.answered
    assert reg.start_call(room, pid("Ben"), video=False) is None  # one call at a time
    assert reg.join_call(room, pid("Ben"))
    assert call.answered
    assert reg.decline_call(room, pid("Cy"))
    assert not reg.decline_call(room, pid("Cy"))  # once is enough
    assert reg.leave_call(room, pid("Asha"))  # caller hangs up: Ben alone, so it's over
    assert room.call is None


def test_no_calls_in_the_main_room(reg):
    main_room = reg.get("MAIN")
    reg.join(main_room, pid("Asha"), "Asha")
    assert reg.start_call(main_room, pid("Asha"), video=False) is None


def test_unanswered_call_stops_ringing(reg, clock):
    room = room_with(reg, "Asha", "Ben")
    reg.start_call(room, pid("Asha"), video=False)
    clock.t += RING_TIMEOUT_MS
    assert reg.sweep_calls() == []
    clock.t += 1
    [(swept_room, missed)] = reg.sweep_calls()
    assert swept_room is room and missed.by_name == "Asha" and room.call is None


def test_answered_call_is_never_swept(reg, clock):
    room = room_with(reg, "Asha", "Ben")
    reg.start_call(room, pid("Asha"), video=False)
    reg.join_call(room, pid("Ben"))
    clock.t += 3_600_000
    assert reg.sweep_calls() == []


def test_leaving_the_room_hangs_up(reg):
    room = room_with(reg, "Asha", "Ben")
    reg.start_call(room, pid("Asha"), video=False)
    reg.leave(room, pid("Asha"))
    assert room.call is None


def test_each_call_gets_its_own_livekit_room(reg):
    room = room_with(reg, "Asha")
    reg.start_call(room, pid("Asha"), video=False)
    first = room.call_room_name
    reg.leave_call(room, pid("Asha"))
    reg.start_call(room, pid("Asha"), video=False)
    assert first != room.call_room_name and room.code in first


# --- over the socket ---------------------------------------------------------------


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setattr(main, "registry", Registry())
    monkeypatch.setattr(main, "connections", {})
    monkeypatch.setattr(main, "last_cheer", {})
    monkeypatch.setattr(main, "LIVEKIT_URL", "wss://example.livekit.cloud")
    monkeypatch.setattr(main, "LIVEKIT_API_KEY", "key")
    monkeypatch.setattr(main, "LIVEKIT_API_SECRET", "s3cret")
    with TestClient(main.app) as c:
        yield c


def hello(p, name):
    return {"type": "hello", "id": p, "name": name}


def skip_until(ws, predicate):
    for _ in range(10):
        msg = ws.receive_json()
        if predicate(msg):
            return msg
    raise AssertionError("expected message never came")


def test_full_call_over_the_socket(client):
    code = client.post("/rooms").json()["code"]
    with client.websocket_connect(f"/ws/{code}") as asha, client.websocket_connect(f"/ws/{code}") as ben:
        asha.send_json(hello("device-asha", "Asha"))
        room = asha.receive_json()["room"]
        assert room["calls"] is True and room["call_url"] is None  # in-app calls replace the Jitsi link
        ben.send_json(hello("device-ben0", "Ben"))
        ben.receive_json()

        asha.send_json({"type": "call_start", "video": True})
        pass_ = skip_until(asha, lambda m: m["type"] == "call_token")
        assert pass_["url"] == "wss://example.livekit.cloud"
        assert decode(pass_["token"], "s3cret")["video"]["room"] == f"fr-{code}-{pass_['call_id']}"

        ringing = skip_until(ben, lambda m: m.get("kind") == "call_started")
        assert ringing["name"] == "Asha"
        call = skip_until(ben, lambda m: m["type"] == "room")["room"]["call"]
        assert (call["by_name"], call["video"], call["joined"]) == ("Asha", True, ["device-asha"])

        ben.send_json({"type": "call_join"})
        ben_pass = skip_until(ben, lambda m: m["type"] == "call_token")
        assert decode(ben_pass["token"], "s3cret")["sub"] == "device-ben0"
        assert ben_pass["call_id"] == pass_["call_id"]

        asha.send_json({"type": "call_leave"})
        ben.send_json({"type": "call_leave"})
        ended = skip_until(asha, lambda m: m.get("kind") == "call_ended")
        assert ended["name"] == "Asha"
        assert skip_until(asha, lambda m: m["type"] == "room")["room"]["call"] is None


def test_decline_tells_the_caller(client):
    code = client.post("/rooms").json()["code"]
    with client.websocket_connect(f"/ws/{code}") as asha, client.websocket_connect(f"/ws/{code}") as ben:
        asha.send_json(hello("device-asha", "Asha"))
        asha.receive_json()
        ben.send_json(hello("device-ben0", "Ben"))
        ben.receive_json()
        asha.send_json({"type": "call_start", "video": False})
        skip_until(ben, lambda m: m.get("kind") == "call_started")
        ben.send_json({"type": "call_decline"})
        declined = skip_until(asha, lambda m: m.get("kind") == "call_declined")
        assert declined["name"] == "Ben"


def test_nobody_outside_the_room_gets_a_pass(client):
    code = client.post("/rooms").json()["code"]
    other = client.post("/rooms").json()["code"]
    with client.websocket_connect(f"/ws/{code}") as asha, client.websocket_connect(f"/ws/{other}") as eve:
        asha.send_json(hello("device-asha", "Asha"))
        asha.receive_json()
        eve.send_json(hello("device-eve0", "Eve"))
        eve.receive_json()
        asha.send_json({"type": "call_start", "video": False})
        skip_until(asha, lambda m: m["type"] == "call_token")
        eve.send_json({"type": "call_join"})  # no call in *her* room
        eve.send_json({"type": "ping"})
        assert eve.receive_json()["type"] == "pong"


def test_without_livekit_keys_rooms_keep_the_jitsi_link(client, monkeypatch):
    monkeypatch.setattr(main, "LIVEKIT_API_SECRET", "")
    code = client.post("/rooms").json()["code"]
    with client.websocket_connect(f"/ws/{code}") as asha:
        asha.send_json(hello("device-asha", "Asha"))
        room = asha.receive_json()["room"]
        assert room["calls"] is False and room["call_url"].startswith(main.JITSI_BASE)
        asha.send_json({"type": "call_start"})
        asha.send_json({"type": "ping"})
        assert asha.receive_json()["type"] == "pong"  # ignored, no token


def test_answered_call_ends_when_only_one_person_is_left(reg, clock):
    room = room_with(reg, "Asha", "Ben", "Cy")
    reg.start_call(room, pid("Asha"), video=False)
    reg.join_call(room, pid("Ben"))
    reg.join_call(room, pid("Cy"))
    assert not reg.leave_call(room, pid("Cy"))  # Asha and Ben still talking
    assert reg.leave_call(room, pid("Ben"))  # Asha alone: the call is over
    assert room.call is None
    clock.t += RING_TIMEOUT_MS + 1
    assert reg.sweep_calls() == []  # and it's never reported as "missed"


def test_caller_can_hang_up_before_anyone_answers(reg):
    room = room_with(reg, "Asha", "Ben")
    reg.start_call(room, pid("Asha"), video=False)
    assert reg.leave_call(room, pid("Asha"))
    assert room.call is None
