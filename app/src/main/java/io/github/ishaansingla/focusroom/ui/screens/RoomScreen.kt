package io.github.ishaansingla.focusroom.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ishaansingla.focusroom.call.CallPhase
import io.github.ishaansingla.focusroom.domain.cycleIndex
import io.github.ishaansingla.focusroom.domain.formatCountdown
import io.github.ishaansingla.focusroom.domain.roomPhase
import io.github.ishaansingla.focusroom.domain.taskProgress
import io.github.ishaansingla.focusroom.net.ConnectionStatus
import io.github.ishaansingla.focusroom.net.FeedItemDto
import io.github.ishaansingla.focusroom.net.ParticipantDto
import io.github.ishaansingla.focusroom.net.REACTIONS
import io.github.ishaansingla.focusroom.net.RoomEvent
import io.github.ishaansingla.focusroom.ui.MAIN_ROOM
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.Screen
import io.github.ishaansingla.focusroom.ui.components.Banner
import io.github.ishaansingla.focusroom.ui.components.CardKicker
import io.github.ishaansingla.focusroom.ui.components.FieldInput
import io.github.ishaansingla.focusroom.ui.components.GhostButton
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.IconBadge
import io.github.ishaansingla.focusroom.ui.components.OrganicCard
import io.github.ishaansingla.focusroom.ui.components.OrganicTag
import io.github.ishaansingla.focusroom.ui.components.PrimaryButton
import io.github.ishaansingla.focusroom.ui.components.ScreenTitle
import io.github.ishaansingla.focusroom.ui.components.SecondaryButton
import io.github.ishaansingla.focusroom.ui.components.SectionLabel
import io.github.ishaansingla.focusroom.ui.components.TagStyle
import io.github.ishaansingla.focusroom.ui.components.TimerPicker
import io.github.ishaansingla.focusroom.ui.roomLabel
import io.github.ishaansingla.focusroom.ui.theme.Accent200
import io.github.ishaansingla.focusroom.ui.theme.Accent2_200
import io.github.ishaansingla.focusroom.ui.theme.Accent2_600
import io.github.ishaansingla.focusroom.ui.theme.Accent2_800
import io.github.ishaansingla.focusroom.ui.theme.Accent700
import io.github.ishaansingla.focusroom.ui.theme.Accent800
import io.github.ishaansingla.focusroom.ui.theme.CaprasimoFamily
import io.github.ishaansingla.focusroom.ui.theme.ColorAccent
import io.github.ishaansingla.focusroom.ui.theme.ColorSurface
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.github.ishaansingla.focusroom.ui.theme.Neutral200
import io.github.ishaansingla.focusroom.ui.theme.Neutral300
import io.github.ishaansingla.focusroom.ui.theme.Radius
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@Composable
fun RoomScreen(vm: MainViewModel) {
    val active by vm.active.collectAsState()
    val state by vm.room.collectAsState()
    val session = active ?: run {
        LaunchedEffect(Unit) { vm.go(Screen.Home) }
        return
    }
    val context = LocalContext.current

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }
    val serverNow = now + state.clockOffsetMs

    // Pop-ups for room moments, shown one after another.
    val popups = remember { mutableStateListOf<String>() }
    LaunchedEffect(Unit) {
        vm.roomEvents.collect { event ->
            val (text, buzz) = describe(event)
            popups += text
            if (buzz) buzz(context)
        }
    }
    val call by vm.calls.state.collectAsState()
    val callError = call.error
    LaunchedEffect(callError) {
        if (callError != null) {
            popups += callError
            vm.calls.clearError()
        }
    }
    LaunchedEffect(popups.firstOrNull()) {
        if (popups.isNotEmpty()) {
            delay(3_000)
            popups.removeAt(0)
        }
    }

    val room = state.room
    val people = room?.participants.orEmpty()
    val phase = room?.let { roomPhase(it, serverNow) }
    val isHost = room?.host != null && room.host == state.you
    val isPrivate = session.roomCode != MAIN_ROOM

    // "What did you get done?" once per break, until you answer or skip.
    var answeredCycle by rememberSaveable { mutableLongStateOf(Long.MIN_VALUE) }
    val currentCycle = room?.cycleStart?.let { cycleIndex(it, room.focusMs, room.breakMs, serverNow) }
    val askForUpdate = phase != null && !phase.isFocus && currentCycle != null && answeredCycle != currentCycle

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScreenTitle(roomLabel(session.roomCode), "\"${session.goal}\"", Modifier.weight(1f))
                    if (isPrivate) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(42.dp).clip(CircleShape).background(Neutral200).clickable {
                                val text = "Focus with me on FocusRoom! Room code: ${session.roomCode}"
                                context.startActivity(
                                    Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share room code"),
                                )
                            },
                        ) { Icon(Icons.Outlined.Share, "Share room code", tint = ColorText) }
                    }
                }
            }

            item {
                when (state.status) {
                    ConnectionStatus.FAILED -> Banner(state.error ?: "Disconnected.", action = "Leave", onAction = vm::discardSession)
                    ConnectionStatus.RECONNECTING -> Banner("Connection lost. Reconnecting… (your timer keeps running)", action = "Retry", onAction = vm::retryConnection)
                    ConnectionStatus.CONNECTING, ConnectionStatus.IDLE -> Banner("Joining… A sleeping server can take up to a minute to wake.", background = Neutral200)
                    ConnectionStatus.CONNECTED -> Unit
                }
            }

            if (askForUpdate) {
                item {
                    BreakPrompt(
                        onPost = { text -> if (vm.postNote(text)) answeredCycle = currentCycle!! },
                        onSkip = { answeredCycle = currentCycle!! },
                    )
                }
            }

            item {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    when {
                        room == null -> TimerRing(0f, isFocus = true, big = "--:--", small = "connecting")
                        phase == null -> TimerRing(0f, isFocus = true, big = "Ready?", small = "${room.focusMs / 60_000} min focus · ${room.breakMs / 60_000} min break", bigSize = 40)
                        else -> TimerRing(
                            progress = phase.progress,
                            isFocus = phase.isFocus,
                            big = formatCountdown(phase.remainingMs),
                            small = if (phase.isFocus) "focus · until break" else "break · back soon",
                        )
                    }
                }
            }

            if (room != null && room.isWaiting) {
                item {
                    OrganicCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val here = people.count { it.connected }
                            if (isHost) {
                                CardKicker("You're the host")
                                Hint("Share the code, wait for your friends, then start the first focus block together.")
                                TimerPicker(
                                    focusMin = (room.focusMs / 60_000).toInt(),
                                    breakMin = (room.breakMs / 60_000).toInt(),
                                    onChange = { f, b -> vm.setTimer(f, b) },
                                )
                                PrimaryButton(
                                    "Start together · $here here",
                                    onClick = vm::startTogether,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                val hostName = people.firstOrNull { it.id == room.host }?.name ?: "the host"
                                CardKicker("Waiting to start")
                                Text(
                                    "$hostName will start the timer when everyone's here.",
                                    fontFamily = FigtreeFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = ColorText,
                                )
                            }
                        }
                    }
                }
            }

            item {
                val mine = taskProgress(session.startedAt, session.estimateMin, now)
                Hint("Your task: ${mine.label}", modifier = Modifier.fillMaxWidth())
            }

            val ongoing = room?.call
            if (isPrivate && room?.calls == true) {
                item {
                    when {
                        call.phase == CallPhase.INCOMING && !call.ring -> Banner(
                            "${call.callerName} started a ${if (call.video) "video" else "voice"} call. It won't ring during focus.",
                            background = Accent2_200,
                            action = "Join",
                            onAction = { withCallPermissions(context, call.video) { vm.calls.accept() } },
                        )
                        call.phase != CallPhase.NONE && call.minimized -> Banner(
                            "You're in a call",
                            background = Accent2_200,
                            action = "Return",
                            onAction = { vm.calls.setMinimized(false) },
                        )
                        call.phase == CallPhase.NONE && ongoing != null -> Banner(
                            "Call in progress · ${ongoing.joined.size} in it",
                            background = Accent2_200,
                            action = "Join",
                            onAction = { withCallPermissions(context, ongoing.video) { vm.calls.joinOngoing() } },
                        )
                        call.phase == CallPhase.NONE -> Column {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SecondaryButton(
                                    "🎙 Voice call",
                                    onClick = { withCallPermissions(context, false) { vm.calls.startCall(video = false, roomLabel = roomLabel(session.roomCode)) } },
                                    modifier = Modifier.weight(1f),
                                )
                                SecondaryButton(
                                    "📹 Video call",
                                    onClick = { withCallPermissions(context, true) { vm.calls.startCall(video = true, roomLabel = roomLabel(session.roomCode)) } },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Hint(
                                "Rings everyone in this room, but only during breaks. During focus they just see a quiet \"Join\".",
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            } else {
                val callUrl = room?.callUrl
                if (isPrivate && callUrl != null) {
                    item {
                        Column {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SecondaryButton("🎙 Voice call", onClick = { openCall(context, callUrl, vm.myName, video = false) }, modifier = Modifier.weight(1f))
                                SecondaryButton("📹 Video call", onClick = { openCall(context, callUrl, vm.myName, video = true) }, modifier = Modifier.weight(1f))
                            }
                            Hint("Opens a free Jitsi call just for this room. Everyone in the room can join.", modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }

            item {
                if (session.markedDone) {
                    PrimaryButton("Check in", onClick = { vm.go(Screen.CheckIn) }, modifier = Modifier.fillMaxWidth())
                } else {
                    PrimaryButton("I finished my task ✓", onClick = vm::finishedTask, modifier = Modifier.fillMaxWidth())
                }
            }

            item {
                val here = people.count { it.connected }
                SectionLabel(if (here <= 1) "Here now" else "$here people here now")
                if (people.size <= 1 && room != null) {
                    Hint(
                        if (isPrivate) "Share code ${session.roomCode} with a friend so they can join."
                        else "Just you for now. Others who join will see you working, and that helps them too.",
                    )
                }
            }

            items(people, key = { it.id }) { person ->
                PersonRow(
                    person = person,
                    isYou = person.id == state.you,
                    isHost = person.id == room?.host,
                    // Each phone reports its task start in its own clock; yours matches yours exactly.
                    serverNow = if (person.id == state.you) now else serverNow,
                    onReact = { emoji -> vm.cheer(person.id, emoji) },
                )
            }

            item { SectionLabel("Room updates") }
            item { NoteComposer(onPost = vm::postNote) }
            val feed = room?.feed.orEmpty().asReversed()
            if (feed.isEmpty()) {
                item { Hint("Nothing yet. At each break, everyone shares one line about what they got done.") }
            }
            items(feed, key = { "note-${it.id}" }) { note -> FeedRow(note, isYou = note.by == state.you) }

            item {
                GhostButton(
                    if (session.markedDone) "Leave room" else "Leave without finishing",
                    onClick = vm::leaveRoom,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }

        // Floats over the list so nothing jumps under your finger when it appears.
        AnimatedVisibility(
            visible = popups.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        ) {
            Banner(popups.firstOrNull().orEmpty(), background = Accent2_200)
        }
    }
}

private fun withCallPermissions(context: Context, video: Boolean, action: () -> Unit) {
    (context as? io.github.ishaansingla.focusroom.MainActivity)?.withCallPermissions(video, action) ?: action()
}

/** Pop-up text, and whether it deserves a buzz. */
private fun describe(event: RoomEvent): Pair<String, Boolean> = when (event) {
    is RoomEvent.Joined -> "${event.name} joined 👋" to true
    is RoomEvent.Left -> "${event.name} left the room" to false
    is RoomEvent.Done -> "${event.name} finished their task 🎉" to true
    is RoomEvent.Started -> "${event.name} started the timer. Focus! 🎯" to true
    is RoomEvent.TimerChanged -> "${event.name} changed the timer" to false
    is RoomEvent.CallStarted -> "${event.name} started a call 📞" to false
    is RoomEvent.CallDeclined -> "${event.name} can't talk right now" to false
    is RoomEvent.CallEnded -> "Call ended" to false
    is RoomEvent.CallMissed -> "Missed call from ${event.name}" to false
    is RoomEvent.Cheer ->
        (if (event.toMe) "${event.fromName} sent you ${event.emoji}" else "${event.fromName} ${event.emoji} ${event.toName}") to event.toMe
}

private fun buzz(context: Context) {
    val vibrator = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    }
    vibrator?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
}

/**
 * Opens the room's Jitsi call in the browser (or the Jitsi app if installed). Settings go in
 * the URL fragment, which Jitsi reads as config; your name is pre-filled.
 */
private fun openCall(context: Context, callUrl: String, name: String, video: Boolean) {
    val config = listOf(
        "config.prejoinConfig.enabled=false",
        "config.disableDeepLinking=true",
        "config.startWithAudioMuted=false",
        "config.startWithVideoMuted=${!video}",
        "userInfo.displayName=" + Uri.encode("\"$name\""),
    ).joinToString("&")
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$callUrl#$config")))
}

@Composable
private fun BreakPrompt(onPost: (String) -> Unit, onSkip: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    OrganicCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CardKicker("Break ☕")
            Text("What did you get done?", fontFamily = CaprasimoFamily, fontSize = 20.sp, color = ColorText)
            Hint("One line for the room. Small wins count.")
            FieldInput(text, { text = it.take(120) }, "e.g. Finished Q1 and Q2", onDone = { onPost(text) })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Share", onClick = { onPost(text) }, modifier = Modifier.weight(1f))
                GhostButton("Skip", onClick = onSkip, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun NoteComposer(onPost: (String) -> Boolean) {
    var text by rememberSaveable { mutableStateOf("") }
    val post = { if (onPost(text)) text = "" }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldInput(text, { text = it.take(120) }, "Share an update…", onDone = post, modifier = Modifier.weight(1f))
        PrimaryButton("Post", onClick = post)
    }
}

@Composable
private fun FeedRow(note: FeedItemDto, isYou: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .background(ColorSurface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            (if (isYou) "You" else note.name) + " · " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(note.at)),
            fontFamily = FigtreeFamily, fontSize = 11.5.sp, color = Accent700,
        )
        Text(note.text, fontFamily = FigtreeFamily, fontSize = 14.sp, color = ColorText)
    }
}

@Composable
private fun TimerRing(progress: Float, isFocus: Boolean, big: String, small: String, bigSize: Int = 52) {
    val color = if (isFocus) ColorAccent else Accent2_600
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(230.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 16.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(Neutral300, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            // The ring empties as the phase runs out, like a sand timer.
            drawArc(color, -90f, 360f * (1f - progress), false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 28.dp)) {
            Text(big, fontFamily = CaprasimoFamily, fontSize = bigSize.sp, color = ColorText)
            Text(
                small.uppercase(), fontFamily = FigtreeFamily, fontSize = 11.sp, letterSpacing = 1.sp,
                color = ColorText.copy(alpha = 0.6f), textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PersonRow(person: ParticipantDto, isYou: Boolean, isHost: Boolean, serverNow: Long, onReact: (String) -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .background(ColorSurface.copy(alpha = if (person.connected) 1f else 0.5f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val (bg, fg) = if (person.isDone) Accent2_200 to Accent2_800 else Accent200 to Accent800
            IconBadge(person.name.take(1).uppercase(), bg, fg, size = 36.dp, fontSize = 14.sp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    person.name + (if (isYou) " (you)" else "") + (if (isHost) " · host" else ""),
                    fontFamily = FigtreeFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ColorText,
                )
                if (person.goal.isNotBlank()) {
                    Text(
                        person.goal,
                        fontFamily = FigtreeFamily, fontSize = 12.5.sp, color = ColorText.copy(alpha = 0.7f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                !person.connected -> OrganicTag("away", TagStyle.Neutral)
                person.isDone -> OrganicTag("done ✓", TagStyle.Accent2)
                else -> OrganicTag("focusing", TagStyle.Accent)
            }
        }

        if (!person.isDone && person.startedAt > 0) {
            val progress = taskProgress(person.startedAt, person.estimateMin, serverNow)
            ProgressBar(progress.fraction, over = progress.isOver)
            Text(progress.label, fontFamily = FigtreeFamily, fontSize = 11.5.sp, color = ColorText.copy(alpha = 0.6f))
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (person.cheers > 0) {
                Text("${person.cheers} cheer${if (person.cheers == 1) "" else "s"}", fontFamily = FigtreeFamily, fontSize = 11.5.sp, color = Accent700, modifier = Modifier.weight(1f))
            } else {
                Box(Modifier.weight(1f))
            }
            if (!isYou && person.connected) {
                REACTIONS.forEach { emoji ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(38.dp).clip(CircleShape).background(Neutral200).clickable { onReact(emoji) },
                    ) { Text(emoji, fontSize = 17.sp) }
                }
            }
        }
    }
}

@Composable
private fun ProgressBar(fraction: Float, over: Boolean) {
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(Radius.pill)).background(Neutral300)) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(6.dp)
                .clip(RoundedCornerShape(Radius.pill))
                .background(if (over) Accent700 else Accent2_600),
        )
    }
}
