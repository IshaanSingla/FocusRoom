package io.github.ishaansingla.focusroom.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ishaansingla.focusroom.ui.theme.Accent200
import io.github.ishaansingla.focusroom.ui.theme.Accent700
import io.github.ishaansingla.focusroom.ui.theme.ColorAccent
import io.github.ishaansingla.focusroom.ui.theme.ColorDivider
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.github.ishaansingla.focusroom.ui.theme.HeadingSm
import io.github.ishaansingla.focusroom.ui.theme.Neutral100
import io.github.ishaansingla.focusroom.ui.theme.Radius

@Composable
fun ScreenTitle(kicker: String, title: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(kicker.uppercase(), fontFamily = FigtreeFamily, fontSize = 12.sp, letterSpacing = 1.sp, color = Accent700)
        Text(title, style = HeadingSm.copy(fontSize = 26.sp, lineHeight = 30.sp), color = ColorText)
    }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, fontFamily = FigtreeFamily, fontSize = 13.sp, lineHeight = 18.sp, color = ColorText.copy(alpha = 0.65f), modifier = modifier)
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = HeadingSm, color = ColorText, modifier = modifier.padding(top = 8.dp))
}

@Composable
fun Banner(
    text: String,
    background: Color = Accent200,
    action: String? = null,
    onAction: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .background(background)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(text, fontFamily = FigtreeFamily, fontSize = 13.sp, lineHeight = 18.sp, color = ColorText, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action,
                fontFamily = FigtreeFamily,
                fontSize = 13.sp,
                color = ColorAccent,
                modifier = Modifier.clip(RoundedCornerShape(Radius.pill)).clickable(onClick = onAction).padding(6.dp),
            )
        }
    }
}

@Composable
fun FieldInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    keyboardType: KeyboardType = KeyboardType.Text,
    onDone: (() -> Unit)? = null,
    textStyle: TextStyle = TextStyle(fontFamily = FigtreeFamily, fontSize = 16.sp, color = ColorText),
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontFamily = FigtreeFamily, color = ColorText.copy(alpha = 0.4f)) },
        singleLine = singleLine,
        textStyle = textStyle,
        shape = RoundedCornerShape(Radius.md),
        keyboardOptions = KeyboardOptions(
            capitalization = capitalization,
            keyboardType = keyboardType,
            imeAction = if (onDone != null) ImeAction.Done else ImeAction.Default,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ColorAccent,
            unfocusedBorderColor = ColorDivider,
            focusedContainerColor = Neutral100,
            unfocusedContainerColor = Neutral100,
            cursorColor = ColorAccent,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}
