package io.github.ishaansingla.focusroom.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ishaansingla.focusroom.domain.cleanRoomCode
import io.github.ishaansingla.focusroom.domain.describeStats
import io.github.ishaansingla.focusroom.domain.formatCountdown
import io.github.ishaansingla.focusroom.domain.phaseAt
import io.github.ishaansingla.focusroom.ui.MAIN_ROOM
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.Screen
import io.github.ishaansingla.focusroom.ui.components.Banner
import io.github.ishaansingla.focusroom.ui.components.CardKicker
import io.github.ishaansingla.focusroom.ui.components.FieldInput
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.OrganicCard
import io.github.ishaansingla.focusroom.ui.components.PrimaryButton
import io.github.ishaansingla.focusroom.ui.components.ScreenTitle
import io.github.ishaansingla.focusroom.ui.components.SecondaryButton
import io.github.ishaansingla.focusroom.ui.components.TimerPicker
import io.github.ishaansingla.focusroom.ui.roomLabel
import io.github.ishaansingla.focusroom.ui.theme.Accent2_200
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.github.ishaansingla.focusroom.ui.theme.HeadingSm
import io.github.ishaansingla.focusroom.ui.theme.Neutral200
import kotlinx.coroutines.delay

private const val FOCUS_MS = 25 * 60_000L
private const val BREAK_MS = 5 * 60_000L

@Composable
fun HomeScreen(vm: MainViewModel) {
    val name by vm.name.collectAsState()
    val active by vm.active.collectAsState()
    val stats by vm.stats.collectAsState()
    var code by rememberSaveable { mutableStateOf("") }
    var focusMin by rememberSaveable { mutableIntStateOf(25) }
    var breakMin by rememberSaveable { mutableIntStateOf(5) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            ScreenTitle("FocusRoom", "Hi $name, ready to focus?", Modifier.weight(1f))
            IconCircle(onClick = { vm.go(Screen.History) }) { Icon(Icons.Outlined.History, "History", tint = ColorText) }
            IconCircle(onClick = { vm.go(Screen.Settings) }) { Icon(Icons.Outlined.Settings, "Settings", tint = ColorText) }
        }

        active?.let { session ->
            Banner(
                "You're in a session in ${roomLabel(session.roomCode)}: \"${session.goal}\"",
                background = Accent2_200,
                action = "Return",
                onAction = { vm.go(Screen.Room) },
            )
        }
        vm.message?.let { Banner(it, action = "OK", onAction = vm::dismissMessage) }

        // The main room is wall-clock aligned, so we can show its timer without connecting.
        val phase = phaseAt(0, FOCUS_MS, BREAK_MS, now)
        OrganicCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardKicker("Main room · open to everyone")
                Text(
                    if (phase.isFocus) "Focus block · ${formatCountdown(phase.remainingMs)} left" else "Break · ${formatCountdown(phase.remainingMs)} until the next focus block",
                    style = HeadingSm,
                    color = ColorText,
                )
                Hint(
                    when (val people = vm.mainRoomPeople) {
                        null -> "Focus :00–:25 and :30–:55 every hour. Join any time."
                        0 -> "Nobody's here yet. Be the first; others will see you."
                        1 -> "1 person focusing right now."
                        else -> "$people people focusing right now."
                    },
                )
                PrimaryButton("Join the main room", onClick = { vm.go(Screen.Goal(MAIN_ROOM)) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }

        OrganicCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardKicker("Private room · with friends")
                Hint("Make a room, share its code, and start the timer together when everyone's in. Voice and video calls included.")
                TimerPicker(focusMin, breakMin, onChange = { f, b -> focusMin = f; breakMin = b })
                SecondaryButton(
                    if (vm.busy) "Working…" else "Create a $focusMin / $breakMin room",
                    onClick = { vm.createRoom(focusMin, breakMin) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FieldInput(
                        value = code,
                        onValueChange = { code = cleanRoomCode(it) },
                        placeholder = "Code, e.g. K7P2QX",
                        capitalization = KeyboardCapitalization.Characters,
                        onDone = { vm.joinCode(code) },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton("Join", onClick = { vm.joinCode(code) })
                }
            }
        }

        OrganicCard(onClick = { vm.go(Screen.History) }, modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CardKicker("Your time sense")
                val s = stats
                Text(
                    if (s == null) "Every session, you guess how long your task will take. FocusRoom shows how close you were, and learns your pattern."
                    else describeStats(s),
                    fontFamily = FigtreeFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, color = ColorText,
                )
            }
        }
    }
}

@Composable
private fun IconCircle(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.padding(start = 6.dp).size(42.dp).clip(CircleShape).background(Neutral200).clickable(onClick = onClick),
    ) { content() }
}
