package com.tushar.voidplayer.utils

import com.tushar.voidplayer.data.JaudioTaggerCodec
import com.tushar.voidplayer.model.Song
import java.io.File

actual fun inspectPlatformAudioMetadata(song: Song): CodecInfo? =
    JaudioTaggerCodec.inspectFile(File(song.uri), song)
