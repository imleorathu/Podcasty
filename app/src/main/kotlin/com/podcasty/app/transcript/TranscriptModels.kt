/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.transcript

import kotlinx.serialization.Serializable

/**
 * Word-level synchronization timestamp within a [TranscriptCue].
 *
 * - When [isApproximate] is `false`, [startMs] and [endMs] come from genuine word timestamps
 *   (Enhanced LRC `<mm:ss.xx>`, Timed TTML `<span>`, WebVTT `<mm:ss.xxx>`, or word-timed Podcast JSON).
 * - When [isApproximate] is `true`, timing is clearly marked as estimated and never presented as exact.
 */
@Serializable
data class TimedWord(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val isApproximate: Boolean = false,
)

@Serializable
data class TranscriptCue(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
    val translation: String? = null,
    val words: List<TimedWord> = emptyList(),
) {
    val hasGenuineWordTiming: Boolean
        get() = words.isNotEmpty() && words.any { !it.isApproximate && it.startMs >= 0L && it.endMs > it.startMs }

    val hasAnyWordTiming: Boolean
        get() = words.isNotEmpty() && words.any { it.startMs >= 0L && it.endMs > it.startMs }
}

enum class TranscriptFormat(val key: String, val label: String) {
    Lrc("lrc", "LRC"),
    EnhancedLrc("elrc", "Enhanced LRC"),
    Ttml("ttml", "Timed TTML"),
    Srt("srt", "SRT"),
    WebVtt("vtt", "WebVTT"),
    PodcastJson("json", "Podcast JSON"),
    PlainText("plain", "Plain text"),
    ;

    companion object {
        fun fromKey(key: String?): TranscriptFormat =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: PlainText
    }
}

enum class TranscriptSource(val key: String, val label: String) {
    Seed("seed", "Built-in"),
    RssCreator("rss", "Creator RSS transcript"),
    AuthorizedImport("imported", "Imported transcript"),
    EmbeddedTag("embedded", "Embedded audio lyrics"),
    ;

    companion object {
        fun fromKey(key: String?): TranscriptSource =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AuthorizedImport
    }
}

data class TranscriptDocument(
    val episodeId: String,
    val language: String = "en",
    val format: TranscriptFormat = TranscriptFormat.PlainText,
    val source: TranscriptSource = TranscriptSource.AuthorizedImport,
    val cues: List<TranscriptCue> = emptyList(),
    val offsetMs: Long = 0L,
) {
    val isTimed: Boolean
        get() = cues.any { it.startMs >= 0L && it.endMs > it.startMs }

    val hasWordTiming: Boolean
        get() = cues.any { it.hasGenuineWordTiming }
}

data class CaptionSyncSnapshot(
    val episodeId: String = "",
    val language: String = "en",
    val activeCueIndex: Int = -1,
    val activeCue: TranscriptCue? = null,
    val activeWordIndex: Int = -1,
    val activeWord: TimedWord? = null,
    val activeWordProgress: Float = 0f,
    val previousCue: TranscriptCue? = null,
    val nextCue: TranscriptCue? = null,
    val nextCueStartMs: Long? = null,
    val totalCues: Int = 0,
    val isTimed: Boolean = false,
    val hasWordTiming: Boolean = false,
    val syncOffsetMs: Long = 0L,
)
