package io.github.ishaansingla.focusroom.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.ishaansingla.focusroom.BuildConfig
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.Screen
import io.github.ishaansingla.focusroom.ui.components.Banner
import io.github.ishaansingla.focusroom.ui.components.FieldInput
import io.github.ishaansingla.focusroom.ui.components.GhostButton
import io.github.ishaansingla.focusroom.ui.components.Hint
import io.github.ishaansingla.focusroom.ui.components.PrimaryButton
import io.github.ishaansingla.focusroom.ui.components.ScreenTitle
import io.github.ishaansingla.focusroom.ui.components.SecondaryButton
import io.github.ishaansingla.focusroom.ui.components.SectionLabel

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val currentName by vm.name.collectAsState()
    val currentServer by vm.serverUrl.collectAsState()
    var name by rememberSaveable(currentName) { mutableStateOf(currentName) }
    var server by rememberSaveable(currentServer) { mutableStateOf(currentServer) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        ScreenTitle("Settings", "You and your server")
        vm.message?.let { Banner(it, action = "OK", onAction = vm::dismissMessage) }

        SectionLabel("Your name")
        FieldInput(name, { name = it.take(24) }, "Name", capitalization = KeyboardCapitalization.Words, onDone = { vm.saveName(name) })
        SecondaryButton("Save name", onClick = { vm.saveName(name) }, modifier = Modifier.fillMaxWidth())

        SectionLabel("Server")
        Hint(
            "Everyone who wants to be in the same room must use the same server. " +
                "To use a laptop on the same Wi-Fi, enter its address, e.g. 192.168.1.5:8000.",
        )
        FieldInput(server, { server = it.trim() }, BuildConfig.DEFAULT_SERVER, capitalization = KeyboardCapitalization.None, keyboardType = KeyboardType.Uri, onDone = { vm.saveServer(server) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(if (vm.busy) "Testing…" else "Save & test", onClick = { vm.saveServer(server) }, modifier = Modifier.weight(1f))
            SecondaryButton("Default", onClick = { vm.resetServer() }, modifier = Modifier.weight(1f))
        }
        Hint("Default: ${BuildConfig.DEFAULT_SERVER}")

        GhostButton("Back", onClick = { vm.go(Screen.Home) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}
