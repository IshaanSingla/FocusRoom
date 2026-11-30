package io.github.ishaansingla.focusroom.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import io.github.ishaansingla.focusroom.MainActivity
import io.github.ishaansingla.focusroom.call.CallPhase
import io.github.ishaansingla.focusroom.ui.screens.CallScreen
import io.github.ishaansingla.focusroom.ui.screens.IncomingCallScreen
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
    CallOverlay(vm)
}

/** Ringing and in-call screens sit on top of everything else. */
@Composable
private fun CallOverlay(vm: MainViewModel) {
    val call by vm.calls.state.collectAsState()
    val activity = LocalContext.current as? MainActivity
    when {
        call.phase == CallPhase.INCOMING && call.ring -> IncomingCallScreen(
            call,
            onAccept = { activity?.withCallPermissions(call.video) { vm.calls.accept() } ?: vm.calls.accept() },
            onDecline = vm.calls::decline,
        )
        call.phase in IN_CALL_PHASES && !call.minimized -> Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            CallScreen(call, vm.calls)
        }
    }
}

private val IN_CALL_PHASES = setOf(CallPhase.OUTGOING, CallPhase.CONNECTING, CallPhase.IN_CALL)
