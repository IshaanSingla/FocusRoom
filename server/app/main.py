"""FocusRoom server: rooms, presence and a shared focus timer over WebSockets.

Protocol (JSON text frames):

client → server
  {"type": "hello", "id": "<device uuid>", "name": "...", "goal": "...", "estimate_min": 30,
   "started_at"?: ms,
   "restore_cycle_start"?: ms | -1, "restore_focus_min"?: 25, "restore_break_min"?: 5}
      Must be the first message, within HELLO_TIMEOUT_S. started_at is when the person
      started their task (for progress bars). The restore_* fields are sent by apps
      reconnecting to a private room: if the server restarted and lost the room, it is
      re-created with the same timer instead of kicking everyone out (-1 = still waiting).
  {"type": "update", "goal"?: "...", "estimate_min"?: 30, "status"?: "focusing" | "done"}
  {"type": "cheer", "to": "<participant id>", "emoji"?: "👏" | "🔥" | "💪" | "☕"}
  {"type": "note", "text": "Finished Q1 and Q2"}      one-line update for the room feed
  {"type": "start"}                                    host starts a waiting private room
  {"type": "timer", "focus_min": 50, "break_min": 10}  host changes lengths while waiting
  {"type": "call_start", "video": true}                ring everyone in a private room
  {"type": "call_join"} / {"type": "call_decline"} / {"type": "call_leave"}
  {"type": "ping"}
  {"type": "leave"}

server → client
  {"type": "welcome", "you": "<id>", "room": {...}, "server_now": ms}
  {"type": "room", "room": {...}, "server_now": ms}          whenever the room changes
  {"type": "event", "kind": "joined" | "left" | "done" | "started" | "timer",
   "id": "<participant id>", "name": "...", "server_now": ms}
  {"type": "cheer", "from": id, "from_name": "...", "to": id, "to_name": "...", "emoji": "👏", "server_now": ms}
  {"type": "call_token", "call_id": "...", "url": "wss://…", "token": "<jwt>"}  your pass into the call
  events also include "call_declined" (to the caller), "call_ended", "call_missed"
  room.call is {"id", "by", "by_name", "video", "started_at", "joined": [...], "declined": [...]} or null;
  room.calls says whether in-app calls are available in this room.
  {"type": "pong", "server_now": ms}
  {"type": "error", "code": "...", "message": "..."}

Room state lives in memory: it's live presence, so losing it on a restart only
means everyone's app reconnects and rejoins (the app does that automatically).
Nothing piles up: a private room is deleted when its last person leaves or is
swept, unused rooms expire after 30 minutes, and each feed keeps 30 notes.
"""

from __future__ import annotations

import asyncio
import contextlib
import json
import logging
import os
from contextlib import asynccontextmanager

from fastapi import FastAPI, HTTPException, WebSocket, WebSocketDisconnect
from pydantic import BaseModel
from starlette.websockets import WebSocketState

from .livekit_token import make_token
from .rooms import (
    MAIN_CODE,
    NAME_MAX,
    PARTICIPANT_ID,
    REACTIONS,
    Registry,
    Room,
    RoomFull,
    TooManyRooms,
    clean_text,
)

log = logging.getLogger("focusroom")

HELLO_TIMEOUT_S = 10
SWEEP_INTERVAL_S = 15
CHEER_COOLDOWN_MS = 1_000
MAX_MESSAGE_CHARS = 2_000

# Video/voice calls for private rooms run on a public Jitsi server; the app only
# opens the link. meet.jit.si makes the first person log in, this one doesn't.
JITSI_BASE = os.environ.get("JITSI_BASE", "https://meet.ffmuc.net").rstrip("/")

# In-app calls (LiveKit). Set these three on the host (Render → Environment). Without
# them, private rooms fall back to the Jitsi link above.
LIVEKIT_URL = os.environ.get("LIVEKIT_URL", "")
LIVEKIT_API_KEY = os.environ.get("LIVEKIT_API_KEY", "")
LIVEKIT_API_SECRET = os.environ.get("LIVEKIT_API_SECRET", "")


def calls_enabled() -> bool:
    return bool(LIVEKIT_URL and LIVEKIT_API_KEY and LIVEKIT_API_SECRET)


# Close codes in the 4000–4999 range are application-defined.
CLOSE_REPLACED = 4000
CLOSE_BAD_HELLO = 4400
CLOSE_ROOM_NOT_FOUND = 4404
CLOSE_ROOM_FULL = 4409

registry = Registry()
# room code → participant id → that participant's live socket
connections: dict[str, dict[str, WebSocket]] = {}
last_cheer: dict[str, int] = {}


async def send(ws: WebSocket, message: dict) -> None:
    if ws.application_state != WebSocketState.CONNECTED:
        return
    with contextlib.suppress(Exception):  # a dead socket is cleaned up by its own receive loop
        await ws.send_json(message)


async def broadcast(room: Room, message: dict, *, skip: str | None = None) -> None:
    for pid, ws in list(connections.get(room.code, {}).items()):
        if pid != skip:
            await send(ws, message)


def snapshot(room: Room) -> dict:
    in_app = calls_enabled() and not room.permanent
    snap = room.snapshot(registry.clock(), None if in_app else JITSI_BASE)
    snap["calls"] = in_app
    return snap


async def send_call_token(room: Room, pid: str, ws: WebSocket) -> None:
    person = room.participants[pid]
    token = make_token(
        LIVEKIT_API_KEY, LIVEKIT_API_SECRET, identity=pid, name=person.name, room=room.call_room_name
    )
    await send(ws, {"type": "call_token", "call_id": room.call.id, "url": LIVEKIT_URL, "token": token})


def room_message(room: Room) -> dict:
    return {"type": "room", "room": snapshot(room), "server_now": registry.clock()}


def event_message(kind: str, pid: str, name: str) -> dict:
    return {"type": "event", "kind": kind, "id": pid, "name": name, "server_now": registry.clock()}


async def sweeper() -> None:
    while True:
        await asyncio.sleep(SWEEP_INTERVAL_S)
        for code, gone in registry.sweep().items():
            room = registry.get(code)
            if room is None:
                continue
            for person in gone:
                await broadcast(room, event_message("left", person.id, person.name))
            await broadcast(room, room_message(room))
        for room, call in registry.sweep_calls():
            await broadcast(room, event_message("call_missed", call.by, call.by_name))
            await broadcast(room, room_message(room))
        for code in list(connections):
            if code not in registry.rooms and not connections[code]:
                del connections[code]


@asynccontextmanager
async def lifespan(_: FastAPI):
    task = asyncio.create_task(sweeper())
    try:
        yield
    finally:
        task.cancel()


app = FastAPI(title="FocusRoom", lifespan=lifespan)


class NewRoom(BaseModel):
    focus_min: int | None = None
    break_min: int | None = None


@app.get("/health")
def health() -> dict:
    return {"ok": True, "rooms": len(registry.rooms), "server_now": registry.clock()}


@app.post("/rooms", status_code=201)
def create_room(body: NewRoom | None = None) -> dict:
    try:
        room = registry.create_room(body.focus_min if body else None, body.break_min if body else None)
    except TooManyRooms:
        raise HTTPException(503, "Too many rooms right now, try again later")
    return {"code": room.code, "focus_ms": room.focus_ms, "break_ms": room.break_ms}


@app.get("/rooms/{code}")
def room_info(code: str) -> dict:
    room = registry.get(code)
    if room is None:
        raise HTTPException(404, "No room with that code")
    connected = sum(1 for p in room.participants.values() if p.connected)
    return {"code": room.code, "people": connected, "focus_ms": room.focus_ms, "break_ms": room.break_ms}


async def read_json(ws: WebSocket) -> dict | None:
    """Next message as a dict, or None if it wasn't valid JSON (connection stays open)."""
    text = await ws.receive_text()
    if len(text) > MAX_MESSAGE_CHARS:
        return None
    try:
        data = json.loads(text)
    except ValueError:
        return None
    return data if isinstance(data, dict) else None


async def reject(ws: WebSocket, code: int, error: str, message: str) -> None:
    await send(ws, {"type": "error", "code": error, "message": message})
    with contextlib.suppress(Exception):
        await ws.close(code)


@app.websocket("/ws/{code}")
async def room_socket(ws: WebSocket, code: str) -> None:
    await ws.accept()
    try:
        hello = await asyncio.wait_for(read_json(ws), HELLO_TIMEOUT_S)
    except (asyncio.TimeoutError, WebSocketDisconnect):
        with contextlib.suppress(Exception):
            await ws.close(CLOSE_BAD_HELLO)
        return
    pid = hello.get("id") if hello else None
    name = clean_text(hello.get("name"), NAME_MAX) if hello else ""
    if not hello or hello.get("type") != "hello" or not isinstance(pid, str) or not PARTICIPANT_ID.match(pid) or not name:
        await reject(ws, CLOSE_BAD_HELLO, "bad_hello", "First message must be a hello with an id and a name")
        return

    room = registry.get(code)
    if room is None and "restore_cycle_start" in hello:
        room = registry.restore_room(
            code, hello["restore_cycle_start"], hello.get("restore_focus_min"), hello.get("restore_break_min")
        )
    if room is None:
        await reject(ws, CLOSE_ROOM_NOT_FOUND, "room_not_found", "No room with that code")
        return
    try:
        _, is_new = registry.join(room, pid, name, hello.get("goal", ""), hello.get("estimate_min"), hello.get("started_at"))
    except RoomFull:
        await reject(ws, CLOSE_ROOM_FULL, "room_full", "This room is full")
        return

    room_connections = connections.setdefault(room.code, {})
    previous = room_connections.get(pid)
    room_connections[pid] = ws
    if previous is not None:
        await reject(previous, CLOSE_REPLACED, "replaced", "You joined from somewhere else")

    now = registry.clock()
    await send(ws, {"type": "welcome", "you": pid, "room": snapshot(room), "server_now": now})
    if is_new:
        await broadcast(room, event_message("joined", pid, name), skip=pid)
    await broadcast(room, room_message(room), skip=pid)

    try:
        while True:
            message = await read_json(ws)
            if message is None:
                await send(ws, {"type": "error", "code": "bad_message", "message": "Messages must be JSON objects"})
                continue
            if not await handle(room, pid, ws, message):
                break
    except WebSocketDisconnect:
        pass
    except Exception:  # never let one bad client take the handler down silently
        log.exception("socket handler failed for %s in %s", pid, room.code)
    finally:
        await on_socket_closed(room, pid, ws)


async def handle(room: Room, pid: str, ws: WebSocket, message: dict) -> bool:
    """Process one message. Returns False when the person left on purpose."""
    kind = message.get("type")
    me = room.participants.get(pid)
    if me is None:
        return False  # removed meanwhile (e.g. swept); the app will reconnect and rejoin
    if kind == "ping":
        await send(ws, {"type": "pong", "server_now": registry.clock()})
    elif kind == "update":
        changed, became_done = registry.update(room, pid, message)
        if became_done:
            await broadcast(room, event_message("done", pid, me.name))
        if changed:
            await broadcast(room, room_message(room))
    elif kind == "cheer":
        await handle_cheer(room, pid, message.get("to"), message.get("emoji"))
    elif kind == "note":
        if registry.add_note(room, pid, message.get("text")) is not None:
            await broadcast(room, room_message(room))
    elif kind == "start":
        if registry.start(room, pid):
            await broadcast(room, event_message("started", pid, me.name))
            await broadcast(room, room_message(room))
    elif kind == "timer":
        if registry.set_timer(room, pid, message.get("focus_min"), message.get("break_min")):
            await broadcast(room, event_message("timer", pid, me.name))
            await broadcast(room, room_message(room))
    elif kind == "call_start":
        if calls_enabled() and registry.start_call(room, pid, message.get("video")):
            await send_call_token(room, pid, ws)
            await broadcast(room, event_message("call_started", pid, me.name), skip=pid)
            await broadcast(room, room_message(room))
    elif kind == "call_join":
        if calls_enabled() and registry.join_call(room, pid):
            await send_call_token(room, pid, ws)
            await broadcast(room, room_message(room))
    elif kind == "call_decline":
        call = room.call
        if call is not None and registry.decline_call(room, pid):
            await broadcast(room, event_message("call_declined", pid, me.name))
            await broadcast(room, room_message(room))
    elif kind == "call_leave":
        call = room.call
        if registry.leave_call(room, pid):
            await broadcast(room, event_message("call_ended", call.by, call.by_name))
        if call is not None:
            await broadcast(room, room_message(room))
    elif kind == "leave":
        call = room.call
        registry.leave(room, pid)  # also hangs up
        if room.code in registry.rooms:
            if call is not None and room.call is None:
                await broadcast(room, event_message("call_ended", call.by, call.by_name), skip=pid)
            await broadcast(room, event_message("left", pid, me.name), skip=pid)
        return False
    else:
        await send(ws, {"type": "error", "code": "unknown_type", "message": f"Unknown message type: {kind!r}"})
    return True


async def handle_cheer(room: Room, pid: str, target: object, emoji: object) -> None:
    sender = room.participants.get(pid)
    receiver = room.participants.get(target) if isinstance(target, str) else None
    if sender is None or receiver is None or receiver.id == pid:
        return
    now = registry.clock()
    if now - last_cheer.get(pid, 0) < CHEER_COOLDOWN_MS:
        return
    last_cheer[pid] = now
    receiver.cheers += 1
    await broadcast(
        room,
        {
            "type": "cheer",
            "from": pid,
            "from_name": sender.name,
            "to": receiver.id,
            "to_name": receiver.name,
            "emoji": emoji if emoji in REACTIONS else REACTIONS[0],
            "server_now": now,
        },
    )
    await broadcast(room, room_message(room))


async def on_socket_closed(room: Room, pid: str, ws: WebSocket) -> None:
    room_connections = connections.get(room.code, {})
    if room_connections.get(pid) is not ws:
        return  # this socket was replaced by a newer one for the same person
    del room_connections[pid]
    last_cheer.pop(pid, None)
    if not room_connections:
        connections.pop(room.code, None)
    changed = pid not in room.participants or registry.disconnect(room, pid)
    if room.code in registry.rooms and changed:
        await broadcast(room, room_message(room))
    with contextlib.suppress(Exception):
        await ws.close()


__all__ = ["app", "registry", "connections", "MAIN_CODE"]
