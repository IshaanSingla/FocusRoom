package io.github.ishaansingla.focusroom.ui.screens

import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.ishaansingla.focusroom.call.CallManager
import io.github.ishaansingla.focusroom.call.CallPeer
import io.github.ishaansingla.focusroom.call.CallPhase
import io.github.ishaansingla.focusroom.call.CallUiState
import io.github.ishaansingla.focusroom.domain.formatCountdown
import io.github.ishaansingla.focusroom.ui.theme.Accent2_600
import io.github.ishaansingla.focusroom.ui.theme.Accent300
import io.github.ishaansingla.focusroom.ui.theme.CaprasimoFamily
import io.github.ishaansingla.focusroom.ui.theme.ColorAccent
import io.github.ishaansingla.focusroom.ui.theme.FigtreeFamily
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.delay
import livekit.org.webrtc.RendererCommon

private val CallBg = Color(0xFF2E2B25) // Neutral900: calm, dark, easy on the eyes
private val OnCall = Color(0xFFF9F4ED)
private val Hangup = Color(0xFFD64545)

/**
 * WhatsApp-style ringing screen. Plays the ringtone and vibrates while it's showing (the app is
 * open); when the app is in the background, the notification rings instead.
 */
@Composable
fun IncomingCallScreen(call: CallUiState, onAccept: () -> Unit, onDecline: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val ringtone: Ringtone? = RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
        ringtone?.audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
        if (Build.VERSION.SDK_INT >= 28) ringtone?.isLooping = true
        runCatching { ringtone?.play() }
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
        }
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0))
        onDispose {
            runCatching { ringtone?.stop() }
            vibrator?.cancel()
        }
    }
    BackHandler { onDecline() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().background(CallBg).padding(horizontal = 32.dp, vertical = 64.dp),
    ) {
        Text("Incoming ${if (call.video) "video" else "voice"} call", fontFamily = FigtreeFamily, fontSize = 15.sp, color = OnCall.copy(alpha = 0.7f))
        Spacer(Modifier.height(36.dp))
        Avatar(call.callerName, 132)
        Spacer(Modifier.height(20.dp))
        Text(call.callerName, fontFamily = CaprasimoFamily, fontSize = 34.sp, color = OnCall, textAlign = TextAlign.Center)
        Text("from your FocusRoom", fontFamily = FigtreeFamily, fontSize = 14.sp, color = OnCall.copy(alpha = 0.6f))
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
            RoundAction(Icons.Filled.CallEnd, "Decline", Hangup, size = 72, onClick = onDecline)
            RoundAction(if (call.video) Icons.Filled.Videocam else Icons.Filled.Call, "Answer", Accent2_600, size = 72, onClick = onAccept)
        }
    }
}

@Composable
fun CallScreen(call: CallUiState, calls: CallManager) {
    BackHandler { calls.setMinimized(true) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val room = calls.currentRoom()
    val status = when (call.phase) {
        CallPhase.OUTGOING -> "Calling your room…"
        CallPhase.CONNECTING -> "Connecting…"
        else -> if (call.connectedAt > 0) formatCountdown(now - call.connectedAt) else ""
    }

    Box(Modifier.fillMaxSize().background(CallBg)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(40.dp).clip(CircleShape).clickable { calls.setMinimized(true) },
                ) { Icon(Icons.Outlined.KeyboardArrowDown, "Back to the room", tint = OnCall) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (call.peers.isEmpty()) call.callerName.ifEmpty { "FocusRoom call" } else call.peers.joinToString(", ") { it.name },
                        fontFamily = CaprasimoFamily, fontSize = 22.sp, color = OnCall, textAlign = TextAlign.Center,
                    )
                    Text(status, fontFamily = FigtreeFamily, fontSize = 14.sp, color = OnCall.copy(alpha = 0.7f))
                }
                Spacer(Modifier.width(40.dp))
            }

            Spacer(Modifier.height(16.dp))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (call.peers.isEmpty()) {
                    Avatar(call.callerName.ifEmpty { "?" }, 120)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                        call.peers.take(4).chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                row.forEach { peer -> PeerTile(peer, room, Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                // Your own camera, small in the corner.
                val local = call.localVideo
                if (local != null && room != null) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(8.dp).width(104.dp).aspectRatio(3f / 4f)
                            .clip(RoundedCornerShape(14.dp)).border(2.dp, OnCall.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
                    ) { VideoView(local, room, mirror = true) }
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                RoundAction(if (call.micOn) Icons.Filled.Mic else Icons.Filled.MicOff, if (call.micOn) "Mute" else "Unmute", toggleColor(call.micOn)) { calls.toggleMic() }
                RoundAction(if (call.cameraOn) Icons.Filled.Videocam else Icons.Filled.VideocamOff, "Camera", toggleColor(call.cameraOn)) { calls.toggleCamera() }
                if (call.cameraOn) RoundAction(Icons.Filled.Cameraswitch, "Flip", toggleColor(true)) { calls.flipCamera() }
                RoundAction(Icons.Filled.VolumeUp, "Speaker", if (call.speakerOn) Accent300 else toggleColor(true), iconTint = if (call.speakerOn) CallBg else OnCall) { calls.toggleSpeaker() }
                RoundAction(Icons.Filled.CallEnd, "End", Hangup) { calls.hangUp() }
            }
        }
    }
}

private fun toggleColor(on: Boolean) = if (on) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.45f)

@Composable
private fun PeerTile(peer: CallPeer, room: Room?, modifier: Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.06f))
            .then(if (peer.speaking) Modifier.border(3.dp, Accent2_600, RoundedCornerShape(20.dp)) else Modifier),
    ) {
        if (peer.video != null && room != null) {
            VideoView(peer.video, room, mirror = false)
        } else {
            Avatar(peer.name, 88)
        }
        Text(
            peer.name,
            fontFamily = FigtreeFamily, fontSize = 13.sp, color = OnCall,
            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                .clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** A LiveKit video track drawn into a TextureView (plays nicely with Compose layout). */
@Composable
private fun VideoView(track: VideoTrack, room: Room, mirror: Boolean) {
    var renderer by remember { mutableStateOf<TextureViewRenderer?>(null) }
    AndroidView(
        factory = { ctx ->
            TextureViewRenderer(ctx).also {
                room.initVideoRenderer(it)
                it.setMirror(mirror)
                it.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                renderer = it
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
    val view = renderer
    if (view != null) {
        DisposableEffect(track, view) {
            track.addRenderer(view)
            onDispose { track.removeRenderer(view) }
        }
        DisposableEffect(view) { onDispose { view.release() } }
    }
}

@Composable
private fun Avatar(name: String, sizeDp: Int) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(sizeDp.dp).clip(CircleShape).background(ColorAccent),
    ) {
        Text(name.take(1).uppercase(), fontFamily = CaprasimoFamily, fontSize = (sizeDp * 0.42f).sp, color = OnCall)
    }
}

@Composable
private fun RoundAction(
    icon: ImageVector,
    label: String,
    background: Color,
    size: Int = 58,
    iconTint: Color = OnCall,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(size.dp).clip(CircleShape).background(background).clickable(onClick = onClick),
        ) { Icon(icon, label, tint = iconTint, modifier = Modifier.size((size * 0.45f).dp)) }
        Text(label, fontFamily = FigtreeFamily, fontSize = 12.sp, color = OnCall.copy(alpha = 0.8f), modifier = Modifier.padding(top = 6.dp))
    }
}
