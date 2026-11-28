package com.tushar.voidplayer.utils

import kotlin.math.pow

enum class ReplayGainMode(val storageKey: String, val label: String) {
    OFF("off", "Off"),
    TRACK("track", "Track"),
    ALBUM("album", "Album");

    companion object {
        fun fromKey(key: String?): ReplayGainMode =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: OFF
    }
}

/** Pure DSP calculations for ReplayGain attenuation and mood-based Auto-vibe EQ selection. */
object AudioDspHelpers {
    private val dbRegex = Regex("""[-+]?\d+(?:\.\d+)?""")

    /** Parses a tag value such as `"-4.35 dB"` or `"+1.2"` into finite decibels in `-30f..30f`. */
    fun parseReplayGainDb(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw.replace('\u2212', '-').trim()
        val match = dbRegex.find(normalized) ?: return null
        val value = match.value.toFloatOrNull() ?: return null
        if (!value.isFinite() || value < -30f || value > 30f) return null
        return value
    }

    /** Picks either track or album gain according to [mode], falling back cleanly when one tag is missing. */
    fun selectReplayGainDb(mode: ReplayGainMode, trackGainDb: Float?, albumGainDb: Float?): Float? = when (mode) {
        ReplayGainMode.OFF -> null
        ReplayGainMode.TRACK -> trackGainDb ?: albumGainDb
        ReplayGainMode.ALBUM -> albumGainDb ?: trackGainDb
    }

    /**
     * Converts ReplayGain dB into a scalar playback volume multiplier (`10^(dB/20)`).
     * When [preventClipping] is enabled (default), positive gains are capped at `1.0f` because
     * Android ExoPlayer `player.volume` scales within `0f..1f`.
     */
    fun replayGainToVolumeMultiplier(
        gainDb: Float?,
        preampDb: Float = 0f,
        preventClipping: Boolean = true
    ): Float {
        if (gainDb == null || !gainDb.isFinite() || !preampDb.isFinite()) return 1.0f
        val totalDb = (gainDb + preampDb).coerceIn(-30f, 30f)
        val linear = 10.0.pow(totalDb / 20.0).toFloat()
        val upper = if (preventClipping) 1.0f else 2.0f
        return linear.coerceIn(0.05f, upper)
    }

    /**
     * Maps an SML category id or display title to one of the player's built-in EQ preset names.
     */
    fun autoVibeEqPresetForCategory(categoryIdOrTitle: String?): String {
        val key = categoryIdOrTitle.orEmpty().trim().lowercase()
        return when {
            key.isEmpty() -> "Flat"
            key == "late_night_drive" || key.contains("drive") || key.contains("synthwave") -> "Electronic"
            key == "night_vibes" || key.contains("night") || key.contains("lo-fi") || key.contains("lofi") -> "Acoustic"
            key == "high_energy" || key.contains("high energy") || key.contains("workout") -> "Bass Boost"
            key == "deep_focus" || key.contains("focus") || key.contains("study") -> "Acoustic"
            key == "acoustic_folk" || key.contains("acoustic") || key.contains("folk") -> "Acoustic"
            key == "romance" || key.contains("romance") || key.contains("heartfelt") -> "Vocal Pop"
            key == "euphoric_pop" || key.contains("euphoric") || key.contains("pop") -> "Vocal Pop"
            key == "late_night_drive" || key.contains("drive") || key.contains("synthwave") -> "Electronic"
            key == "extended" || key.contains("extended") || key.contains("masterpiece") -> "Electronic"
            key == "heavy_metal" || key.contains("metal") || key.contains("hardcore") -> "Rock"
            else -> "Flat"
        }
    }
}
