"""FocusRoom server: rooms, presence and a shared focus timer over WebSockets.

Protocol (JSON text frames):

client → server
  {"type": "hello", "id": "<device uuid>", "name": "...", "goal": "...", "estimate_min": 30,
   "restore_cycle_start"?: ms}
      must be the first message, within HELLO_TIMEOUT_S. restore_cycle_start is sent
      by apps reconnecting to a private room: if the server restarted and lost the
      room, it is re-created with the same timer instead of kicking everyone out.
  {"type": "update", "goal"?: "...", "estimate_min"?: 30, "status"?: "focusing" | "done"}
  {"type": "cheer", "to": "<participant id>"}
  {"type": "ping"}
  {"type": "leave"}

server → client
  {"type": "welcome", "you": "<id>", "room": {...}, "server_now": ms}
  {"type": "room", "room": {...}, "server_now": ms}          whenever the room changes
  {"type": "cheer", "from": id, "from_name": "...", "to": id, "to_name": "...", "server_now": ms}
  {"type": "pong", "server_now": ms}
  {"type": "error", "code": "...", "message": "..."}

Room state lives in memory: it's live presence, so losing it on a restart only
means everyone's app reconnects and rejoins (the app does that automatically).
"""

from __future__ import annotations

import asyncio
import contextlib
import json
import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI, HTTPException, WebSocket, WebSocketDisconnect
from starlette.websockets import WebSocketState

from .rooms import (
    MAIN_CODE,
    NAME_MAX,
    PARTICIPANT_ID,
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


def room_message(room: Room) -> dict:
    now = registry.clock()
    return {"type": "room", "room": room.snapshot(now), "server_now": now}


async def sweeper() -> None:
    while True:
        await asyncio.sleep(SWEEP_INTERVAL_S)
        for code in registry.sweep():
            room = registry.get(code)
            if room is not None:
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


@app.get("/health")
def health() -> dict:
    return {"ok": True, "rooms": len(registry.rooms), "server_now": registry.clock()}


@app.post("/rooms", status_code=201)
def create_room() -> dict:
    try:
        room = registry.create_room()
    except TooManyRooms:
        raise HTTPException(503, "Too many rooms right now, try again later")
    return {"code": room.code}


@app.get("/rooms/{code}")
def room_info(code: str) -> dict:
    room = registry.get(code)
    if room is None:
        raise HTTPException(404, "No room with that code")
    connected = sum(1 for p in room.participants.values() if p.connected)
    return {"code": room.code, "people": connected}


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
        room = registry.restore_room(code, hello["restore_cycle_start"])
    if room is None:
        await reject(ws, CLOSE_ROOM_NOT_FOUND, "room_not_found", "No room with that code")
        return
    try:
        registry.join(room, pid, name, hello.get("goal", ""), hello.get("estimate_min"))
    except RoomFull:
        await reject(ws, CLOSE_ROOM_FULL, "room_full", "This room is full")
        return

    room_connections = connections.setdefault(room.code, {})
    previous = room_connections.get(pid)
    room_connections[pid] = ws
    if previous is not None:
        await reject(previous, CLOSE_REPLACED, "replaced", "You joined from somewhere else")

    now = registry.clock()
    await send(ws, {"type": "welcome", "you": pid, "room": room.snapshot(now), "server_now": now})
    await broadcast(room, room_message(room), skip=pid)

    try:
        while True:
            message = await read_json(ws)
            if message is None:
                await send(ws, {"type": "error", "code": "bad_message", "message": "Messages must be JSON objects"})
                continue
            kind = message.get("type")
            if kind == "ping":
                await send(ws, {"type": "pong", "server_now": registry.clock()})
            elif kind == "update":
                if registry.update(room, pid, message):
                    await broadcast(room, room_message(room))
            elif kind == "cheer":
                await handle_cheer(room, pid, message.get("to"))
            elif kind == "leave":
                registry.leave(room, pid)
                break
            else:
                await send(ws, {"type": "error", "code": "unknown_type", "message": f"Unknown message type: {kind!r}"})
    except WebSocketDisconnect:
        pass
    except Exception:  # never let one bad client take the handler down silently
        log.exception("socket handler failed for %s in %s", pid, room.code)
    finally:
        await on_socket_closed(room, pid, ws)


async def handle_cheer(room: Room, pid: str, target: object) -> None:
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
