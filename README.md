# FocusRoom

**Body doubling for ADHD.** Starting a task is often the hardest part with ADHD. Working
next to someone else, even a stranger online, makes it easier. FocusRoom puts you in
a room with other people who are working too: everyone shares one timer (25 minutes of
focus, 5 of break) and can see each other's goals. No camera, no chat.

It also trains **time blindness**: before each session you guess how long your task will
take; afterwards you see how long it really took. Over time the app learns your pattern
("tasks usually take you 1.6× your guess") and suggests a corrected estimate next time.

Part of a set of ADHD helper apps, alongside Bionic Reader (reading) and ImpulseGuard
(impulse spending).

## Features

- **Main room**: open to everyone, focus blocks line up with the clock (:00–:25, :30–:55).
- **Private rooms**: create one, share its 6-character code with friends.
- **Live presence**: who's here, what they're working on, focusing / done / away.
- **Reactions 👏 🔥 💪 ☕**: a tap of encouragement for someone in your room.
- **Room moments**: "Priya joined 👋", "Priya finished her task 🎉" pop up with a small buzz.
- **Live progress**: everyone's bar of time spent against their own guess ("18 of 30 min").
- **Break check-ins**: when a break starts, everyone is asked "What did you get done?" and
  the answers appear in the room's update feed.
- **Private rooms you control**: pick the timer (25/5, 50/10, 15/3, 90/15 or custom), and
  the timer waits until the host taps **Start together**.
- **Voice and video calls** in private rooms, through a free Jitsi call made just for that
  room (no account needed). The main room has no calls: it's strangers.
- **Shared timer** in the app and in a notification, with a buzz when focus turns into a
  break and back. Works with the screen off.
- **Check-in**: done / partly / not yet, guessed vs actual time.
- **History and time-sense pattern**, stored only on your phone.

## How it works

```
Android app (Kotlin, Jetpack Compose)          Server (Python, FastAPI)
┌───────────────────────────────┐   HTTPS   ┌──────────────────────────┐
│ Home / Goal / Room / Check-in │──────────▶│ POST /rooms  GET /rooms/x │
│ RoomClient (OkHttp WebSocket) │◀────────▶ │ WS /ws/{code}             │
│ FocusService (foreground)     │   WSS     │ Registry (in memory)      │
│ Room DB: your history         │           └──────────────────────────┘
└───────────────────────────────┘
```

**The timer never ticks on the server.** A room stores only `cycle_start`; every phone
computes the phase and time left from that and the current time (corrected by the
server's clock in each message). So everyone sees the same countdown, even after joining
late, reconnecting, or missing messages.

**Nothing piles up.** Rooms live only in memory. A private room is deleted when its last
person leaves (or 90 s after everyone's connection drops), rooms nobody joined expire
after 30 minutes, and each feed keeps its last 30 updates.

**Presence is in memory.** It's live data, so a server restart only means apps reconnect.
Apps reconnect automatically (1, 2, 4, 8, 15 s backoff), and someone whose connection
drops stays in the list as "away" for 90 seconds. If the server restarted, a reconnecting
app sends the room's timer start so private rooms are rebuilt with the same timer.

The protocol is documented at the top of [`server/app/main.py`](server/app/main.py).

## Run it

### Server (your laptop)

```bash
cd server
uv venv --python 3.12 .venv && uv pip install -p .venv -r requirements-dev.txt
.venv/bin/python -m pytest -q          # 54 tests
.venv/bin/uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Phones on the same Wi-Fi can then use `http://<laptop IP>:8000` (find the IP with
`ipconfig getifaddr en0` on a Mac).

### Server (Render, free)

1. Push this repo to GitHub.
2. On render.com: **New → Blueprint**, pick the repo. `render.yaml` sets everything up.
   (Or **New → Web Service**: root directory `server`, build `pip install -r requirements.txt`,
   start `uvicorn app.main:app --host 0.0.0.0 --port $PORT`.)
3. You get `https://<name>.onrender.com`. The free plan sleeps after 15 minutes unused and
   takes about a minute to wake, so open the app once before a demo.

### Android app

```bash
./gradlew :app:testDebugUnitTest                                   # 29 tests
./gradlew :app:installDebug -PfocusroomServer=https://<name>.onrender.com
```

The server address can also be changed inside the app (Settings), for example to a
laptop on the same Wi-Fi.

## Privacy

No accounts. The server sees only the name and goal you type, while you're in a room,
and forgets them when you leave. Your history never leaves your phone.
