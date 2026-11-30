package io.github.ishaansingla.focusroom.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.ishaansingla.focusroom.FocusRoomApplication

/** Handles "Decline" from the incoming-call notification without opening the app. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DECLINE) {
            (context.applicationContext as FocusRoomApplication).calls.decline()
        }
    }

    companion object {
        const val ACTION_DECLINE = "io.github.ishaansingla.focusroom.DECLINE_CALL"
        /** Sent to MainActivity: answer the call (after asking for mic/camera if needed). */
        const val ACTION_ACCEPT = "io.github.ishaansingla.focusroom.ACCEPT_CALL"
    }
}
