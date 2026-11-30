package io.github.ishaansingla.focusroom.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import io.github.ishaansingla.focusroom.data.Outcome
import io.github.ishaansingla.focusroom.domain.MAX_ESTIMATE
import io.github.ishaansingla.focusroom.domain.describeRatio
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.Screen
import io.github.ishaansingla.focusroom.ui.components.GhostButton
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.OrganicCard
import io.github.ishaansingla.focusroom.ui.components.PrimaryButton
import io.github.ishaansingla.focusroom.ui.components.ScreenTitle
import io.github.ishaansingla.focusroom.ui.components.SectionLabel
import io.github.ishaansingla.focusroom.ui.theme.CaprasimoFamily
import io.github.ishaansingla.focusroom.ui.theme.ColorAccent
import io.github.ishaansingla.focusroom.ui.theme.ColorBg
import io.github.ishaansingla.focusroom.ui.theme.ColorDivider
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.github.ishaansingla.focusroom.ui.theme.Neutral200
import io.github.ishaansingla.focusroom.ui.theme.Radius

@Composable
fun CheckInScreen(vm: MainViewModel) {
    val active by vm.active.collectAsState()
    val session = active ?: run {
        LaunchedEffect(Unit) { vm.go(Screen.Home) }
        return
    }
    var outcome by rememberSaveable { mutableStateOf(if (session.markedDone) Outcome.DONE else Outcome.PARTLY) }
    var actual by rememberSaveable { mutableIntStateOf(vm.elapsedMinutes()) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        ScreenTitle("Check in", "\"${session.goal}\"")

        SectionLabel("How did it go?")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Outcome.DONE to "Done", Outcome.PARTLY to "Partly", Outcome.NOT_YET to "Not yet").forEach { (value, label) ->
                val selected = outcome == value
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(Radius.pill))
                        .background(if (selected) ColorAccent else Neutral200)
                        .border(1.dp, if (selected) ColorAccent else ColorDivider, RoundedCornerShape(Radius.pill))
                        .clickable { outcome = value }
                        .padding(vertical = 10.dp),
                ) { Text(label, fontFamily = FigtreeFamily, fontSize = 14.sp, color = if (selected) ColorBg else ColorText) }
            }
        }

        SectionLabel("How long did it take?")
        Hint("Measured from when you started. Fix it if you started earlier or got pulled away.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Step("−5") { actual = (actual - 5).coerceAtLeast(1) }
            Step("−1") { actual = (actual - 1).coerceAtLeast(1) }
            Text("$actual min", fontFamily = CaprasimoFamily, fontSize = 30.sp, color = ColorText, modifier = Modifier.padding(horizontal = 6.dp))
            Step("+1") { actual = (actual + 1).coerceAtMost(MAX_ESTIMATE) }
            Step("+5") { actual = (actual + 5).coerceAtMost(MAX_ESTIMATE) }
        }

        OrganicCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Guess ${session.estimateMin} min → actual $actual min", fontFamily = CaprasimoFamily, fontSize = 18.sp, color = ColorText)
                Hint(
                    if (outcome == Outcome.DONE) describeRatio(session.estimateMin, actual)
                    else "Only finished tasks count towards your time-sense pattern, but this still goes in your history.",
                )
            }
        }

        PrimaryButton("Save and leave room", onClick = { vm.saveCheckIn(outcome, actual) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        if (!session.markedDone) GhostButton("Back to the room", onClick = { vm.go(Screen.Room) }, modifier = Modifier.fillMaxWidth())
        GhostButton("Leave without saving", onClick = vm::discardSession, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Step(label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(48.dp).clip(CircleShape).background(Neutral200).clickable(onClick = onClick),
    ) { Text(label, fontFamily = FigtreeFamily, fontSize = 15.sp, color = ColorText) }
}
