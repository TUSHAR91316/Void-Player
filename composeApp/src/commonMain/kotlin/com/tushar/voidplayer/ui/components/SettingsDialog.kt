package com.tushar.voidplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tushar.voidplayer.data.SongRepository
import com.tushar.voidplayer.player.AudioPlayer
import com.tushar.voidplayer.player.EqPreset
import com.tushar.voidplayer.ui.theme.ClassicPalette
import com.tushar.voidplayer.ui.theme.GraphitePalette
import com.tushar.voidplayer.ui.theme.HairlineColor
import com.tushar.voidplayer.ui.theme.PrimaryText
import com.tushar.voidplayer.ui.theme.SecondaryText
import com.tushar.voidplayer.ui.theme.SurfaceBackground
import com.tushar.voidplayer.ui.theme.SurfaceElevated
import com.tushar.voidplayer.ui.theme.TertiaryText
import com.tushar.voidplayer.ui.theme.VoidPalette
import com.tushar.voidplayer.ui.theme.VoidTheme
import com.tushar.voidplayer.ui.theme.VoidThemeMode
import com.tushar.voidplayer.utils.ReplayGainMode
import com.tushar.voidplayer.utils.SleepTimerManager
import com.tushar.voidplayer.utils.UpdateInfo
import com.tushar.voidplayer.utils.VisualizerMode
import kotlinx.coroutines.launch

@Composable
fun AudioSettingsScreen(
    onDismiss: () -> Unit,
    player: AudioPlayer,
    repository: SongRepository? = null,
    accentColor: Color
) {
    var showTerms by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    val isNormalizationEnabled by player.isNormalizationEnabled.collectAsState()
    val replayGainMode by player.replayGainMode.collectAsState()
    val currentSpeed by player.playbackSpeed.collectAsState()
    val bassBoostStrength by player.bassBoostStrength.collectAsState()
    val bands by player.equalizerBands.collectAsState()
    val currentPreset by player.currentEqPreset.collectAsState()
    val customPresets by player.customEqPresets.collectAsState()
    val isAutoVibeEqEnabled by player.isAutoVibeEqEnabled.collectAsState()
    val visualizerMode by player.visualizerMode.collectAsState()

    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateStatusMessage by remember { mutableStateOf<String?>(null) }
    var onlineLyricsEnabled by remember { mutableStateOf(false) }
    var isFdroidBuild by remember { mutableStateOf(false) }

    var showSaveEqPreset by remember { mutableStateOf(false) }
    var showEqImportExport by remember { mutableStateOf(false) }
    var eqPresetName by remember { mutableStateOf("") }
    var editingEqPresetId by remember { mutableStateOf<String?>(null) }
    var eqJson by remember { mutableStateOf("") }
    var eqImportMode by remember { mutableStateOf(false) }
    var showListenTogether by remember { mutableStateOf(false) }
    val listenTogether = LocalListenTogetherController.current
    val syncRole by listenTogether.role.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(repository) {
        onlineLyricsEnabled = repository?.isOnlineLyricsEnabled() ?: false
        isFdroidBuild = repository?.isFdroidBuild() ?: false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsHeader(onDismiss = onDismiss)

            AppearanceSection(
                selected = VoidTheme.mode,
                accentColor = accentColor,
                onSelect = { mode ->
                    VoidTheme.mode = mode
                    repository?.setUiTheme(mode.storageKey)
                }
            )

            AudioProcessingCard(
                isCompressorEnabled = isNormalizationEnabled,
                onToggleCompressor = { player.toggleNormalization() },
                replayGainMode = replayGainMode,
                onSelectReplayGain = { player.setReplayGainMode(it) },
                visualizerMode = visualizerMode,
                onSelectVisualizer = { player.setVisualizerMode(it) },
                accentColor = accentColor
            )

            PlaybackSpeedCard(
                currentSpeed = currentSpeed,
                onSelectSpeed = { player.setPlaybackSpeed(it) },
                accentColor = accentColor
            )

            SleepTimerCard(player = player, accentColor = accentColor)

            BassBoostCard(
                bassBoostStrength = bassBoostStrength,
                onStrengthChange = { player.setBassBoostStrength(it) },
                accentColor = accentColor
            )

            LegalLinksCard(
                accentColor = accentColor,
                onOpenTerms = { showTerms = true },
                onOpenPrivacy = { showPrivacy = true }
            )

            OnlineLyricsCard(
                enabled = onlineLyricsEnabled,
                onToggle = { enabled ->
                    onlineLyricsEnabled = enabled
                    scope.launch { repository?.setOnlineLyricsEnabled(enabled) }
                },
                accentColor = accentColor
            )

            UpdatesCard(
                versionName = repository?.appVersionName().orEmpty(),
                isFdroidBuild = isFdroidBuild,
                isCheckingUpdate = isCheckingUpdate,
                statusMessage = updateStatusMessage,
                accentColor = accentColor,
                onCheckUpdates = {
                    if (repository != null) {
                        scope.launch {
                            isCheckingUpdate = true
                            updateStatusMessage = "Checking latest release..."
                            try {
                                val info = repository.checkForUpdates()
                                if (info.isUpdateAvailable) {
                                    updateInfo = info
                                    updateStatusMessage = "Update available: v${info.latestVersion}"
                                } else {
                                    updateStatusMessage = "You're on the latest version (v${info.currentVersion})"
                                }
                            } catch (_: Throwable) {
                                updateStatusMessage = "Check failed: offline or connection error"
                            } finally {
                                isCheckingUpdate = false
                            }
                        }
                    }
                }
            )

            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Listen Together", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            when (syncRole) {
                                com.tushar.voidplayer.sync.session.SyncRole.OFF ->
                                    "Play the same track in sync over local Wi-Fi"
                                com.tushar.voidplayer.sync.session.SyncRole.HOST ->
                                    "Hosting session on local Wi-Fi"
                                com.tushar.voidplayer.sync.session.SyncRole.LISTENER ->
                                    "Following host session"
                            },
                            color = SecondaryText,
                            fontSize = 12.sp
                        )
                    }
                    TextButton(onClick = { showListenTogether = true }) {
                        Text(
                            if (syncRole == com.tushar.voidplayer.sync.session.SyncRole.OFF) "Open" else "Manage",
                            color = accentColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (showListenTogether) {
                ListenTogetherDialog(
                    controller = listenTogether,
                    accentColor = accentColor,
                    onDismiss = { showListenTogether = false }
                )
            }

            EqualizerCard(
                bands = bands,
                currentPreset = currentPreset,
                customPresets = customPresets,
                isAutoVibeEqEnabled = isAutoVibeEqEnabled,
                accentColor = accentColor,
                onReset = {
                    player.resetEqualizer()
                    player.setBassBoostStrength(0)
                },
                onToggleAutoVibe = { player.setAutoVibeEqEnabled(it) },
                onSelectPreset = { player.applyEqPreset(it) },
                onBandChange = { index, level -> player.setEqualizerBandLevel(index, level) },
                onSavePresetClick = {
                    editingEqPresetId = null
                    eqPresetName = ""
                    showSaveEqPreset = true
                },
                onExportPresetsClick = {
                    eqJson = player.exportCustomEqPresets()
                    eqImportMode = false
                    showEqImportExport = true
                },
                onImportPresetsClick = {
                    eqJson = ""
                    eqImportMode = true
                    showEqImportExport = true
                },
                onRenamePreset = { preset ->
                    editingEqPresetId = preset.id
                    eqPresetName = preset.name
                    showSaveEqPreset = true
                },
                onDeletePreset = { preset -> player.deleteCustomEqPreset(preset.id) }
            )
        }
    }

    if (showSaveEqPreset) {
        SaveEqPresetDialog(
            isEditing = editingEqPresetId != null,
            presetName = eqPresetName,
            onNameChange = { eqPresetName = it.take(40) },
            onSave = {
                val editingId = editingEqPresetId
                if (editingId == null) player.saveCustomEqPreset(eqPresetName)
                else player.renameCustomEqPreset(editingId, eqPresetName)
                eqPresetName = ""
                editingEqPresetId = null
                showSaveEqPreset = false
            },
            onDismiss = { showSaveEqPreset = false }
        )
    }

    if (showEqImportExport) {
        EqImportExportDialog(
            isImportMode = eqImportMode,
            json = eqJson,
            onJsonChange = { eqJson = it },
            onImport = {
                if (player.importCustomEqPresets(eqJson)) showEqImportExport = false
            },
            onDismiss = { showEqImportExport = false }
        )
    }

    if (showTerms) {
        LegalInfoDialog(
            title = "Terms of Service",
            body = "By using VoidPlayer, you agree to use this software 'as-is' according to the MIT License. VoidPlayer is a local media player. You are solely responsible for the media files you play. We do not distribute copyrighted content.",
            accentColor = accentColor,
            onDismiss = { showTerms = false }
        )
    }

    if (showPrivacy) {
        LegalInfoDialog(
            title = "Privacy Policy",
            body = "VoidPlayer is fully offline. We do not collect, store, or transmit any user data, telemetry, or analytics. Storage permissions are used strictly to read local audio files.",
            accentColor = accentColor,
            onDismiss = { showPrivacy = false }
        )
    }

    updateInfo?.let { info ->
        UpdateDialog(
            updateInfo = info,
            accentColor = accentColor,
            onDismiss = { updateInfo = null }
        )
    }
}

@Composable
private fun SettingsHeader(onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Settings",
            color = PrimaryText,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp
        )
        IconButton(onClick = onDismiss) {
            Icon(imageVector = Icons.Default.Close, contentDescription = "Close settings", tint = PrimaryText)
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        color = SurfaceElevated,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            content = content
        )
    }
}

@Composable
private fun settingsChipColors(accentColor: Color) = FilterChipDefaults.filterChipColors(
    selectedContainerColor = accentColor,
    selectedLabelColor = Color.Black
)

@Composable
private fun settingsSwitchColors(accentColor: Color) = SwitchDefaults.colors(
    checkedThumbColor = accentColor,
    checkedTrackColor = accentColor.copy(alpha = 0.5f)
)

@Composable
private fun AudioProcessingCard(
    isCompressorEnabled: Boolean,
    onToggleCompressor: () -> Unit,
    replayGainMode: ReplayGainMode,
    onSelectReplayGain: (ReplayGainMode) -> Unit,
    visualizerMode: VisualizerMode,
    onSelectVisualizer: (VisualizerMode) -> Unit,
    accentColor: Color
) {
    SettingsCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Dynamic compressor", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Automatically smooth loud and quiet passages", color = SecondaryText, fontSize = 12.sp)
                }
                Switch(
                    checked = isCompressorEnabled,
                    onCheckedChange = { onToggleCompressor() },
                    colors = settingsSwitchColors(accentColor)
                )
            }
            Column {
                Text("ReplayGain", color = PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Apply embedded REPLAYGAIN_TRACK_GAIN / ALBUM_GAIN tags", color = SecondaryText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReplayGainMode.entries.forEach { mode ->
                        FilterChip(
                            selected = replayGainMode == mode,
                            onClick = { onSelectReplayGain(mode) },
                            label = { Text(mode.label, maxLines = 1, softWrap = false) },
                            colors = settingsChipColors(accentColor)
                        )
                    }
                }
            }
            Column {
                Text("Visualizer", color = PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Uses the app's own audio. No microphone access.", color = SecondaryText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VisualizerMode.entries.forEach { mode ->
                        FilterChip(
                            selected = visualizerMode == mode,
                            onClick = { onSelectVisualizer(mode) },
                            label = { Text(mode.label, maxLines = 1, softWrap = false) },
                            colors = settingsChipColors(accentColor)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackSpeedCard(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    accentColor: Color
) {
    SettingsCard {
        Text("Playback Speed", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("Current speed: ${currentSpeed}x", color = SecondaryText, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                FilterChip(
                    selected = currentSpeed == speed,
                    onClick = { onSelectSpeed(speed) },
                    label = { Text("${speed}x", maxLines = 1, softWrap = false) },
                    colors = settingsChipColors(accentColor)
                )
            }
        }
    }
}

@Composable
private fun SleepTimerCard(player: AudioPlayer, accentColor: Color) {
    val isTimerActive by SleepTimerManager.isActive.collectAsState()
    val remainingSecs by SleepTimerManager.remainingSeconds.collectAsState()
    var selectedMinutes by remember { mutableStateOf(0) }
    var gentleFade by remember { mutableStateOf(SleepTimerManager.enableGentleFadeOut) }

    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Sleep Timer", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val subtitleText = if (isTimerActive) {
                    if (SleepTimerManager.stopAtEndOfSong) "Stopping at end of song"
                    else "Pausing in ${remainingSecs / 60}m ${remainingSecs % 60}s"
                } else {
                    "Automatically pause playback"
                }
                Text(subtitleText, color = if (isTimerActive) accentColor else SecondaryText, fontSize = 12.sp)
            }
            if (isTimerActive) {
                TextButton(onClick = { SleepTimerManager.cancel() }) {
                    Text("CANCEL", color = Color.Red, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(15, 30, 45, 60).forEach { mins ->
                FilterChip(
                    selected = isTimerActive && selectedMinutes == mins && !SleepTimerManager.stopAtEndOfSong,
                    onClick = {
                        selectedMinutes = mins
                        SleepTimerManager.startTimer(
                            minutes = mins,
                            onFadeVolume = { player.setVolume(it) },
                            onTimerFinished = { player.pause() }
                        )
                    },
                    label = { Text("${mins}m", maxLines = 1, softWrap = false) },
                    colors = settingsChipColors(accentColor)
                )
            }
            FilterChip(
                selected = isTimerActive && SleepTimerManager.stopAtEndOfSong,
                onClick = { SleepTimerManager.startEndOfSongTimer() },
                label = { Text("End of Song", maxLines = 1, softWrap = false) },
                colors = settingsChipColors(accentColor)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Gentle Volume Fade-Out", color = PrimaryText, fontSize = 14.sp)
            Switch(
                checked = gentleFade,
                onCheckedChange = {
                    gentleFade = it
                    SleepTimerManager.enableGentleFadeOut = it
                },
                colors = settingsSwitchColors(accentColor)
            )
        }
    }
}

@Composable
private fun BassBoostCard(
    bassBoostStrength: Int,
    onStrengthChange: (Int) -> Unit,
    accentColor: Color
) {
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Hardware Bass Boost", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                text = "${bassBoostStrength / 10}%",
                color = accentColor,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Slider(
            value = bassBoostStrength.toFloat(),
            onValueChange = { onStrengthChange(it.toInt()) },
            valueRange = 0f..1000f,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = HairlineColor
            )
        )
    }
}

@Composable
private fun LegalLinksCard(
    accentColor: Color,
    onOpenTerms: () -> Unit,
    onOpenPrivacy: () -> Unit
) {
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            TextButton(onClick = onOpenTerms) {
                Text("TERMS OF SERVICE", color = accentColor, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            TextButton(onClick = onOpenPrivacy) {
                Text("PRIVACY POLICY", color = accentColor, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun OnlineLyricsCard(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    accentColor: Color
) {
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Online lyrics", color = PrimaryText, fontWeight = FontWeight.SemiBold)
                Text("Allow optional LRCLIB searches", color = SecondaryText, fontSize = 12.sp)
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = settingsSwitchColors(accentColor)
            )
        }
        if (enabled) {
            Text(
                "When you request lyrics, the track title and artist are sent to LRCLIB. No listening history is sent.",
                color = SecondaryText,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun UpdatesCard(
    versionName: String,
    isFdroidBuild: Boolean,
    isCheckingUpdate: Boolean,
    statusMessage: String?,
    accentColor: Color,
    onCheckUpdates: () -> Unit
) {
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Void Player v$versionName", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val statusText = statusMessage
                    ?: if (isFdroidBuild) "Updates are managed by your F-Droid client."
                    else "Tap to check for new releases on GitHub."
                Text(statusText, color = if (statusMessage != null) accentColor else SecondaryText, fontSize = 12.sp)
            }

            if (isFdroidBuild) {
                Text("F-Droid", color = PrimaryText, fontSize = 12.sp)
            } else if (isCheckingUpdate) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), color = accentColor, strokeWidth = 2.dp)
            } else {
                Button(
                    onClick = onCheckUpdates,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.1f)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Check Updates", color = PrimaryText, fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun EqualizerCard(
    bands: List<AudioPlayer.EqualizerBand>,
    currentPreset: String,
    customPresets: List<EqPreset>,
    isAutoVibeEqEnabled: Boolean,
    accentColor: Color,
    onReset: () -> Unit,
    onToggleAutoVibe: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onBandChange: (Int, Int) -> Unit,
    onSavePresetClick: () -> Unit,
    onExportPresetsClick: () -> Unit,
    onImportPresetsClick: () -> Unit,
    onRenamePreset: (EqPreset) -> Unit,
    onDeletePreset: (EqPreset) -> Unit
) {
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("EQUALIZER", color = accentColor, fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 0.8.sp)
            TextButton(onClick = onReset) {
                Icon(imageVector = Icons.Default.Refresh, contentDescription = "Reset", tint = PrimaryText, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("RESET", color = PrimaryText, maxLines = 1, softWrap = false)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Auto-vibe EQ", color = PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Automatically match equalizer preset to each song's mood", color = SecondaryText, fontSize = 12.sp)
            }
            Switch(
                checked = isAutoVibeEqEnabled,
                onCheckedChange = onToggleAutoVibe,
                colors = settingsSwitchColors(accentColor)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("Flat", "Bass Boost", "Vocal Pop", "Electronic", "Rock", "Acoustic").forEach { preset ->
                FilterChip(
                    selected = currentPreset.equals(preset, ignoreCase = true),
                    onClick = { onSelectPreset(preset) },
                    label = { Text(preset, maxLines = 1, softWrap = false) },
                    colors = settingsChipColors(accentColor)
                )
            }
        }

        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            TextButton(onClick = onSavePresetClick, enabled = bands.isNotEmpty()) {
                Text("Save as preset", maxLines = 1, softWrap = false)
            }
            TextButton(onClick = onExportPresetsClick) {
                Text("Export presets", maxLines = 1, softWrap = false)
            }
            TextButton(onClick = onImportPresetsClick) {
                Text("Import presets", maxLines = 1, softWrap = false)
            }
        }

        if (customPresets.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text("CUSTOM PRESETS", color = SecondaryText, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.6.sp)
            customPresets.forEach { preset ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = currentPreset.equals(preset.name, ignoreCase = true),
                        onClick = { onSelectPreset(preset.name) },
                        label = { Text(preset.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f, fill = false),
                        colors = settingsChipColors(accentColor)
                    )
                    TextButton(onClick = { onRenamePreset(preset) }) {
                        Text("Rename", maxLines = 1, softWrap = false)
                    }
                    TextButton(onClick = { onDeletePreset(preset) }) {
                        Text("Delete", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (bands.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                Text("Start music to use equalizer", color = SecondaryText)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                bands.forEachIndexed { index, band ->
                    VerticalEqBandSlider(
                        band = band,
                        accentColor = accentColor,
                        onLevelChange = { onBandChange(index, it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun VerticalEqBandSlider(
    band: AudioPlayer.EqualizerBand,
    accentColor: Color,
    onLevelChange: (Int) -> Unit
) {
    val minVal = if (band.minLevel < band.maxLevel) band.minLevel.toFloat() else -1500f
    val maxVal = if (band.minLevel < band.maxLevel) band.maxLevel.toFloat() else 1500f

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(64.dp)
    ) {
        Text(
            text = "${"%.1f".format(band.level / 100f)}dB",
            color = SecondaryText,
            fontSize = 11.sp,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false
        )
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier.width(48.dp).height(180.dp),
            contentAlignment = Alignment.Center
        ) {
            Slider(
                value = band.level.toFloat().coerceIn(minVal, maxVal),
                onValueChange = { onLevelChange(it.toInt()) },
                valueRange = minVal..maxVal,
                modifier = Modifier
                    .graphicsLayer {
                        rotationZ = -90f
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
                    .layout { measurable, _ ->
                        // Measure rotated horizontal slider at target track length (180dp) and swap bounds.
                        val placeable = measurable.measure(
                            Constraints(
                                minWidth = 180.dp.roundToPx(),
                                maxWidth = 180.dp.roundToPx(),
                                minHeight = 48.dp.roundToPx(),
                                maxHeight = 48.dp.roundToPx()
                            )
                        )
                        layout(placeable.height, placeable.width) {
                            placeable.place(
                                x = -(placeable.width - placeable.height) / 2,
                                y = (placeable.width - placeable.height) / 2
                            )
                        }
                    },
                colors = SliderDefaults.colors(
                    thumbColor = accentColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = HairlineColor
                )
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (band.frequency >= 1000) "${band.frequency / 1000}k" else "${band.frequency}",
            color = PrimaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SaveEqPresetDialog(
    isEditing: Boolean,
    presetName: String,
    onNameChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEditing) "Rename equalizer preset" else "Save equalizer preset") },
        text = {
            OutlinedTextField(
                value = presetName,
                onValueChange = onNameChange,
                label = { Text("Preset name") },
                singleLine = true
            )
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EqImportExportDialog(
    isImportMode: Boolean,
    json: String,
    onJsonChange: (String) -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isImportMode) "Import equalizer presets" else "Export equalizer presets") },
        text = {
            OutlinedTextField(
                value = json,
                onValueChange = onJsonChange,
                label = { Text("JSON") },
                readOnly = !isImportMode,
                minLines = 4
            )
        },
        confirmButton = { if (isImportMode) TextButton(onClick = onImport) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun LegalInfoDialog(
    title: String,
    body: String,
    accentColor: Color,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = accentColor, fontWeight = FontWeight.Bold) },
        text = { Text(body, color = PrimaryText) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK", color = accentColor) } },
        containerColor = SurfaceElevated
    )
}

/**
 * Theme picker: Graphite (2.4 default) or Classic (the 2.3 look). The choice applies at once and
 * is saved by the repository, so it survives restarts.
 */
@Composable
private fun AppearanceSection(
    selected: VoidThemeMode,
    accentColor: Color,
    onSelect: (VoidThemeMode) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "Appearance",
            color = TertiaryText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ThemeChoiceCard(
                title = "Graphite",
                subtitle = "New · flat, calm",
                preview = GraphitePalette,
                selected = selected == VoidThemeMode.Graphite,
                accentColor = accentColor,
                onClick = { onSelect(VoidThemeMode.Graphite) },
                modifier = Modifier.weight(1f)
            )
            ThemeChoiceCard(
                title = "Classic",
                subtitle = "Original 2.3 look",
                preview = ClassicPalette,
                selected = selected == VoidThemeMode.Classic,
                accentColor = accentColor,
                onClick = { onSelect(VoidThemeMode.Classic) },
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            "Album artwork still sets the accent color in both themes. The change applies right away.",
            color = SecondaryText,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun ThemeChoiceCard(
    title: String,
    subtitle: String,
    preview: VoidPalette,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        color = SurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(2.dp, if (selected) accentColor else HairlineColor)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Miniature of the theme: title bar, subtitle, play button and progress in its own colors.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
                    .background(preview.background, RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(Modifier.fillMaxWidth(0.6f).height(8.dp).background(preview.primaryText, RoundedCornerShape(4.dp)))
                Box(Modifier.fillMaxWidth(0.4f).height(6.dp).background(preview.tertiaryText, RoundedCornerShape(3.dp)))
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val playColor = if (preview.flat) preview.primaryText else preview.defaultAccent
                    Box(Modifier.size(18.dp).background(playColor, RoundedCornerShape(9.dp)))
                    Box(Modifier.weight(1f).height(3.dp).background(preview.hairline, RoundedCornerShape(2.dp))) {
                        Box(Modifier.fillMaxWidth(0.45f).fillMaxHeight().background(preview.defaultAccent))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, color = SecondaryText, fontSize = 12.sp)
                }
                RadioButton(
                    selected = selected,
                    onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = accentColor, unselectedColor = TertiaryText)
                )
            }
        }
    }
}
