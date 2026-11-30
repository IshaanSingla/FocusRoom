package io.github.ishaansingla.focusroom

import android.Manifest
import android.content.Intent
import io.github.ishaansingla.focusroom.call.CallActionReceiver
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import io.github.ishaansingla.focusroom.ui.FocusRoomApp
import io.github.ishaansingla.focusroom.ui.MainViewModel
import io.github.ishaansingla.focusroom.ui.theme.FocusRoomTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private var afterCallPermissions: (() -> Unit)? = null
    private val askCallPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val action = afterCallPermissions
        afterCallPermissions = null
        // The microphone is the minimum for a call; without the camera, video calls go voice-only.
        if (result[Manifest.permission.RECORD_AUDIO] != false && hasPermission(Manifest.permission.RECORD_AUDIO)) {
            action?.invoke()
        } else {
            vm.showCallError("FocusRoom needs the microphone for calls. Allow it in Settings → Apps → FocusRoom → Permissions.")
        }
    }

    private fun hasPermission(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /** Ask for the microphone (and camera for video) if needed, then run [action]. */
    fun withCallPermissions(video: Boolean, action: () -> Unit) {
        val needed = buildList {
            if (!hasPermission(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (video && !hasPermission(Manifest.permission.CAMERA)) add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 31 && !hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (needed.isEmpty()) {
            action()
        } else {
            afterCallPermissions = action
            askCallPermissions.launch(needed.toTypedArray())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The timer notification and the "break time" buzz need this on Android 13+.
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            FocusRoomTheme { FocusRoomApp(vm) }
        }
        handleCallIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleCallIntent(intent)
    }

    /** "Answer" tapped on the incoming-call notification. */
    private fun handleCallIntent(intent: Intent?) {
        if (intent?.action == CallActionReceiver.ACTION_ACCEPT) {
            intent.action = null
            withCallPermissions(vm.calls.state.value.video) { vm.calls.accept() }
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from the background: don't wait for the next backoff step.
        vm.retryConnection()
        vm.refreshMainRoom()
    }
}
