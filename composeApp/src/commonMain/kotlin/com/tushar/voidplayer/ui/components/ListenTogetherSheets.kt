package com.tushar.voidplayer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.staticCompositionLocalOf
import com.tushar.voidplayer.sync.session.ListenTogetherController
import com.tushar.voidplayer.sync.session.NoOpListenTogetherController
import com.tushar.voidplayer.sync.session.PendingJoinPrompt
import com.tushar.voidplayer.sync.session.SyncRole
import com.tushar.voidplayer.sync.session.SyncTelemetryPoint
import com.tushar.voidplayer.ui.theme.HairlineColor
import com.tushar.voidplayer.ui.theme.SurfaceElevated
import kotlin.math.roundToInt

val LocalListenTogetherController = staticCompositionLocalOf<ListenTogetherController> {
    NoOpListenTogetherController
}

/**
 * Listen Together entry & management dialog (§2, §11):
 * - Start Host Session / Join Session / Remembered Devices
 * - Host device list, numeric-comparison approval, live sync telemetry graph
 * - Listener status, Delay slider (-300..+500 ms), Leave
 */
@Composable
fun ListenTogetherDialog(
    controller: ListenTogetherController,
    accentColor: Color,
    onDismiss: () -> Unit
) {
    val role by controller.role.collectAsState()
    val sessionName by controller.sessionName.collectAsState()
    val hostAddress by controller.hostAddressDisplay.collectAsState()
    val devices by controller.connectedDevices.collectAsState()
    val discovered by controller.discoveredSessions.collectAsState()
    val hostName by controller.hostName.collectAsState()
    val syncStatus by controller.syncStatusText.collectAsState()
    val outputDelayMs by controller.outputDelayMs.collectAsState()
    val showSongInJoin by controller.showSongInJoinList.collectAsState()
    val keepReceived by controller.keepReceivedSongs.collectAsState()
    val remembered by controller.rememberedDevices.collectAsState()
    val telemetry by controller.telemetryHistory.collectAsState()

    var manualAddress by remember { mutableStateOf("") }
    var editableSessionName by remember(sessionName) { mutableStateOf(sessionName) }
    var showDetails by remember { mutableStateOf(false) }

    DisposableEffect(role) {
        if (role == SyncRole.OFF) controller.startDiscovery()
        onDispose { controller.stopDiscovery() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceElevated,
        title = {
            Text(
                text = when (role) {
                    SyncRole.OFF -> "Listen Together"
                    SyncRole.HOST -> "Hosting · $sessionName"
                    SyncRole.LISTENER -> "Following · ${hostName ?: "Host"}"
                },
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Devices on this Wi-Fi can join after you approve them. Music is sent only to approved devices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (role == SyncRole.OFF) {
                    // Why the last session ended, for example "Denied by the host".
                    syncStatus?.let { Text(it, fontWeight = FontWeight.Medium, color = accentColor) }
                    OutlinedTextField(
                        value = editableSessionName,
                        onValueChange = {
                            editableSessionName = it.take(32)
                            controller.setSessionName(editableSessionName)
                        },
                        label = { Text("Session name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = { controller.startHostSession(editableSessionName) },
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Start session", color = Color.Black, fontWeight = FontWeight.SemiBold)
                    }

                    HorizontalDivider(color = HairlineColor)

                    Text("Nearby sessions", style = MaterialTheme.typography.titleSmall)
                    if (discovered.isEmpty()) {
                        Text(
                            "Searching on local Wi-Fi… Not finding it? Enter address below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        discovered.forEach { s ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, HairlineColor, RoundedCornerShape(10.dp))
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(s.sessionName, fontWeight = FontWeight.Medium)
                                        Text(
                                            "${s.hostAddress}:${s.port}" +
                                                (s.currentSongTitle?.let { " · Playing $it" } ?: ""),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Button(
                                        onClick = { controller.joinSession(s.hostAddress, s.port) },
                                        colors = ButtonDefaults.buttonColors(containerColor = accentColor)
                                    ) {
                                        Text("Join", color = Color.Black)
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = manualAddress,
                            onValueChange = { manualAddress = it },
                            label = { Text("Enter address (IP:port)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val parts = manualAddress.trim().split(":")
                                val host = parts.getOrNull(0).orEmpty()
                                val port = parts.getOrNull(1)?.toIntOrNull() ?: 47100
                                if (host.isNotBlank()) controller.joinSession(host, port)
                            }
                        ) {
                            Text("Join")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Show song in join list", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = showSongInJoin, onCheckedChange = controller::setShowSongInJoinList)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Keep received songs for faster rejoin", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = keepReceived, onCheckedChange = controller::setKeepReceivedSongs)
                    }

                    if (remembered.isNotEmpty()) {
                        HorizontalDivider(color = HairlineColor)
                        Text("Remembered devices", style = MaterialTheme.typography.titleSmall)
                        remembered.forEach { peer ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(peer.deviceName, modifier = Modifier.weight(1f))
                                TextButton(onClick = { controller.forgetDevice(peer.peerId) }) {
                                    Text("Forget")
                                }
                            }
                        }
                    }
                }

                if (role == SyncRole.HOST) {
                    hostAddress?.let { addr ->
                        Text(
                            text = "Address: $addr",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium,
                            color = accentColor
                        )
                    }
                    Text(
                        text = if (devices.isEmpty()) "Waiting for devices…" else "${devices.size} connected device(s)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    devices.forEach { d ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${d.deviceName} · ${d.platform}", fontWeight = FontWeight.Medium)
                                Text(
                                    "${d.state} · offset ${d.offsetMs.roundToInt()} ms · RTT ${d.rttMs.roundToInt()} ms",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { controller.removeDevice(d.listenerId) }) {
                                Text("Remove")
                            }
                        }
                    }
                    Button(
                        onClick = controller::stopSession,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Stop session")
                    }
                }

                if (role == SyncRole.LISTENER) {
                    syncStatus?.let { status ->
                        Text(status, fontWeight = FontWeight.Medium, color = accentColor)
                    }
                    Text("Output delay: $outputDelayMs ms", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = outputDelayMs.toFloat(),
                        onValueChange = { controller.setOutputDelayMs((it / 5f).roundToInt() * 5) },
                        valueRange = -300f..500f,
                        colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showDetails = !showDetails }) {
                            Text(if (showDetails) "Hide details" else "Details")
                        }
                        Button(
                            onClick = controller::leaveSession,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Leave")
                        }
                    }
                    if (showDetails && telemetry.isNotEmpty()) {
                        SyncTelemetryGraph(telemetry, accentColor)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )

}

/** Join prompts. Shown from the app root, because a request can come in on any screen. */
@Composable
fun ListenTogetherPrompts(accentColor: Color) {
    val controller = LocalListenTogetherController.current
    val pendingApproval by controller.pendingHostApproval.collectAsState()
    val listenerCode by controller.listenerCode.collectAsState()

    pendingApproval?.let { prompt ->
        HostApprovalDialog(prompt = prompt, accentColor = accentColor)
    }

    listenerCode?.let { code ->
        ListenerCodeDialog(code = code, onCancel = controller::leaveSession)
    }
}

@Composable
private fun HostApprovalDialog(prompt: PendingJoinPrompt, accentColor: Color) {
    val spokenCode = prompt.code.toCharArray().joinToString(" ")
    AlertDialog(
        onDismissRequest = prompt.deny,
        containerColor = SurfaceElevated,
        title = { Text("${prompt.deviceName} wants to join") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Check that both screens show the same 6-digit code:")
                Text(
                    text = prompt.code.chunked(3).joinToString(" "),
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = accentColor,
                    modifier = Modifier.semantics { contentDescription = spokenCode }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = prompt.approve,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor)
            ) {
                Text("Allow", color = Color.Black)
            }
        },
        dismissButton = {
            TextButton(onClick = prompt.deny) { Text("Deny") }
        }
    )
}

@Composable
private fun ListenerCodeDialog(code: String, onCancel: () -> Unit) {
    val spokenCode = code.toCharArray().joinToString(" ")
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = SurfaceElevated,
        title = { Text("Confirm pairing code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Check that the host screen shows the same number:")
                Text(
                    text = code.chunked(3).joinToString(" "),
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.semantics { contentDescription = spokenCode }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    )
}

@Composable
private fun SyncTelemetryGraph(points: List<SyncTelemetryPoint>, accentColor: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(6.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(52.dp)) {
            val midY = size.height / 2f
            drawLine(Color.Gray.copy(alpha = 0.4f), Offset(0f, midY), Offset(size.width, midY), 1f)
            if (points.size < 2) return@Canvas
            val path = Path()
            val stepX = size.width / (points.size - 1).coerceAtLeast(1)
            points.forEachIndexed { idx, pt ->
                val clampedErr = pt.errorMs.coerceIn(-120f, 120f)
                val y = midY - (clampedErr / 120f) * (size.height * 0.45f)
                val x = idx * stepX
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = accentColor, style = Stroke(width = 2.5f))
        }
    }
}
