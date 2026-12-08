package com.tushar.voidplayer.data

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.model.SongTagEdits
import com.tushar.voidplayer.utils.AudioDspHelpers
import com.tushar.voidplayer.utils.CodecInfo
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File

internal data class ParsedAudioMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val year: Int,
    val trackNumber: Int,
    val genre: String,
    val bpm: Int?,
    val initialKey: String,
    val replayGainTrackDb: Float?,
    val replayGainAlbumDb: Float?,
    val lyrics: String,
    val artworkBytes: ByteArray?
)

internal object JaudioTaggerCodec {

    fun inspectFile(file: File, song: Song): CodecInfo? {
        if (!file.exists() || !file.isFile) return null
        return try {
            val audioFile = AudioFileIO.read(file)
            val header = audioFile.audioHeader ?: return null
            val formatRaw = header.format.orEmpty().uppercase()
            val encoding = header.encodingType.orEmpty().uppercase()
            val format = when {
                "FLAC" in formatRaw || "FLAC" in encoding -> "FLAC"
                "WAV" in formatRaw || "PCM" in encoding -> "WAV"
                "OPUS" in formatRaw || "OPUS" in encoding -> "Opus"
                "VORBIS" in formatRaw || "OGG" in formatRaw -> "OGG"
                "AAC" in formatRaw || "MP4" in formatRaw || song.uri.endsWith(".m4a", ignoreCase = true) -> "AAC"
                "ALAC" in formatRaw || "ALAC" in encoding -> "ALAC"
                else -> formatRaw.ifBlank { "Audio" }
            }
            val lossless = header.isLossless || format in setOf("FLAC", "WAV", "ALAC")
            val sampleRateHz = header.sampleRateAsNumber
            val bitDepth = header.bitsPerSample
            val bitrateKbps = header.bitRateAsNumber.toInt()
            val isHiRes = lossless && (sampleRateHz > 48000 || bitDepth > 16)
            val badge = buildString {
                append(format)
                if (isHiRes) append(" · Hi-Res")
                else if (lossless) append(" · Lossless")
            }
            val srText = if (sampleRateHz > 0) {
                val khz = if (sampleRateHz % 1000 == 0) "${sampleRateHz / 1000}" else String.format("%.1f", sampleRateHz / 1000.0)
                if (bitDepth > 0) "$khz kHz / $bitDepth-bit" else "$khz kHz"
            } else {
                "Unknown"
            }
            val brText = if (bitrateKbps > 0) "$bitrateKbps kbps" else "Variable"
            CodecInfo(
                formatName = format,
                isLossless = lossless,
                isHiRes = isHiRes,
                badgeLabel = badge,
                sampleRateEstimate = srText,
                bitrateEstimate = brText
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun readMetadata(file: File): ParsedAudioMetadata? {
        if (!file.exists() || !file.isFile) return null
        return try {
            val audioFile = AudioFileIO.read(file)
            val header = audioFile.audioHeader
            val tag = audioFile.tag
            val title = tag?.getFirst(FieldKey.TITLE)?.trim().orEmpty()
                .ifBlank { file.nameWithoutExtension }
            val artist = tag?.getFirst(FieldKey.ARTIST)?.trim().orEmpty()
                .ifBlank { "Unknown Artist" }
            val album = tag?.getFirst(FieldKey.ALBUM)?.trim().orEmpty()
                .ifBlank { "Unknown Album" }
            val durationMs = ((header?.trackLength ?: 0) * 1000L).coerceAtLeast(0L)
            val year = tag?.getFirst(FieldKey.YEAR)?.take(4)?.toIntOrNull() ?: 0
            val trackNumber = tag?.getFirst(FieldKey.TRACK)?.substringBefore('/')?.toIntOrNull() ?: 0
            val genre = tag?.getFirst(FieldKey.GENRE)?.trim().orEmpty()
            val bpm = tag?.getFirst(FieldKey.BPM)?.toDoubleOrNull()?.toInt()?.takeIf { it in 20..300 }
            val initialKey = tag?.getFirst(FieldKey.KEY)?.trim().orEmpty()
            val rgTrack = AudioDspHelpers.parseReplayGainDb(readCustomTag(tag, "REPLAYGAIN_TRACK_GAIN"))
            val rgAlbum = AudioDspHelpers.parseReplayGainDb(readCustomTag(tag, "REPLAYGAIN_ALBUM_GAIN"))
            val lyrics = tag?.getFirst(FieldKey.LYRICS)?.trim().orEmpty()
            val art = tag?.firstArtwork?.binaryData
            ParsedAudioMetadata(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                year = year,
                trackNumber = trackNumber,
                genre = genre,
                bpm = bpm,
                initialKey = initialKey,
                replayGainTrackDb = rgTrack,
                replayGainAlbumDb = rgAlbum,
                lyrics = lyrics,
                artworkBytes = art
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun writeTags(file: File, edits: SongTagEdits, coverBytes: ByteArray?): Boolean {
        if (!file.exists() || !file.canWrite()) return false
        return try {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tagOrCreateAndSetDefault
            tag.setField(FieldKey.TITLE, edits.title.trim())
            tag.setField(FieldKey.ARTIST, edits.artist.trim())
            tag.setField(FieldKey.ALBUM, edits.album.trim())
            if (edits.year.isNotBlank()) tag.setField(FieldKey.YEAR, edits.year.trim())
            else tag.deleteField(FieldKey.YEAR)
            if (edits.genre.isNotBlank()) tag.setField(FieldKey.GENRE, edits.genre.trim())
            else tag.deleteField(FieldKey.GENRE)
            if (edits.track.isNotBlank()) tag.setField(FieldKey.TRACK, edits.track.trim())
            else tag.deleteField(FieldKey.TRACK)
            if (edits.bpm.isNotBlank()) tag.setField(FieldKey.BPM, edits.bpm.trim())
            else tag.deleteField(FieldKey.BPM)
            if (edits.musicalKey.isNotBlank()) tag.setField(FieldKey.KEY, edits.musicalKey.trim())
            else tag.deleteField(FieldKey.KEY)
            if (edits.lyrics.isNotBlank()) tag.setField(FieldKey.LYRICS, edits.lyrics)
            else tag.deleteField(FieldKey.LYRICS)
            if (coverBytes != null && coverBytes.isNotEmpty()) {
                val artwork = ArtworkFactory.getNew().apply {
                    binaryData = coverBytes
                    mimeType = if (coverBytes.size >= 4 && coverBytes[0] == 0x89.toByte() && coverBytes[1] == 0x50.toByte()) {
                        "image/png"
                    } else {
                        "image/jpeg"
                    }
                    pictureType = 3
                }
                tag.deleteArtworkField()
                tag.setField(artwork)
            }
            audioFile.commit()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun readCustomTag(tag: org.jaudiotagger.tag.Tag?, key: String): String? {
        if (tag == null) return null
        return try {
            tag.getFirst(key)?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }
}
