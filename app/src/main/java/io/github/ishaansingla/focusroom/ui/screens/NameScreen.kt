package io.github.ishaansingla.focusroom.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.components.Banner
import io.github.ishaansingla.focusroom.ui.components.FieldInput
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.PrimaryButton
import io.github.ishaansingla.focusroom.ui.theme.ColorText
import io.github.ishaansingla.focusroom.ui.theme.HeadingLg

@Composable
fun NameScreen(vm: MainViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 48.dp),
    ) {
        Text("Work alongside others.", style = HeadingLg, color = ColorText)
        Hint(
            "Starting is the hardest part with ADHD. Working next to someone, even a stranger " +
                "online, makes it easier. It's called body doubling.\n\n" +
                "In FocusRoom everyone shares one timer: 25 minutes of focus, 5 minutes of break. " +
                "You can see who's here and what they're working on. No camera, no chat.",
        )
        Spacer(Modifier.height(8.dp))
        Text("What should people call you?", style = io.github.ishaansingla.focusroom.ui.theme.HeadingSm, color = ColorText)
        FieldInput(
            value = name,
            onValueChange = { name = it.take(24) },
            placeholder = "First name or nickname",
            capitalization = KeyboardCapitalization.Words,
            onDone = { vm.saveName(name) },
        )
        vm.message?.let { Banner(it) }
        PrimaryButton("Continue", onClick = { vm.saveName(name) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}
