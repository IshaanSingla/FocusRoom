package io.github.ishaansingla.focusroom.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ishaansingla.focusroom.domain.MAX_ESTIMATE
import io.github.ishaansingla.focusroom.domain.MIN_ESTIMATE
import io.github.ishaansingla.focusroom.domain.suggestedEstimate
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.Screen
import io.github.ishaansingla.focusroom.ui.components.Banner
import io.github.ishaansingla.focusroom.ui.components.FieldInput
import io.github.ishaansingla.focusroom.ui.components.GhostButton
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.PrimaryButton
import io.github.ishaansingla.focusroom.ui.components.ScreenTitle
import io.github.ishaansingla.focusroom.ui.components.SectionLabel
import io.github.ishaansingla.focusroom.ui.roomLabel
import io.github.ishaansingla.focusroom.ui.theme.Accent2_200
import io.github.ishaansingla.focusroom.ui.theme.CaprasimoFamily
import io.github.ishaansingla.focusroom.ui.theme.ColorAccent
import io.github.ishaansingla.focusroom.ui.theme.ColorBg
import io.github.ishaansingla.focusroom.ui.theme.ColorDivider
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.github.ishaansingla.focusroom.ui.theme.Neutral200
import io.github.ishaansingla.focusroom.ui.theme.Radius

private val QUICK_PICKS = listOf(10, 15, 25, 45, 60, 90)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalScreen(vm: MainViewModel, roomCode: String) {
    var goal by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableIntStateOf(25) }
    val stats by vm.stats.collectAsState()

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        ScreenTitle(roomLabel(roomCode), "What will you work on?")
        FieldInput(
            value = goal,
            onValueChange = { goal = it.take(80) },
            placeholder = "e.g. Finish DBMS assignment Q1–Q3",
        )
        Hint("One thing. Small and specific beats big and vague.")

        SectionLabel("How long will it take?")
        Hint("Your honest guess. Afterwards you'll see how close you were. This trains your sense of time.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            StepButton("−") { minutes = (minutes - 5).coerceAtLeast(MIN_ESTIMATE).let { if (minutes in 2..5) 1 else it } }
            Text("$minutes min", fontFamily = CaprasimoFamily, fontSize = 34.sp, color = ColorText)
            StepButton("+") { minutes = if (minutes == 1) 5 else (minutes + 5).coerceAtMost(MAX_ESTIMATE) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QUICK_PICKS.forEach { pick ->
                val selected = pick == minutes
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.pill))
                        .background(if (selected) ColorAccent else Neutral200)
                        .border(1.dp, if (selected) ColorAccent else ColorDivider, RoundedCornerShape(Radius.pill))
                        .clickable { minutes = pick }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("$pick", fontFamily = FigtreeFamily, fontSize = 14.sp, color = if (selected) ColorBg else ColorText)
                }
            }
        }

        suggestedEstimate(minutes, stats)?.let { suggestion ->
            Banner(
                "Your tasks usually take ${"%.1f".format(stats!!.typicalRatio)}× your guess. Maybe $suggestion min?",
                background = Accent2_200,
                action = "Use $suggestion",
                onAction = { minutes = suggestion },
            )
        }

        vm.message?.let { Banner(it) }
        PrimaryButton("Start focusing", onClick = { vm.start(roomCode, goal, minutes) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        GhostButton("Cancel", onClick = { vm.go(Screen.Home) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(48.dp).clip(CircleShape).background(Neutral200).clickable(onClick = onClick),
    ) {
        Text(label, fontFamily = FigtreeFamily, fontSize = 24.sp, color = ColorText)
    }
}
