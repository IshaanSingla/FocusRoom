package io.github.ishaansingla.focusroom.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ishaansingla.focusroom.data.FocusSessionEntity
import io.github.ishaansingla.focusroom.data.Outcome
import io.github.ishaansingla.focusroom.domain.describeRatio
import io.github.ishaansingla.focusroom.domain.describeStats
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.Screen
import io.github.ishaansingla.focusroom.ui.components.CardKicker
import io.github.ishaansingla.focusroom.ui.components.GhostButton
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.OrganicCard
import io.github.ishaansingla.focusroom.ui.components.OrganicTag
import io.github.ishaansingla.focusroom.ui.components.ScreenTitle
import io.github.ishaansingla.focusroom.ui.components.TagStyle
import io.github.ishaansingla.focusroom.ui.theme.ColorSurface
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.github.ishaansingla.focusroom.ui.theme.HeadingSm
import io.github.ishaansingla.focusroom.ui.theme.Radius
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun HistoryScreen(vm: MainViewModel) {
    val history by vm.history.collectAsState()
    val stats by vm.stats.collectAsState()
    var deleting by remember { mutableStateOf<FocusSessionEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenTitle("History", "Your time sense") }
        item {
            OrganicCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CardKicker("Pattern from your finished tasks")
                    val s = stats
                    if (s == null) {
                        Hint("Finish a task in a room and your guess-vs-actual shows up here.")
                    } else {
                        Text(describeStats(s), style = HeadingSm, color = ColorText)
                        Hint("${s.sessions} finished task${if (s.sessions == 1) "" else "s"} · ${(s.closeShare * 100).roundToInt()}% landed within 20% of the guess")
                    }
                }
            }
        }
        if (history.isEmpty()) {
            item { Hint("No sessions yet.") }
        }
        items(history, key = { it.id }) { entry ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(ColorSurface).padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(entry.goal, fontFamily = FigtreeFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ColorText)
                    Text(
                        "Guess ${entry.estimateMin} min → ${entry.actualMin} min" +
                            if (entry.outcome == Outcome.DONE) " · ${describeRatio(entry.estimateMin, entry.actualMin)}" else "",
                        fontFamily = FigtreeFamily, fontSize = 12.5.sp, color = ColorText.copy(alpha = 0.75f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        when (entry.outcome) {
                            Outcome.DONE -> OrganicTag("done", TagStyle.Accent2)
                            Outcome.PARTLY -> OrganicTag("partly", TagStyle.Accent)
                            Outcome.NOT_YET -> OrganicTag("not yet", TagStyle.Neutral)
                        }
                        Text(
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.endedAt)),
                            fontFamily = FigtreeFamily, fontSize = 11.sp, color = ColorText.copy(alpha = 0.55f),
                        )
                    }
                }
                IconButton(onClick = { deleting = entry }) {
                    Icon(Icons.Outlined.Delete, "Delete", tint = ColorText.copy(alpha = 0.5f))
                }
            }
        }
        item { GhostButton("Back", onClick = { vm.go(Screen.Home) }, modifier = Modifier.fillMaxWidth()) }
    }

    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this session?") },
            text = { Text("\"${entry.goal}\" will be removed from your history and pattern.") },
            confirmButton = { TextButton(onClick = { vm.deleteHistory(entry.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
