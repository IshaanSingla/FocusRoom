import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from app import main
from app.rooms import Registry


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setattr(main, "registry", Registry())
    monkeypatch.setattr(main, "connections", {})
    monkeypatch.setattr(main, "last_cheer", {})
    with TestClient(main.app) as c:
        yield c


def hello(pid, name, goal="", estimate=None):
    return {"type": "hello", "id": pid, "name": name, "goal": goal, "estimate_min": estimate}


def names(room):
    return [p["name"] for p in room["participants"]]


def test_health(client):
    body = client.get("/health").json()
    assert body["ok"] is True and body["rooms"] == 1


def test_create_and_look_up_room(client):
    code = client.post("/rooms").json()["code"]
    assert client.get(f"/rooms/{code.lower()}").json() == {"code": code, "people": 0}
    assert client.get("/rooms/NOPE99").status_code == 404


def test_unknown_room_is_rejected(client):
    with client.websocket_connect("/ws/NOPE99") as ws:
        ws.send_json(hello("device-aaaa", "Asha"))
        assert ws.receive_json()["code"] == "room_not_found"
        with pytest.raises(WebSocketDisconnect) as closed:
            ws.receive_json()
        assert closed.value.code == main.CLOSE_ROOM_NOT_FOUND


@pytest.mark.parametrize(
    "first",
    [
        {"type": "update"},
        {"type": "hello", "id": "short", "name": "Asha"},
        {"type": "hello", "id": "device-aaaa", "name": "   "},
        {"type": "hello", "id": "../../etc/passwd", "name": "x"},
    ],
)
def test_bad_hello_is_rejected(client, first):
    with client.websocket_connect("/ws/MAIN") as ws:
        ws.send_json(first)
        assert ws.receive_json()["code"] == "bad_hello"


def test_two_people_see_each_other_and_updates(client):
    with client.websocket_connect("/ws/MAIN") as a:
        a.send_json(hello("device-aaaa", "Asha", "Essay", 40))
        welcome = a.receive_json()
        assert welcome["type"] == "welcome" and welcome["you"] == "device-aaaa"
        assert names(welcome["room"]) == ["Asha"]
        assert welcome["room"]["phase"] in ("focus", "break")

        with client.websocket_connect("/ws/main") as b:  # lower-case code works too
            b.send_json(hello("device-bbbb", "Ben"))
            assert names(b.receive_json()["room"]) == ["Asha", "Ben"]
            assert names(a.receive_json()["room"]) == ["Asha", "Ben"]

            b.send_json({"type": "update", "goal": "Maths sheet", "estimate_min": 25, "status": "done"})
            for ws in (a, b):
                ben = ws.receive_json()["room"]["participants"][1]
                assert (ben["goal"], ben["estimate_min"], ben["status"]) == ("Maths sheet", 25, "done")

        # Ben's socket closed: he stays in the list as disconnected (grace period).
        room = a.receive_json()["room"]
        assert [p["connected"] for p in room["participants"]] == [True, False]


def test_cheer_reaches_everyone_and_is_rate_limited(client):
    with client.websocket_connect("/ws/MAIN") as a, client.websocket_connect("/ws/MAIN") as b:
        a.send_json(hello("device-aaaa", "Asha"))
        a.receive_json()
        b.send_json(hello("device-bbbb", "Ben"))
        b.receive_json()
        a.receive_json()

        b.send_json({"type": "cheer", "to": "device-aaaa"})
        for ws in (a, b):
            cheer = ws.receive_json()
            assert (cheer["type"], cheer["from_name"], cheer["to_name"]) == ("cheer", "Ben", "Asha")
            assert ws.receive_json()["room"]["participants"][0]["cheers"] == 1

        # Spamming within a second, cheering yourself or a stranger: ignored.
        b.send_json({"type": "cheer", "to": "device-aaaa"})
        b.send_json({"type": "cheer", "to": "device-bbbb"})
        b.send_json({"type": "cheer", "to": "device-zzzz"})
        b.send_json({"type": "ping"})
        assert b.receive_json()["type"] == "pong"


def test_leave_removes_you_and_deletes_empty_private_room(client):
    code = client.post("/rooms").json()["code"]
    with client.websocket_connect(f"/ws/{code}") as a:
        a.send_json(hello("device-aaaa", "Asha"))
        a.receive_json()
        a.send_json({"type": "leave"})
    assert client.get(f"/rooms/{code}").status_code == 404


def test_reconnecting_replaces_the_old_socket(client):
    with client.websocket_connect("/ws/MAIN") as old:
        old.send_json(hello("device-aaaa", "Asha"))
        old.receive_json()
        with client.websocket_connect("/ws/MAIN") as new:
            new.send_json(hello("device-aaaa", "Asha", "new goal"))
            welcome = new.receive_json()
            assert names(welcome["room"]) == ["Asha"]
            assert old.receive_json()["code"] == "replaced"
            # The old socket closing must not mark the new one as disconnected.
            new.send_json({"type": "ping"})
            assert new.receive_json()["type"] == "pong"
            assert main.registry.get("MAIN").participants["device-aaaa"].connected


def test_garbage_messages_do_not_kill_the_connection(client):
    with client.websocket_connect("/ws/MAIN") as ws:
        ws.send_json(hello("device-aaaa", "Asha"))
        ws.receive_json()
        ws.send_text("not json")
        assert ws.receive_json()["code"] == "bad_message"
        ws.send_text("[1, 2]")
        assert ws.receive_json()["code"] == "bad_message"
        ws.send_text("x" * 5000)
        assert ws.receive_json()["code"] == "bad_message"
        ws.send_json({"type": "dance"})
        assert ws.receive_json()["code"] == "unknown_type"
        ws.send_json({"type": "ping"})
        assert ws.receive_json()["type"] == "pong"


def test_reconnect_after_server_restart_restores_private_room(client, monkeypatch):
    code = client.post("/rooms").json()["code"]
    cycle_start = main.registry.get(code).cycle_start
    monkeypatch.setattr(main, "registry", Registry())  # the server restarted: rooms are gone
    with client.websocket_connect(f"/ws/{code}") as ws:
        ws.send_json({**hello("device-aaaa", "Asha"), "restore_cycle_start": cycle_start})
        welcome = ws.receive_json()
        assert welcome["type"] == "welcome"
        assert welcome["room"]["code"] == code and welcome["room"]["cycle_start"] == cycle_start


def test_restore_never_invents_rooms_from_bad_codes(client):
    for bad in ("NOPE9", "OOOOOO", "ABC-12"):
        with client.websocket_connect(f"/ws/{bad}") as ws:
            ws.send_json({**hello("device-aaaa", "Asha"), "restore_cycle_start": 0})
            assert ws.receive_json()["code"] == "room_not_found"
