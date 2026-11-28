package com.tushar.voidplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tushar.voidplayer.data.SongRepository
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.player.AudioPlayer
import com.tushar.voidplayer.ui.theme.PrimaryText
import com.tushar.voidplayer.ui.theme.SecondaryText
import com.tushar.voidplayer.ui.theme.SurfaceElevated
import com.tushar.voidplayer.utils.FolderNode
import com.tushar.voidplayer.utils.FolderTreeBuilder

@Composable
fun FolderBrowserView(
    songs: List<Song>,
    currentSong: Song?,
    player: AudioPlayer,
    repository: SongRepository,
    accentColor: Color,
    onToggleFavorite: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onCreatePlaylistFromFolder: (folderName: String, folderSongs: List<Song>) -> Unit
) {
    val roots = remember(songs) { FolderTreeBuilder.build(songs) }
    var currentPath by remember { mutableStateOf<String?>(null) }

    val selectedNode = remember(roots, currentPath) {
        currentPath?.let { target -> findFolderNode(roots, target) }
    }

    val visibleSubfolders = selectedNode?.subfolders ?: roots
    val visibleSongs = selectedNode?.directSongs.orEmpty()
    val subtreeSongs = remember(selectedNode, songs) {
        if (selectedNode != null) FolderTreeBuilder.songsInSubtree(selectedNode) else songs
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Breadcrumb & Back bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (selectedNode != null) {
                    IconButton(
                        onClick = {
                            currentPath = selectedNode.parentPath.ifEmpty { null }
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Up one folder",
                            tint = PrimaryText
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Filled.Folder,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
                Column {
                    Text(
                        text = selectedNode?.name ?: "All Folders",
                        color = PrimaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = selectedNode?.path?.ifBlank { "Root" } ?: "${roots.size} folders • ${songs.size} tracks",
                        color = SecondaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Folder action bar
        if (subtreeSongs.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { player.playFromList(subtreeSongs, subtreeSongs.first()) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = accentColor,
                        contentColor = Color.Black
                    )
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Play", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        val shuffled = subtreeSongs.shuffled()
                        player.playFromList(shuffled, shuffled.first())
                    }
                ) {
                    Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Shuffle", fontSize = 12.sp)
                }
                IconButton(
                    onClick = { subtreeSongs.forEach(player::addToQueue) },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = "Add folder to queue",
                        tint = PrimaryText
                    )
                }
                if (selectedNode != null) {
                    IconButton(
                        onClick = { onCreatePlaylistFromFolder(selectedNode.name, subtreeSongs) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = "Create playlist from folder",
                            tint = PrimaryText
                        )
                    }
                }
            }
        }

        if (visibleSubfolders.isEmpty() && visibleSongs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No audio folders found", color = SecondaryText)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 160.dp, top = 4.dp)
            ) {
                items(visibleSubfolders, key = { "dir:${it.path}" }) { folder ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .clickable { currentPath = folder.path }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Folder,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = folder.name,
                                color = PrimaryText,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    if (folder.subfolders.isNotEmpty()) append("${folder.subfolders.size} subfolders • ")
                                    append("${folder.totalSongCount} tracks")
                                },
                                color = SecondaryText,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                items(visibleSongs, key = { "song:${it.id}" }) { song ->
                    SongItem(
                        song = song,
                        repository = repository,
                        isPlaying = song.id == currentSong?.id,
                        accentColor = accentColor,
                        onToggleFavorite = onToggleFavorite,
                        onAddToPlaylist = onAddToPlaylist,
                        onAddToQueue = player::addToQueue,
                        onPlayNext = { player.playNext(it) },
                        onClick = { player.playFromList(subtreeSongs, song) }
                    )
                }
            }
        }
    }
}

private fun findFolderNode(nodes: List<FolderNode>, path: String): FolderNode? {
    for (node in nodes) {
        if (node.path == path) return node
        findFolderNode(node.subfolders, path)?.let { return it }
    }
    return null
}
