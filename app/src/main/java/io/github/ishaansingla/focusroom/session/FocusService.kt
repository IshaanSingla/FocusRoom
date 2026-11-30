package io.github.ishaansingla.focusroom.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.ProcessLifecycleOwner
import android.media.AudioAttributes
import android.media.RingtoneManager
import io.github.ishaansingla.focusroom.call.CallActionReceiver
import io.github.ishaansingla.focusroom.call.CallPhase
import io.github.ishaansingla.focusroom.call.CallUiState
import androidx.lifecycle.lifecycleScope
import io.github.ishaansingla.focusroom.FocusRoomApplication
import io.github.ishaansingla.focusroom.MainActivity
import io.github.ishaansingla.focusroom.R
import io.github.ishaansingla.focusroom.domain.roomPhase
import io.github.ishaansingla.focusroom.net.ConnectionStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service for a running session: keeps the room connection alive with the
 * screen off, shows the shared countdown in the notification, and buzzes when focus
 * turns into a break and back.
 */
class FocusService : LifecycleService() {

    private var lastPhaseIsFocus: Boolean? = null
    private var lastNotified: String? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val first = build("Joining your room…", null, null)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, first)
        }
        if (lastNotified == null) {
            lastNotified = ""
            lifecycleScope.launch { loop() }
            // React to calls the moment the room socket hears about them (no polling delay).
            lifecycleScope.launch { (application as FocusRoomApplication).calls.state.collect(::onCallState) }
        }
        return START_NOT_STICKY // after a process death there's no session to resume
    }

    private suspend fun loop() {
        val app = application as FocusRoomApplication
        val manager = app.sessions
        while (lifecycleScope.isActive) {
            val session = manager.active.value
            if (session == null) {
                stopSelf()
                return
            }
            val state = manager.client.state.value
            val room = state.room
            val (text, endsAt) = when {
                state.status == ConnectionStatus.FAILED -> (state.error ?: "Disconnected") to null
                room == null -> "Connecting…" to null
                else -> {
                    val now = System.currentTimeMillis()
                    val phase = roomPhase(room, now + state.clockOffsetMs)
                    val others = room.participants.count { it.connected && it.id != state.you }
                    val people = if (others == 0) "just you" else "with $others other${if (others == 1) "" else "s"}"
                    val reconnecting = if (state.status == ConnectionStatus.RECONNECTING) " · reconnecting…" else ""
                    if (phase == null) {
                        "Waiting to start · $people$reconnecting" to null
                    } else {
                        if (lastPhaseIsFocus != null && lastPhaseIsFocus != phase.isFocus) onPhaseChanged(phase.isFocus)
                        lastPhaseIsFocus = phase.isFocus
                        val label = if (phase.isFocus) "Focus" else "Break"
                        "$label · $people$reconnecting" to (now + phase.remainingMs)
                    }
                }
            }
            // Only re-post when something visible changed (the chronometer ticks by itself).
            val key = "$text|${endsAt?.div(1000)}"
            if (key != lastNotified) {
                lastNotified = key
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(text, session.goal, endsAt))
            }
            delay(1_000)
        }
    }

    // --- calls ------------------------------------------------------------------

    private var notifiedCallId: String? = null
    private var callTypes: Int = 0

    private fun appOnScreen(): Boolean =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun onCallState(call: CallUiState) {
        val nm = getSystemService(NotificationManager::class.java)
        // Incoming: the app shows its own ringing screen when it's open; otherwise a notification.
        if (call.phase == CallPhase.INCOMING && !appOnScreen()) {
            if (notifiedCallId != call.callId) {
                notifiedCallId = call.callId
                nm.notify(CALL_ID, incomingCallNotification(call))
            }
        } else if (notifiedCallId != null) {
            notifiedCallId = null
            nm.cancel(CALL_ID)
        }
        // While in a call, Android needs the service to be a "microphone" (and "camera") service,
        // or it silences the mic when the screen turns off.
        val inCall = call.phase == CallPhase.OUTGOING || call.phase == CallPhase.CONNECTING || call.phase == CallPhase.IN_CALL
        val wanted = when {
            Build.VERSION.SDK_INT < 34 -> 0
            !inCall -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                (if (call.cameraOn) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0)
        }
        if (Build.VERSION.SDK_INT >= 34 && wanted != callTypes) {
            try {
                startForeground(NOTIFICATION_ID, build("In a call", null, null), wanted)
                callTypes = wanted
            } catch (e: Exception) {
                // Not allowed right now (e.g. app in background): the call still works while the app is open.
            }
        }
    }

    private fun incomingCallNotification(call: CallUiState): Notification {
        val caller = Person.Builder().setName(call.callerName).setImportant(true).build()
        val open = PendingIntent.getActivity(
            this, 10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (!call.ring) {
            // Focus block: no ringing, just a quiet way in.
            return NotificationCompat.Builder(this, CHANNEL_ALERTS_QUIET)
                .setSmallIcon(R.drawable.ic_stat_focus)
                .setContentTitle("${call.callerName} started a ${if (call.video) "video" else "voice"} call")
                .setContentText("You're in a focus block, so it won't ring. Tap to join.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(60_000)
                .build()
        }
        val answer = PendingIntent.getActivity(
            this, 11,
            Intent(this, MainActivity::class.java)
                .setAction(CallActionReceiver.ACTION_ACCEPT)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val decline = PendingIntent.getBroadcast(
            this, 12,
            Intent(this, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(call.callerName)
            .setContentText("Incoming ${if (call.video) "video" else "voice"} call · FocusRoom")
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, answer))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setFullScreenIntent(open, true)
            .setContentIntent(open)
            .setOngoing(true)
            .setTimeoutAfter(35_000)
            .build()
        notification.flags = notification.flags or Notification.FLAG_INSISTENT // keep ringing until answered
        return notification
    }

    private fun onPhaseChanged(nowFocus: Boolean) {
        val title = if (nowFocus) "Back to focus 🎯" else "Break time ☕ What did you get done?"
        val body = if (nowFocus) "Back to your goal." else "Tap to tell the room, then stand up, drink water, look away from the screen."
        val notification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .setTimeoutAfter(5 * 60_000)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        getSystemService(NotificationManager::class.java).notify(ALERT_ID, notification)
        vibrate()
    }

    private fun vibrate() {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
        }
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 120, 180), -1))
    }

    private fun build(text: String, goal: String?, endsAt: Long?): Notification =
        NotificationCompat.Builder(this, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(goal?.takeIf { it.isNotBlank() } ?: "FocusRoom")
            .setContentText(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .apply {
                if (endsAt != null) {
                    setWhen(endsAt)
                    setUsesChronometer(true)
                    setChronometerCountDown(true)
                    setShowWhen(true)
                } else {
                    setShowWhen(false)
                }
            }
            .build()

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val CHANNEL_SESSION = "session"
        private const val CHANNEL_ALERTS = "phase_alerts"
        private const val CHANNEL_CALLS = "calls"
        private const val CHANNEL_ALERTS_QUIET = "calls_quiet"
        private const val CALL_ID = 3
        private const val NOTIFICATION_ID = 1
        private const val ALERT_ID = 2

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_SESSION, "Focus session", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "The shared timer while you're in a room"
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, "Focus and break alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When focus turns into a break, and back"
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_CALLS, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Calls from people in your room (only rings during breaks)"
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    vibrationPattern = longArrayOf(0, 800, 600, 800, 600)
                    enableVibration(true)
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS_QUIET, "Calls during focus", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Calls started while you're in a focus block (silent)"
                    setSound(null, null)
                },
            )
        }
    }
}
