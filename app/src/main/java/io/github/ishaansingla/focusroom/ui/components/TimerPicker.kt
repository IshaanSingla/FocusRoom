package io.github.ishaansingla.focusroom.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ishaansingla.focusroom.ui.theme.ColorAccent
import io.github.ishaansingla.focusroom.ui.theme.ColorBg
import io.github.ishaansingla.focusroom.ui.theme.ColorDivider
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.github.ishaansingla.focusroom.ui.theme.Neutral200
import io.github.ishaansingla.focusroom.ui.theme.Radius

/** Same limits as the server (FOCUS_MIN_RANGE / BREAK_MIN_RANGE in rooms.py). */
val FOCUS_RANGE = 5..120
val BREAK_RANGE = 1..30

private val PRESETS = listOf(25 to 5, 50 to 10, 15 to 3, 90 to 15)

/** Focus/break length: common presets plus fine-tuning. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimerPicker(focusMin: Int, breakMin: Int, onChange: (Int, Int) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PRESETS.forEach { (f, b) ->
                Chip("$f / $b", selected = f == focusMin && b == breakMin) { onChange(f, b) }
            }
        }
        Stepper("Focus", focusMin, step = 5, range = FOCUS_RANGE) { onChange(it, breakMin) }
        Stepper("Break", breakMin, step = 1, range = BREAK_RANGE) { onChange(focusMin, it) }
    }
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.pill))
            .background(if (selected) ColorAccent else Neutral200)
            .border(1.dp, if (selected) ColorAccent else ColorDivider, RoundedCornerShape(Radius.pill))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(label, fontFamily = FigtreeFamily, fontSize = 14.sp, color = if (selected) ColorBg else ColorText)
    }
}

@Composable
private fun Stepper(label: String, value: Int, step: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, fontFamily = FigtreeFamily, fontSize = 14.sp, color = ColorText, modifier = Modifier.width(52.dp))
        RoundButton("−") { onChange((value - step).coerceIn(range)) }
        Text("$value min", fontFamily = FigtreeFamily, fontSize = 15.sp, color = ColorText, textAlign = TextAlign.Center, modifier = Modifier.width(64.dp))
        RoundButton("+") { onChange((value + step).coerceIn(range)) }
    }
}

@Composable
private fun RoundButton(label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(36.dp).clip(CircleShape).background(Neutral200).clickable(onClick = onClick),
    ) { Text(label, fontFamily = FigtreeFamily, fontSize = 18.sp, color = ColorText) }
}
