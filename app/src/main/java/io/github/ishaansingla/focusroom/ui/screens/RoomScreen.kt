package io.github.ishaansingla.focusroom.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ishaansingla.focusroom.domain.formatCountdown
import io.github.ishaansingla.focusroom.domain.phaseAt
import io.github.ishaansingla.focusroom.net.ConnectionStatus
import io.github.ishaansingla.focusroom.net.ParticipantDto
import io.github.ishaansingla.focusroom.ui.MAIN_ROOM
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.Screen
import io.github.ishaansingla.focusroom.ui.components.Banner
import io.github.ishaansingla.focusroom.ui.components.GhostButton
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.IconBadge
import io.github.ishaansingla.focusroom.ui.components.OrganicTag
import io.github.ishaansingla.focusroom.ui.components.PrimaryButton
import io.github.ishaansingla.focusroom.ui.components.ScreenTitle
import io.github.ishaansingla.focusroom.ui.components.SecondaryButton
import io.github.ishaansingla.focusroom.ui.components.SectionLabel
import io.github.ishaansingla.focusroom.ui.components.TagStyle
import io.github.ishaansingla.focusroom.ui.roomLabel
import io.github.ishaansingla.focusroom.ui.theme.Accent200
import io.github.ishaansingla.focusroom.ui.theme.Accent2_200
import io.github.ishaansingla.focusroom.ui.theme.Accent2_600
import io.github.ishaansingla.focusroom.ui.theme.Accent2_800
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

@Composable
fun RoomScreen(vm: MainViewModel) {
    val active by vm.active.collectAsState()
    val state by vm.room.collectAsState()
    val session = active ?: run {
        LaunchedEffect(Unit) { vm.go(Screen.Home) }
        return
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }

    // Show a cheer for 4 seconds.
    var cheerText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.lastCheer) {
        val cheer = state.lastCheer ?: return@LaunchedEffect
        cheerText = if (cheer.toMe) "${cheer.fromName} cheered you on 👏" else "${cheer.fromName} cheered ${cheer.toName} 👏"
        delay(4_000)
        cheerText = null
    }

    val context = LocalContext.current
    val room = state.room
    val people = room?.participants.orEmpty()

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScreenTitle(roomLabel(session.roomCode), "\"${session.goal}\"", Modifier.weight(1f))
                if (session.roomCode != MAIN_ROOM) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(Radius.pill)).background(Neutral200).clickable {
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

        item {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                if (room == null) {
                    TimerRing(progress = 0f, isFocus = true, big = "--:--", small = "connecting")
                } else {
                    val phase = phaseAt(room.cycleStart, room.focusMs, room.breakMs, now + state.clockOffsetMs)
                    TimerRing(
                        progress = phase.progress,
                        isFocus = phase.isFocus,
                        big = formatCountdown(phase.remainingMs),
                        small = if (phase.isFocus) "focus · until break" else "break · back soon",
                    )
                }
            }
        }

        item {
            val elapsed = ((now - session.startedAt) / 60_000).toInt()
            Hint(
                "You guessed ${session.estimateMin} min · ${if (elapsed < 1) "just started" else "$elapsed min so far"}",
                modifier = Modifier.fillMaxWidth(),
            )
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
                    if (session.roomCode == MAIN_ROOM) "Just you for now. Others who join will see you working, and that helps them too."
                    else "Share code ${session.roomCode} with a friend so they can join.",
                )
            }
        }

        items(people, key = { it.id }) { person ->
            PersonRow(person, isYou = person.id == state.you, onCheer = { vm.cheer(person.id) })
        }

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
        visible = cheerText != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
    ) {
        Banner(cheerText.orEmpty(), background = Accent2_200)
    }
    }
}

@Composable
private fun TimerRing(progress: Float, isFocus: Boolean, big: String, small: String) {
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(big, fontFamily = CaprasimoFamily, fontSize = 52.sp, color = ColorText)
            Text(small.uppercase(), fontFamily = FigtreeFamily, fontSize = 11.sp, letterSpacing = 1.sp, color = ColorText.copy(alpha = 0.6f))
        }
    }
}

@Composable
private fun PersonRow(person: ParticipantDto, isYou: Boolean, onCheer: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .background(ColorSurface.copy(alpha = if (person.connected) 1f else 0.5f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        val (bg, fg) = if (person.isDone) Accent2_200 to Accent2_800 else Accent200 to Accent800
        IconBadge(person.name.take(1).uppercase(), bg, fg, size = 36.dp, fontSize = 14.sp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                person.name + if (isYou) " (you)" else "",
                fontFamily = FigtreeFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ColorText,
            )
            if (person.goal.isNotBlank()) {
                Text(
                    person.goal,
                    fontFamily = FigtreeFamily, fontSize = 12.5.sp, color = ColorText.copy(alpha = 0.7f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                when {
                    !person.connected -> OrganicTag("away", TagStyle.Neutral)
                    person.isDone -> OrganicTag("done ✓", TagStyle.Accent2)
                    else -> OrganicTag("focusing", TagStyle.Accent)
                }
                if (person.cheers > 0) OrganicTag("👏 ${person.cheers}", TagStyle.Outline)
            }
        }
        if (!isYou && person.connected) {
            SecondaryButton("👏", onClick = onCheer)
        }
    }
}
