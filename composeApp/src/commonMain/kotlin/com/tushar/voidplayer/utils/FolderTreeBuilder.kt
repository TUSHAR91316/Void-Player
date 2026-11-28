package com.tushar.voidplayer.utils

import com.tushar.voidplayer.model.Song

data class FolderNode(
    val path: String,
    val name: String,
    val parentPath: String,
    val directSongs: List<Song>,
    val subfolders: List<FolderNode>,
    val totalSongCount: Int
)

data class FlatFolderEntry(
    val node: FolderNode,
    val depth: Int
)

/** Builds a sorted hierarchical folder tree from each [Song.folderPath]. */
object FolderTreeBuilder {
    const val ROOT_LABEL = "Root Folder"

    fun normalizeFolderPath(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.replace('\\', '/')
            .split('/')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .joinToString("/")
    }

    fun build(songs: List<Song>): List<FolderNode> {
        if (songs.isEmpty()) return emptyList()

        val directByPath = LinkedHashMap<String, MutableList<Song>>()
        val allPaths = LinkedHashSet<String>()

        for (song in songs) {
            val normalized = normalizeFolderPath(song.folderPath)
            directByPath.getOrPut(normalized) { mutableListOf() }.add(song)
            if (normalized.isEmpty()) {
                allPaths.add("")
            } else {
                var prefix = ""
                for (segment in normalized.split('/')) {
                    prefix = if (prefix.isEmpty()) segment else "$prefix/$segment"
                    allPaths.add(prefix)
                }
            }
        }

        val childrenByParent = HashMap<String, MutableList<String>>()
        val topLevelPaths = mutableListOf<String>()

        for (path in allPaths) {
            if (path.isEmpty() || !path.contains('/')) {
                topLevelPaths.add(path)
            } else {
                val parent = path.substringBeforeLast('/')
                childrenByParent.getOrPut(parent) { mutableListOf() }.add(path)
            }
        }

        fun buildNode(path: String): FolderNode {
            val parent = if ('/' in path) path.substringBeforeLast('/') else ""
            val name = when {
                path.isEmpty() -> ROOT_LABEL
                '/' in path -> path.substringAfterLast('/')
                else -> path
            }
            val subNodes = childrenByParent[path].orEmpty()
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.substringAfterLast('/') })
                .map(::buildNode)
            val direct = directByPath[path].orEmpty()
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            val total = direct.size + subNodes.sumOf { it.totalSongCount }
            return FolderNode(
                path = path,
                name = name,
                parentPath = parent,
                directSongs = direct,
                subfolders = subNodes,
                totalSongCount = total
            )
        }

        return topLevelPaths
            .sortedWith(compareBy<String> { it.isEmpty() }.thenBy(String.CASE_INSENSITIVE_ORDER) { it })
            .map(::buildNode)
    }

    fun songsInSubtree(node: FolderNode): List<Song> {
        if (node.subfolders.isEmpty()) return node.directSongs
        val result = ArrayList<Song>(node.totalSongCount)
        result.addAll(node.directSongs)
        for (child in node.subfolders) {
            result.addAll(songsInSubtree(child))
        }
        return result
    }

    fun flatten(roots: List<FolderNode>, depth: Int = 0): List<FlatFolderEntry> {
        val result = mutableListOf<FlatFolderEntry>()
        for (node in roots) {
            result.add(FlatFolderEntry(node, depth))
            result.addAll(flatten(node.subfolders, depth + 1))
        }
        return result
    }
}
