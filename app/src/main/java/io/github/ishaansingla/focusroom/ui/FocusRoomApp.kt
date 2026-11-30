package io.github.ishaansingla.focusroom.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.ishaansingla.focusroom.ui.screens.CheckInScreen
import io.github.ishaansingla.focusroom.ui.screens.GoalScreen
import io.github.ishaansingla.focusroom.ui.screens.HistoryScreen
import io.github.ishaansingla.focusroom.ui.screens.HomeScreen
import io.github.ishaansingla.focusroom.ui.screens.NameScreen
import io.github.ishaansingla.focusroom.ui.screens.RoomScreen
import io.github.ishaansingla.focusroom.ui.screens.SettingsScreen
import io.github.ishaansingla.focusroom.ui.theme.ColorBg

@Composable
fun FocusRoomApp(vm: MainViewModel) {
    BackHandler(enabled = vm.screen != Screen.Home && vm.screen != Screen.Name) { vm.back() }
    Box(Modifier.fillMaxSize().background(ColorBg).safeDrawingPadding()) {
        if (!vm.ready) return@Box
        when (val screen = vm.screen) {
            Screen.Name -> NameScreen(vm)
            Screen.Home -> HomeScreen(vm)
            is Screen.Goal -> GoalScreen(vm, screen.roomCode)
            Screen.Room -> RoomScreen(vm)
            Screen.CheckIn -> CheckInScreen(vm)
            Screen.History -> HistoryScreen(vm)
            Screen.Settings -> SettingsScreen(vm)
        }
    }
}
