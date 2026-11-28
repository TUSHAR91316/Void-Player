package com.tushar.voidplayer.ui.components

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tushar.voidplayer.player.AudioPlayer
import com.tushar.voidplayer.ui.theme.*
import com.tushar.voidplayer.ui.theme.PrimaryText
import com.tushar.voidplayer.ui.theme.SurfaceElevated
import com.tushar.voidplayer.ui.theme.SurfaceVariant
import com.tushar.voidplayer.ui.theme.SurfaceBackground

import com.tushar.voidplayer.data.SongRepository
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
    val bands by player.equalizerBands.collectAsState()
    val currentPreset by player.currentEqPreset.collectAsState()
    val customPresets by player.customEqPresets.collectAsState()
    val bassBoostStrength by player.bassBoostStrength.collectAsState()

    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<com.tushar.voidplayer.utils.UpdateInfo?>(null) }
    var updateStatusMessage by remember { mutableStateOf<String?>(null) }
    var onlineLyricsEnabled by remember { mutableStateOf(false) }
    var isFdroidBuild by remember { mutableStateOf(false) }
    var showSaveEqPreset by remember { mutableStateOf(false) }
    var showEqImportExport by remember { mutableStateOf(false) }
    var eqPresetName by remember { mutableStateOf("") }
    var editingEqPresetId by remember { mutableStateOf<String?>(null) }
    var eqJson by remember { mutableStateOf("") }
    var eqImportMode by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(repository) {
        onlineLyricsEnabled = repository?.isOnlineLyricsEnabled() ?: false
        isFdroidBuild = repository?.isFdroidBuild() ?: false
    }

    // Full screen overlay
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
                .padding(bottom = 24.dp)
        ) {
            // Header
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

            Spacer(modifier = Modifier.height(16.dp))

            AppearanceSection(
                selected = VoidTheme.mode,
                accentColor = accentColor,
                onSelect = { mode ->
                    VoidTheme.mode = mode
                    repository?.setUiTheme(mode.storageKey)
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            val replayGainMode by player.replayGainMode.collectAsState()
            val isAutoVibeEqEnabled by player.isAutoVibeEqEnabled.collectAsState()

            // Dynamic Compressor & ReplayGain Section
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Dynamic compressor", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("Automatically smooth loud and quiet passages", color = Color.Gray, fontSize = 12.sp)
                        }
                        Switch(
                            checked = isNormalizationEnabled,
                            onCheckedChange = { player.toggleNormalization() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = accentColor,
                                checkedTrackColor = accentColor.copy(alpha = 0.5f)
                            )
                        )
                    }
                    Column {
                        Text("ReplayGain", color = PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Apply embedded REPLAYGAIN_TRACK_GAIN / ALBUM_GAIN tags", color = Color.Gray, fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            com.tushar.voidplayer.utils.ReplayGainMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = replayGainMode == mode,
                                    onClick = { player.setReplayGainMode(mode) },
                                    label = { Text(mode.label, maxLines = 1, softWrap = false) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = accentColor,
                                        selectedLabelColor = Color.Black
                                    )
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Playback Speed Selector
            val currentSpeed by player.playbackSpeed.collectAsState()
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Playback Speed", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Current speed: ${currentSpeed}x", color = Color.Gray, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                            FilterChip(
                                selected = currentSpeed == speed,
                                onClick = { player.setPlaybackSpeed(speed) },
                                label = { Text("${speed}x") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = accentColor,
                                    selectedLabelColor = Color.Black
                                )
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Sleep Timer Section
            val isTimerActive by com.tushar.voidplayer.utils.SleepTimerManager.isActive.collectAsState()
            val remainingSecs by com.tushar.voidplayer.utils.SleepTimerManager.remainingSeconds.collectAsState()
            var selectedMinutes by remember { mutableStateOf(0) }
            var gentleFade by remember { mutableStateOf(com.tushar.voidplayer.utils.SleepTimerManager.enableGentleFadeOut) }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Sleep Timer", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            val subtitleText = if (isTimerActive) {
                                if (com.tushar.voidplayer.utils.SleepTimerManager.stopAtEndOfSong) "Stopping at end of song"
                                else "Pausing in ${remainingSecs / 60}m ${remainingSecs % 60}s"
                            } else "Automatically pause playback"
                            Text(subtitleText, color = if (isTimerActive) accentColor else Color.Gray, fontSize = 12.sp)
                        }

                        if (isTimerActive) {
                            TextButton(onClick = { com.tushar.voidplayer.utils.SleepTimerManager.cancel() }) {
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
                                selected = isTimerActive && selectedMinutes == mins && !com.tushar.voidplayer.utils.SleepTimerManager.stopAtEndOfSong,
                                onClick = {
                                    selectedMinutes = mins
                                    com.tushar.voidplayer.utils.SleepTimerManager.startTimer(
                                        minutes = mins,
                                        onFadeVolume = { player.setVolume(it) },
                                        onTimerFinished = { player.pause() }
                                    )
                                },
                                label = { Text("${mins}m") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = accentColor,
                                    selectedLabelColor = Color.Black
                                )
                            )
                        }
                        FilterChip(
                            selected = isTimerActive && com.tushar.voidplayer.utils.SleepTimerManager.stopAtEndOfSong,
                            onClick = {
                                com.tushar.voidplayer.utils.SleepTimerManager.startEndOfSongTimer()
                            },
                            label = { Text("End of Song") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor,
                                selectedLabelColor = Color.Black
                            )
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
                                com.tushar.voidplayer.utils.SleepTimerManager.enableGentleFadeOut = it
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = accentColor,
                                checkedTrackColor = accentColor.copy(alpha = 0.5f)
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Hardware Bass Booster Section
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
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
                            text = "${(bassBoostStrength / 10)}%",
                            color = accentColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Slider(
                        value = bassBoostStrength.toFloat(),
                        onValueChange = { player.setBassBoostStrength(it.toInt()) },
                        valueRange = 0f..1000f,
                        colors = SliderDefaults.colors(
                            thumbColor = accentColor,
                            activeTrackColor = accentColor,
                            inactiveTrackColor = Color.DarkGray
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Legal & About Section
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    TextButton(onClick = { showTerms = true }) {
                        Text("TERMS OF SERVICE", color = accentColor, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { showPrivacy = true }) {
                        Text("PRIVACY POLICY", color = accentColor, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Updates & App Info
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Online lyrics", color = PrimaryText, fontWeight = FontWeight.SemiBold)
                            Text("Allow optional LRCLIB searches", color = SecondaryText, fontSize = 12.sp)
                        }
                        Switch(
                            checked = onlineLyricsEnabled,
                            onCheckedChange = { enabled ->
                                onlineLyricsEnabled = enabled
                                scope.launch { repository?.setOnlineLyricsEnabled(enabled) }
                            }
                        )
                    }
                    if (onlineLyricsEnabled) {
                        Text(
                            "When you request lyrics, the track title and artist are sent to LRCLIB. No listening history is sent.",
                            color = SecondaryText,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Void Player v${repository?.appVersionName().orEmpty()}", color = PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        val statusText = updateStatusMessage ?: if (isFdroidBuild) "Updates are managed by your F-Droid client." else "Tap to check for new releases on GitHub."
                        Text(statusText, color = if (updateStatusMessage != null) accentColor else Color.Gray, fontSize = 12.sp)
                    }

                    if (isFdroidBuild) {
                        Text("F-Droid", color = PrimaryText, fontSize = 12.sp)
                    } else if (isCheckingUpdate) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), color = accentColor, strokeWidth = 2.dp)
                    } else {
                        Button(
                            onClick = {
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
                                        } catch (e: Throwable) {
                                            updateStatusMessage = "Check failed: offline or connection error"
                                        } finally {
                                            isCheckingUpdate = false
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.1f)),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Check Updates", color = PrimaryText, fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Equalizer Section
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                color = SurfaceElevated,
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("EQUALIZER", color = accentColor, fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 0.8.sp)
                        TextButton(onClick = {
                            player.resetEqualizer()
                            player.setBassBoostStrength(0)
                        }) {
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
                            onCheckedChange = { player.setAutoVibeEqEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = accentColor,
                                checkedTrackColor = accentColor.copy(alpha = 0.5f)
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Preset Chips
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Flat", "Bass Boost", "Vocal Pop", "Electronic", "Rock", "Acoustic").forEach { preset ->
                            FilterChip(
                                selected = currentPreset.equals(preset, ignoreCase = true),
                                onClick = { player.applyEqPreset(preset) },
                                label = { Text(preset, maxLines = 1, softWrap = false) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = accentColor,
                                    selectedLabelColor = Color.Black
                                )
                            )
                        }
                    }

                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        TextButton(
                            onClick = { editingEqPresetId = null; eqPresetName = ""; showSaveEqPreset = true },
                            enabled = bands.isNotEmpty()
                        ) { Text("Save as preset", maxLines = 1, softWrap = false) }
                        TextButton(onClick = {
                            eqJson = player.exportCustomEqPresets()
                            eqImportMode = false
                            showEqImportExport = true
                        }) { Text("Export presets", maxLines = 1, softWrap = false) }
                        TextButton(onClick = {
                            eqJson = ""
                            eqImportMode = true
                            showEqImportExport = true
                        }) { Text("Import presets", maxLines = 1, softWrap = false) }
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
                                    onClick = { player.applyEqPreset(preset.name) },
                                    label = { Text(preset.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                TextButton(onClick = { editingEqPresetId = preset.id; eqPresetName = preset.name; showSaveEqPreset = true }) {
                                    Text("Rename", maxLines = 1, softWrap = false)
                                }
                                TextButton(onClick = { player.deleteCustomEqPreset(preset.id) }) {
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            bands.forEachIndexed { index, band ->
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
                                    val minVal = if (band.minLevel < band.maxLevel) band.minLevel.toFloat() else -1500f
                                    val maxVal = if (band.minLevel < band.maxLevel) band.maxLevel.toFloat() else 1500f
                                    Box(
                                        modifier = Modifier.width(48.dp).height(180.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Slider(
                                            value = band.level.toFloat().coerceIn(minVal, maxVal),
                                            onValueChange = { player.setEqualizerBandLevel(index, it.toInt()) },
                                            valueRange = minVal..maxVal,
                                            modifier = Modifier
                                                .graphicsLayer {
                                                    rotationZ = -90f
                                                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                                                }
                                                .layout { measurable, constraints ->
                                                    val placeable = measurable.measure(
                                                        Constraints(
                                                            minWidth = constraints.minHeight,
                                                            maxWidth = constraints.maxHeight,
                                                            minHeight = constraints.minWidth,
                                                            maxHeight = constraints.maxWidth
                                                        )
                                                    )
                                                    layout(placeable.height, placeable.width) {
                                                        placeable.place(
                                                            x = -(placeable.width - placeable.height) / 2,
                                                            y = (placeable.width - placeable.height) / 2
                                                        )
                                                    }
                                                }
                                                .width(180.dp)
                                                .height(48.dp),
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
                        }
                    }
                }
            }
        }
    }

    if (showSaveEqPreset) {
        AlertDialog(
            onDismissRequest = { showSaveEqPreset = false },
            title = { Text(if (editingEqPresetId == null) "Save equalizer preset" else "Rename equalizer preset") },
            text = {
                OutlinedTextField(
                    value = eqPresetName,
                    onValueChange = { eqPresetName = it.take(40) },
                    label = { Text("Preset name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val editingId = editingEqPresetId
                    if (editingId == null) player.saveCustomEqPreset(eqPresetName)
                    else player.renameCustomEqPreset(editingId, eqPresetName)
                    eqPresetName = ""
                    editingEqPresetId = null
                    showSaveEqPreset = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSaveEqPreset = false }) { Text("Cancel") } }
        )
    }

    if (showEqImportExport) {
        AlertDialog(
            onDismissRequest = { showEqImportExport = false },
            title = { Text(if (eqImportMode) "Import equalizer presets" else "Export equalizer presets") },
            text = {
                OutlinedTextField(
                    value = eqJson,
                    onValueChange = { eqJson = it },
                    label = { Text("JSON") },
                    readOnly = !eqImportMode,
                    minLines = 4
                )
            },
            confirmButton = {
                if (eqImportMode) TextButton(onClick = {
                    if (player.importCustomEqPresets(eqJson)) showEqImportExport = false
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { showEqImportExport = false }) { Text("Close") } }
        )
    }

    if (showTerms) {
        AlertDialog(
            onDismissRequest = { showTerms = false },
            title = { Text("Terms of Service", color = accentColor, fontWeight = FontWeight.Bold) },
            text = { Text("By using VoidPlayer, you agree to use this software 'as-is' according to the MIT License. VoidPlayer is a local media player. You are solely responsible for the media files you play. We do not distribute copyrighted content.", color = PrimaryText) },
            confirmButton = { TextButton(onClick = { showTerms = false }) { Text("OK", color = accentColor) } },
            containerColor = SurfaceElevated
        )
    }

    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = { Text("Privacy Policy", color = accentColor, fontWeight = FontWeight.Bold) },
            text = { Text("VoidPlayer is fully offline. We do not collect, store, or transmit any user data, telemetry, or analytics. Storage permissions are used strictly to read local audio files.", color = PrimaryText) },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text("OK", color = accentColor) } },
            containerColor = SurfaceElevated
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
        Text("Appearance", color = TertiaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp))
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
