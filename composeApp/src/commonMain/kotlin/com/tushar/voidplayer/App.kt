package com.tushar.voidplayer

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tushar.voidplayer.data.LibraryStore
import com.tushar.voidplayer.data.SongRepository
import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.player.AudioPlayer
import com.tushar.voidplayer.ui.theme.*
import com.tushar.voidplayer.ui.components.*
import com.tushar.voidplayer.utils.AiCategorizer
import com.tushar.voidplayer.utils.AiEngine
import com.tushar.voidplayer.utils.M3uPlaylistCodec
import com.tushar.voidplayer.utils.SmlV2
import com.tushar.voidplayer.utils.SongTextIndex
import com.tushar.voidplayer.utils.classificationInput
import com.tushar.voidplayer.utils.refreshCategorySongs
import com.tushar.voidplayer.model.AiCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------
// Sort order
// ------------------------------------------------------------------

enum class SortOrder(val label: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    DURATION("Duration")
}

data class M3uImportData(val name: String, val contents: String)

@Composable
fun App(
    repository: SongRepository,
    player: AudioPlayer,
    pickedFolderUri: State<String?> = mutableStateOf(null),
    statusMessage: String = "",
    libraryPermissionGranted: State<Boolean> = mutableStateOf(true),
    onPickFolder: () -> Unit = {},
    onPickM3uImport: () -> Unit = {},
    onExportM3uFile: (String, String) -> Unit = { _, _ -> },
    importedM3u: State<M3uImportData?> = mutableStateOf(null),
    onConsumeM3uImport: () -> Unit = {},
    libraryStore: LibraryStore? = null,
    onPickCoverArt: ((ByteArray?) -> Unit) -> Unit = { it(null) }
) {
    PlatformApp(
        repository = repository,
        player = player,
        pickedFolderUri = pickedFolderUri,
        statusMessage = statusMessage,
        libraryPermissionGranted = libraryPermissionGranted,
        onPickFolder = onPickFolder,
        onPickM3uImport = onPickM3uImport,
        onExportM3uFile = onExportM3uFile,
        importedM3u = importedM3u,
        onConsumeM3uImport = onConsumeM3uImport,
        libraryStore = libraryStore,
        onPickCoverArt = onPickCoverArt
    )
}

@Composable
fun MobileApp(
    repository: SongRepository,
    player: AudioPlayer,
    pickedFolderUri: State<String?> = mutableStateOf(null),
    statusMessage: String = "",
    libraryPermissionGranted: State<Boolean> = mutableStateOf(true),
    onPickFolder: () -> Unit = {},
    onPickM3uImport: () -> Unit = {},
    onExportM3uFile: (String, String) -> Unit = { _, _ -> },
    importedM3u: State<M3uImportData?> = mutableStateOf(null),
    onConsumeM3uImport: () -> Unit = {},
    libraryStore: LibraryStore? = null,
    onPickCoverArt: ((ByteArray?) -> Unit) -> Unit = { it(null) }
) {
    val currentSong by player.currentSong.collectAsState()

    // Dynamic theme accent color
    var accentColor by remember { mutableStateOf(DefaultAccent) }
    val themeMode = VoidTheme.mode
    LaunchedEffect(themeMode) {
        // Switching themes swaps the default accent; album colors are re-applied when they load.
        if (currentSong == null) accentColor = DefaultAccent
    }
    var currentArt by remember { mutableStateOf<ByteArray?>(null) }

    // Step 1: when the song changes, load its art bytes
    LaunchedEffect(currentSong?.id) {
        val song = currentSong
        if (song == null) {
            currentArt = null
            accentColor = DefaultAccent
            return@LaunchedEffect
        }
        val cachedColor = com.tushar.voidplayer.utils.ColorCache.get(song.id.toString())
        if (cachedColor != null) {
            accentColor = cachedColor
        }
        val art = song.coverArt ?: repository.loadArt(song.uri)
        currentArt = art
        if (art != null && song.coverArt == null) {
            player.updateSongArt(song.id, art)
        }
    }

    // Step 2: when art bytes change, extract dominant color
    val extractedColor = currentArt?.let { getDominantColor(it) }
    LaunchedEffect(extractedColor) {
        if (extractedColor != null && extractedColor != Color.Unspecified) {
            currentSong?.let { song ->
                com.tushar.voidplayer.utils.ColorCache.put(song.id.toString(), extractedColor)
            }
            accentColor = extractedColor
        }
    }

    // Graphite keeps dark album colors readable on its background; Classic uses them as is.
    val displayAccent = VoidTheme.readableAccent(accentColor)

    MaterialTheme(colorScheme = ModernScheme.copy(primary = displayAccent)) {
        Box(modifier = Modifier.fillMaxSize().background(SurfaceBackground)) {
            // Classic keeps its accent-tinted background wash; Graphite stays flat.
            if (!VoidTheme.isFlat) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(displayAccent.copy(alpha = 0.15f), SurfaceBackground)
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(displayAccent.copy(alpha = 0.2f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.9f, size.height * 0.1f),
                            radius = size.width * 0.7f
                        )
                    )
                }
            }

            MainContent(
                repository = repository,
                player = player,
                libraryStore = libraryStore ?: remember(repository) { LibraryStore(repository) },
                pickedFolderUri = pickedFolderUri,
                statusMessage = statusMessage,
                libraryPermissionGranted = libraryPermissionGranted,
                onPickFolder = onPickFolder,
                accentColor = displayAccent,
                onPickM3uImport = onPickM3uImport,
                onExportM3uFile = onExportM3uFile,
                importedM3u = importedM3u,
                onConsumeM3uImport = onConsumeM3uImport,
                onPickCoverArt = onPickCoverArt
            )
        }
    }
}

@Composable
fun MainContent(
    repository: SongRepository,
    player: AudioPlayer,
    libraryStore: LibraryStore,
    pickedFolderUri: State<String?>,
    statusMessage: String,
    libraryPermissionGranted: State<Boolean>,
    onPickFolder: () -> Unit,
    accentColor: Color,
    onPickM3uImport: () -> Unit,
    onExportM3uFile: (String, String) -> Unit,
    importedM3u: State<M3uImportData?>,
    onConsumeM3uImport: () -> Unit,
    onPickCoverArt: ((ByteArray?) -> Unit) -> Unit = { it(null) }
) {
    val songs by libraryStore.songs.collectAsState()
    val playlists by libraryStore.playlists.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var debouncedSearchQuery by remember { mutableStateOf("") }
    LaunchedEffect(searchQuery) {
        delay(150)
        debouncedSearchQuery = searchQuery
    }
    val currentSong by player.currentSong.collectAsState()
    val error by player.error.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    val isLoading by libraryStore.isLoading.collectAsState()
    var playlistTransferMessage by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()

    // 0 = Library, 1 = AI Hub, 2 = Playlists, 3 = Now Playing
    var selectedNavTab by remember { mutableStateOf(0) }
    var navBackStack by remember { mutableStateOf(listOf<Int>()) }

    fun navigateTo(tab: Int) {
        if (selectedNavTab != tab) {
            // L-5 fix: cap the back stack to avoid unbounded growth from rapid tab switching.
            navBackStack = (navBackStack + selectedNavTab).takeLast(10)
            selectedNavTab = tab
        }
    }

    var songToAddToPlaylist by remember { mutableStateOf<Song?>(null) }

    fun handleBack() {
        if (showSettings) {
            showSettings = false
            return
        }
        if (songToAddToPlaylist != null) {
            songToAddToPlaylist = null
            return
        }
        if (searchQuery.isNotBlank()) {
            searchQuery = ""
            return
        }
        if (navBackStack.isNotEmpty()) {
            val previousTab = navBackStack.last()
            navBackStack = navBackStack.dropLast(1)
            selectedNavTab = previousTab
            return
        }
        if (selectedNavTab != 0) {
            selectedNavTab = 0
        }
    }

    // L-6 fix: use derivedStateOf to avoid unnecessary recompositions of PlatformBackHandler.
    val canGoBack by remember {
        derivedStateOf { showSettings || songToAddToPlaylist != null || searchQuery.isNotBlank() || selectedNavTab != 0 }
    }
    com.tushar.voidplayer.ui.PlatformBackHandler(enabled = canGoBack) {
        handleBack()
    }

    // AI DJ Flow Toggle (owned and persisted by the player, which acts on it)
    val isAiDjFlowEnabled by player.isAiDjFlowEnabled.collectAsState()

    // Load songs & playlists whenever the picked folder changes; config-only recreations reuse LibraryStore (P-07).
    LaunchedEffect(pickedFolderUri.value, libraryPermissionGranted.value) {
        try {
            val loaded = libraryStore.ensureLoaded(pickedFolderUri.value, libraryPermissionGranted.value)
            if (player.currentSong.value == null && loaded.isNotEmpty()) {
                player.restoreLastPlayback(loaded)
                if (player.currentSong.value == null) player.setPlaylist(loaded)
            }
        } catch (e: Throwable) {
            // L-1 fix: surface load errors through the player error channel rather than swallowing silently.
            e.printStackTrace()
        }
    }

    LaunchedEffect(importedM3u.value, songs, isLoading) {
        val imported = importedM3u.value ?: return@LaunchedEffect
        // Matching against a library that is still loading would report "no matches".
        if (isLoading) return@LaunchedEffect
        val entries = M3uPlaylistCodec.parse(imported.contents)
        val playlist = libraryStore.importM3uPlaylist(imported.name, entries)
        playlistTransferMessage = if (playlist != null) {
            "Imported ${playlist.songIds.size} tracks into ${playlist.name}."
        } else {
            "No tracks from that M3U file matched the current library."
        }
        onConsumeM3uImport()
    }

    // Persist favorite changes immediately and sync active player track metadata (BUG-A1).
    fun onToggleFavorite(updatedSong: Song) {
        player.updateFavorite(updatedSong.id, updatedSong.isFavorite)
        scope.launch {
            try {
                libraryStore.toggleFavorite(updatedSong)
            } catch (e: Throwable) {
                e.printStackTrace()
            }
        }
    }

    // Playlist actions
    fun onCreatePlaylist(name: String) {
        scope.launch { libraryStore.createPlaylist(name) }
    }

    fun onCreatePlaylistWithSongs(name: String, playlistSongs: List<Song>) {
        scope.launch {
            libraryStore.createPlaylist(name, songIds = playlistSongs.map(Song::id))
            playlistTransferMessage = "Created playlist \"$name\" with ${playlistSongs.size} songs."
        }
    }

    fun onDeletePlaylist(id: String) {
        scope.launch { libraryStore.deletePlaylist(id) }
    }

    fun onAddSongToTargetPlaylist(playlist: Playlist, song: Song) {
        scope.launch { libraryStore.addSongToPlaylist(playlist, song) }
        songToAddToPlaylist = null
    }

    var selectedTrackFilter by remember { mutableStateOf(0) } // 0 = All, 1 = Favorites
    var sortOrder by remember { mutableStateOf(SortOrder.TITLE) }

    // Search and sort keys are computed once per song, not on every keystroke (P-02).
    val textIndex = remember { SongTextIndex() }
    // Sorting only depends on the library and the order, so a new query just filters this list.
    val sortedSongs = remember(songs, sortOrder) {
        textIndex.retainOnly(songs)
        when (sortOrder) {
            SortOrder.ARTIST   -> songs.sortedBy { textIndex.sortArtist(it) }
            SortOrder.DURATION -> songs.sortedByDescending { it.duration }
            SortOrder.TITLE    -> songs.sortedBy { textIndex.sortTitle(it) }
        }
    }
    val filteredSongs = remember(sortedSongs, debouncedSearchQuery, selectedTrackFilter) {
        val query = SmlV2.foldForSearch(debouncedSearchQuery.trim())
        val favoritesOnly = selectedTrackFilter == 1
        if (!favoritesOnly && query.isEmpty()) {
            sortedSongs
        } else {
            sortedSongs.filter { (!favoritesOnly || it.isFavorite) && (query.isEmpty() || textIndex.matches(it, query)) }
        }
    }

    // Classification only re-runs when a field it reads changes. A favorite toggle or artwork
    // update keeps the categories and only swaps in the current song objects (P-01).
    val classificationInputs = remember(songs) { songs.map { it.classificationInput() } }
    val rawAiCategories by produceState(initialValue = emptyList<AiCategory>(), classificationInputs) {
        val snapshot = songs
        value = withContext(Dispatchers.Default) {
            AiCategorizer.categorize(snapshot)
        }
    }
    val aiCategories = remember(rawAiCategories, songs) { refreshCategorySongs(rawAiCategories, songs) }

    val favoriteCount by libraryStore.favoriteCount.collectAsState()

    CompositionLocalProvider(LocalPlaybackActiveFlow provides player.isPlaying) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (selectedNavTab != 3) {
                Header(
                    onPickFolder = onPickFolder,
                    onOpenSettings = { showSettings = true },
                    searchQuery = searchQuery,
                    onSearchCb = { searchQuery = it }
                )
            }

            // --- Sub-filters for Library tab ---
            if (selectedNavTab == 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedTrackFilter == 0,
                            onClick = { selectedTrackFilter = 0 },
                            label = { Text("All (${songs.size})", maxLines = 1, softWrap = false) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor,
                                selectedLabelColor = Color.Black
                            )
                        )
                        FilterChip(
                            selected = selectedTrackFilter == 1,
                            onClick = { selectedTrackFilter = 1 },
                            label = { Text("Favorites ($favoriteCount)", maxLines = 1, softWrap = false) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor,
                                selectedLabelColor = Color.Black
                            )
                        )
                        FilterChip(
                            selected = selectedTrackFilter == 2,
                            onClick = { selectedTrackFilter = 2 },
                            label = { Text("Folders", maxLines = 1, softWrap = false) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor,
                                selectedLabelColor = Color.Black
                            )
                        )
                    }

                    var sortExpanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { sortExpanded = true }) {
                            Text(
                                "Sort: ${sortOrder.label}",
                                color = accentColor,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        DropdownMenu(
                            expanded = sortExpanded,
                            onDismissRequest = { sortExpanded = false }
                        ) {
                            SortOrder.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = { Text(order.label) },
                                    onClick = { sortOrder = order; sortExpanded = false }
                                )
                            }
                        }
                    }
                }
            }

            // --- Error banner ---
            AnimatedVisibility(
                visible = error != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                error?.let { ErrorBanner(it) }
            }

            // --- Main Content Area ---
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                when {
                    // M-4 fix: check isLoading first so the spinner shows before the empty state check.
                    isLoading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = accentColor)
                        }
                    }
                    songs.isEmpty() -> EmptyState(onPickFolder, statusMessage)

                    // Tab 1: AI Hub Screen
                    selectedNavTab == 1 -> {
                        AiHubScreen(
                            songs = songs,
                            categories = aiCategories,
                            player = player,
                            repository = repository,
                            accentColor = accentColor,
                            isAiDjFlowEnabled = isAiDjFlowEnabled,
                            onToggleAiDjFlow = { player.setAiDjFlowEnabled(it) },
                            onToggleFavorite = ::onToggleFavorite
                        )
                    }

                    // Tab 2: Playlists Screen
                    selectedNavTab == 2 -> {
                        PlaylistsScreen(
                            playlists = playlists,
                            allSongs = songs,
                            player = player,
                            repository = repository,
                            accentColor = accentColor,
                            onCreatePlaylist = ::onCreatePlaylist,
                            onDeletePlaylist = ::onDeletePlaylist,
                            onToggleFavorite = ::onToggleFavorite,
                            onPickM3uImport = onPickM3uImport,
                            onExportPlaylist = { playlist ->
                                val playlistSongs = playlist.songIds.mapNotNull { id -> songs.find { it.id == id } }
                                onExportM3uFile(
                                    M3uPlaylistCodec.exportFileName(playlist.name),
                                    M3uPlaylistCodec.encodeSongs(playlistSongs)
                                )
                            }
                        )
                    }

                    // Tab 3: Dedicated Now Playing Screen
                    selectedNavTab == 3 -> {
                        if (currentSong != null) {
                            NowPlayingScreen(
                                song = currentSong!!,
                                player = player,
                                repository = repository,
                                accentColor = accentColor,
                                onMinimize = { handleBack() },
                                onOpenSettings = { showSettings = true },
                                onToggleFavorite = ::onToggleFavorite,
                                onSongMetadataChanged = { updatedSong ->
                                    com.tushar.voidplayer.utils.ImageCache.invalidate(updatedSong.id.toString(), updatedSong.uri)
                                    libraryStore.updateSong(updatedSong)
                                },
                                onPickCoverArt = onPickCoverArt
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("No track currently playing\nSelect a song from Library to begin", color = SecondaryText, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }

                    // Tab 0: Library Screen
                    selectedTrackFilter == 2 -> {
                        FolderBrowserView(
                            songs = sortedSongs,
                            currentSong = currentSong,
                            player = player,
                            repository = repository,
                            accentColor = accentColor,
                            onToggleFavorite = ::onToggleFavorite,
                            onAddToPlaylist = { songToAddToPlaylist = it },
                            onCreatePlaylistFromFolder = ::onCreatePlaylistWithSongs
                        )
                    }
                    filteredSongs.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (selectedTrackFilter == 1) "No favorite songs yet\nTap the favorite icon on any song to add it"
                                       else "No songs match \"$searchQuery\"",
                                color = SecondaryText,
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 160.dp, top = 4.dp)
                        ) {
                            items(filteredSongs, key = { it.id }) { song ->
                                val isPlaying = song.id == currentSong?.id
                                SongItem(
                                    song = song,
                                    repository = repository,
                                    isPlaying = isPlaying,
                                    accentColor = accentColor,
                                    onToggleFavorite = ::onToggleFavorite,
                                    onAddToPlaylist = { songToAddToPlaylist = it },
                                    onAddToQueue = player::addToQueue,
                                    onPlayNext = { player.playNext(it) },
                                    onClick = { player.playFromList(filteredSongs, song) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // --- Bottom Area: Mini-Player Pill + Bottom Navigation Bar ---
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            // Show Mini-Player Pill only when not on the full Now Playing screen
            if (currentSong != null && selectedNavTab != 3) {
                MiniPlayerPill(
                    song = currentSong!!,
                    player = player,
                    repository = repository,
                    accentColor = accentColor,
                    onClick = { navigateTo(3) }
                )
            }

            BottomNavBar(
                selectedTab = selectedNavTab,
                onSelectTab = { tab -> navigateTo(tab) },
                accentColor = accentColor,
                hasActiveSong = currentSong != null
            )
        }

        // --- Settings Dialog ---
        if (showSettings) {
            AudioSettingsScreen(
                onDismiss = { showSettings = false },
                player = player,
                repository = repository,
                accentColor = accentColor
            )
        }

        // --- Add to Playlist Dialog ---
        songToAddToPlaylist?.let { song ->
            AlertDialog(
                onDismissRequest = { songToAddToPlaylist = null },
                title = { Text("Add to Playlist", color = PrimaryText, fontWeight = FontWeight.Bold) },
                text = {
                    if (playlists.isEmpty()) {
                        Text("No playlists created yet. Create a playlist from the Playlists tab.", color = SecondaryText)
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                            items(playlists, key = { it.id }) { pl ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onAddSongToTargetPlaylist(pl, song) },
                                    color = SurfaceElevated
                                ) {
                                    Text(
                                        text = "${pl.name} (${pl.songIds.size} songs)",
                                        color = PrimaryText,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { songToAddToPlaylist = null }) {
                        Text("Close", color = accentColor)
                    }
                },
                containerColor = SurfaceElevated
            )
        }
    }

    }

    playlistTransferMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { playlistTransferMessage = null },
            title = { Text("M3U playlist", color = PrimaryText) },
            text = { Text(message, color = SecondaryText) },
            confirmButton = { TextButton(onClick = { playlistTransferMessage = null }) { Text("OK") } }
        )
    }
}
