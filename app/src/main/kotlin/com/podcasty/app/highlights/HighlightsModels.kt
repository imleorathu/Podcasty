/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.highlights

import androidx.compose.runtime.Immutable
import com.podcasty.app.database.HighlightCollectionEntity
import com.podcasty.app.database.MediaBookmarkEntity
import com.podcasty.app.database.RepeatRangeEntity
import com.podcasty.app.database.TimestampedNoteEntity
import com.podcasty.app.database.TranscriptQuoteEntity
import com.podcasty.app.domain.Episode
import com.podcasty.app.streaming.PodcastSourceResolver
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val MinAbRepeatDurationMs = 500L

enum class HighlightItemType(val id: String, val displayName: String) {
    BOOKMARK("BOOKMARK", "Bookmark"),
    NOTE("NOTE", "Personal Note"),
    QUOTE("QUOTE", "Saved Quote"),
    REPEAT_RANGE("REPEAT_RANGE", "A–B Loop"),
    ;

    companion object {
        fun fromId(id: String?): HighlightItemType =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BOOKMARK
    }
}

enum class HighlightColorPreset(val hex: String, val label: String) {
    Crimson("#E11D48", "Crimson"),
    Amber("#F59E0B", "Amber"),
    Fuchsia("#E879F9", "Fuchsia"),
    Emerald("#4ADE80", "Emerald"),
    Sky("#38BDF8", "Sky"),
    Indigo("#818CF8", "Indigo"),
}

enum class HighlightSortOption(val label: String) {
    Timestamp("Timestamp"),
    DateCreated("Date Saved"),
    Name("Title / Text"),
    Podcast("Podcast / Album"),
}

enum class HighlightLibraryTab(val label: String) {
    AllHighlights("All Highlights"),
    Bookmarks("Bookmarks"),
    Notes("Personal Notes"),
    Quotes("Saved Quotes"),
    Collections("Collections"),
    SavedLoops("Saved A–B Loops"),
    RecentlySaved("Recently Saved"),
}

enum class HighlightExportFormat(val extension: String, val mimeType: String, val label: String) {
    Markdown("md", "text/markdown", "Markdown (.md)"),
    PlainText("txt", "text/plain", "Plain Text (.txt)"),
}

@Immutable
data class HighlightExportConfig(
    val includeMediaTitle: Boolean = true,
    val includeCreator: Boolean = true,
    val includeSourceUrl: Boolean = true,
    val includeTimestamps: Boolean = true,
    val includeQuotes: Boolean = true,
    val includePersonalNotes: Boolean = true,
    val includeTagsAndCollections: Boolean = true,
    val includeCreationDate: Boolean = true,
)

@Immutable
data class MediaBookmark(
    val id: String,
    val episodeId: String,
    val mediaSignature: String,
    val positionMs: Long,
    val endPositionMs: Long? = null,
    val title: String,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val colorHex: String = "#E11D48",
    val episodeTitle: String = "",
    val podcastTitle: String = "",
    val hostName: String = "",
    val artworkAsset: String? = null,
    val sourceUrl: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Immutable
data class TimestampedNote(
    val id: String,
    val episodeId: String,
    val mediaSignature: String,
    val startPositionMs: Long,
    val endPositionMs: Long? = null,
    val title: String,
    val content: String,
    val tags: List<String> = emptyList(),
    val category: String = "",
    val colorHex: String = "#F59E0B",
    val isPinned: Boolean = false,
    val isDraft: Boolean = false,
    val episodeTitle: String = "",
    val podcastTitle: String = "",
    val hostName: String = "",
    val artworkAsset: String? = null,
    val sourceUrl: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Immutable
data class TranscriptQuote(
    val id: String,
    val episodeId: String,
    val mediaSignature: String,
    val startPositionMs: Long,
    val endPositionMs: Long,
    val quoteText: String,
    val speaker: String? = null,
    val language: String = "en",
    val personalNote: String = "",
    val tags: List<String> = emptyList(),
    val colorHex: String = "#E879F9",
    val episodeTitle: String = "",
    val podcastTitle: String = "",
    val hostName: String = "",
    val artworkAsset: String? = null,
    val sourceUrl: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Immutable
data class RepeatRange(
    val id: String,
    val episodeId: String,
    val mediaSignature: String,
    val startPositionMs: Long,
    val endPositionMs: Long,
    val label: String,
    val repeatCountTarget: Int = 0,
    val loopDelayMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val episodeTitle: String = "",
    val podcastTitle: String = "",
    val hostName: String = "",
    val artworkAsset: String? = null,
    val sourceUrl: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val durationMs: Long
        get() = (endPositionMs - startPositionMs).coerceAtLeast(0L)
}

@Immutable
data class HighlightCollection(
    val id: String,
    val name: String,
    val description: String = "",
    val iconName: String = "star",
    val colorHex: String = "#E11D48",
    val isPinned: Boolean = false,
    val isFavorite: Boolean = false,
    val isDefaultSeed: Boolean = false,
    val itemCount: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Immutable
data class UnifiedHighlightItem(
    val id: String,
    val itemType: HighlightItemType,
    val episodeId: String,
    val startPositionMs: Long,
    val endPositionMs: Long? = null,
    val title: String,
    val body: String = "",
    val speaker: String? = null,
    val tags: List<String> = emptyList(),
    val category: String = "",
    val colorHex: String = "#E11D48",
    val isPinned: Boolean = false,
    val episodeTitle: String = "",
    val podcastTitle: String = "",
    val hostName: String = "",
    val artworkAsset: String? = null,
    val sourceUrl: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val bookmark: MediaBookmark? = null,
    val note: TimestampedNote? = null,
    val quote: TranscriptQuote? = null,
    val repeatRange: RepeatRange? = null,
) {
    val compositeKey: String
        get() = "${itemType.id}:$id"
}

/**
 * Authoritative A–B Repeat playback state managed directly inside [com.podcasty.app.player.PodcastPlaybackController].
 */
@Immutable
data class AbRepeatState(
    val isEnabled: Boolean = false,
    val episodeId: String? = null,
    val pointAMs: Long? = null,
    val pointBMs: Long? = null,
    val repeatCountTarget: Int = 0, // 0 = infinite loop, > 0 = finite count
    val completedRepetitions: Int = 0,
    val loopDelayMs: Long = 0L,
    val isInLoopDelay: Boolean = false,
    val label: String = "",
) {
    val isActiveLoop: Boolean
        get() = isEnabled &&
            pointAMs != null &&
            pointBMs != null &&
            pointBMs >= pointAMs + MinAbRepeatDurationMs

    val loopDurationMs: Long
        get() = if (pointAMs != null && pointBMs != null && pointBMs > pointAMs) {
            pointBMs - pointAMs
        } else {
            0L
        }

    val statusSummary: String
        get() {
            val a = pointAMs
            val b = pointBMs
            if (a == null) return "Tap 'Set A' to mark loop start"
            if (b == null) return "A: ${formatMillisecondTimestamp(a)} · Tap 'Set B' to mark loop end"
            val rangeStr = "${formatMillisecondTimestamp(a)} – ${formatMillisecondTimestamp(b)} (${formatMillisecondTimestamp(loopDurationMs)})"
            val countStr = if (repeatCountTarget > 0) {
                "Loop ${completedRepetitions + 1}/$repeatCountTarget"
            } else {
                "Loop #${completedRepetitions + 1} (∞)"
            }
            return "$rangeStr · $countStr"
        }
}

fun parseTagsCsv(csv: String): List<String> =
    csv.split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

fun formatTagsCsv(tags: List<String>): String =
    tags.map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(",")

/**
 * Computes a stable, file-move-resilient media fingerprint from an episode's normalized title,
 * creator, duration, and file size so renamed or moved audio files reconnect to their highlights.
 */
fun computeStableMediaSignature(episode: Episode): String {
    val normTitle = episode.title.trim().lowercase(Locale.ROOT)
    val normHost = episode.hostName.trim().lowercase(Locale.ROOT)
    val durBucket = (episode.durationMs / 100L) * 100L
    return if (normTitle.isNotEmpty() && durBucket > 0L) {
        "$normTitle|$normHost|$durBucket|${episode.fileSizeBytes}"
    } else {
        episode.id
    }
}

fun formatMillisecondTimestamp(positionMs: Long, includeMillis: Boolean = false): String {
    val safeMs = positionMs.coerceAtLeast(0L)
    val totalSeconds = safeMs / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    val millis = safeMs % 1_000L
    val base = if (hours > 0L) {
        "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
    } else {
        "%02d:%02d".format(Locale.US, minutes, seconds)
    }
    return if (includeMillis) {
        "%s.%03d".format(Locale.US, base, millis)
    } else {
        base
    }
}

fun generateDefaultBookmarkTitle(positionMs: Long): String =
    "Bookmark at ${formatMillisecondTimestamp(positionMs)}"

internal fun MediaBookmarkEntity.toDomain(): MediaBookmark = MediaBookmark(
    id = id,
    episodeId = episodeId,
    mediaSignature = mediaSignature,
    positionMs = positionMs,
    endPositionMs = endPositionMs,
    title = title,
    description = description,
    tags = parseTagsCsv(tagsCsv),
    colorHex = colorHex,
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun TimestampedNoteEntity.toDomain(): TimestampedNote = TimestampedNote(
    id = id,
    episodeId = episodeId,
    mediaSignature = mediaSignature,
    startPositionMs = startPositionMs,
    endPositionMs = endPositionMs,
    title = title,
    content = content,
    tags = parseTagsCsv(tagsCsv),
    category = category,
    colorHex = colorHex,
    isPinned = isPinned,
    isDraft = isDraft,
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun TranscriptQuoteEntity.toDomain(): TranscriptQuote = TranscriptQuote(
    id = id,
    episodeId = episodeId,
    mediaSignature = mediaSignature,
    startPositionMs = startPositionMs,
    endPositionMs = endPositionMs,
    quoteText = quoteText,
    speaker = speaker,
    language = language,
    personalNote = personalNote,
    tags = parseTagsCsv(tagsCsv),
    colorHex = colorHex,
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun RepeatRangeEntity.toDomain(): RepeatRange = RepeatRange(
    id = id,
    episodeId = episodeId,
    mediaSignature = mediaSignature,
    startPositionMs = startPositionMs,
    endPositionMs = endPositionMs,
    label = label,
    repeatCountTarget = repeatCountTarget,
    loopDelayMs = loopDelayMs,
    playbackSpeed = playbackSpeed,
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun HighlightCollectionEntity.toDomain(itemCount: Int = 0): HighlightCollection = HighlightCollection(
    id = id,
    name = name,
    description = description,
    iconName = iconName,
    colorHex = colorHex,
    isPinned = isPinned,
    isFavorite = isFavorite,
    isDefaultSeed = isDefaultSeed,
    itemCount = itemCount,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun MediaBookmark.toUnifiedItem(): UnifiedHighlightItem = UnifiedHighlightItem(
    id = id,
    itemType = HighlightItemType.BOOKMARK,
    episodeId = episodeId,
    startPositionMs = positionMs,
    endPositionMs = endPositionMs,
    title = title,
    body = description,
    tags = tags,
    colorHex = colorHex,
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
    bookmark = this,
)

fun TimestampedNote.toUnifiedItem(): UnifiedHighlightItem = UnifiedHighlightItem(
    id = id,
    itemType = HighlightItemType.NOTE,
    episodeId = episodeId,
    startPositionMs = startPositionMs,
    endPositionMs = endPositionMs,
    title = title,
    body = content,
    tags = tags,
    category = category,
    colorHex = colorHex,
    isPinned = isPinned,
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
    note = this,
)

fun TranscriptQuote.toUnifiedItem(): UnifiedHighlightItem = UnifiedHighlightItem(
    id = id,
    itemType = HighlightItemType.QUOTE,
    episodeId = episodeId,
    startPositionMs = startPositionMs,
    endPositionMs = endPositionMs,
    title = quoteText,
    body = personalNote,
    speaker = speaker,
    tags = tags,
    colorHex = colorHex,
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
    quote = this,
)

fun RepeatRange.toUnifiedItem(): UnifiedHighlightItem = UnifiedHighlightItem(
    id = id,
    itemType = HighlightItemType.REPEAT_RANGE,
    episodeId = episodeId,
    startPositionMs = startPositionMs,
    endPositionMs = endPositionMs,
    title = label,
    body = "Loop ${formatMillisecondTimestamp(startPositionMs)} – ${formatMillisecondTimestamp(endPositionMs)} (${playbackSpeed}x)",
    colorHex = "#38BDF8",
    episodeTitle = episodeTitle,
    podcastTitle = podcastTitle,
    hostName = hostName,
    artworkAsset = artworkAsset,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
    repeatRange = this,
)

/**
 * Generates privacy-safe, source-aware timestamped share text and links (Section 7):
 * - YouTube episodes: generates valid `https://youtu.be/<videoId>?t=<seconds>` timestamp link
 * - Online RSS episodes: includes public HTTP(S) URL + readable timestamp
 * - Offline local audio files: generates clean title, artist/creator, and timestamp message
 *   while NEVER exposing private `file://`, `content://`, or `/storage/` filesystem paths.
 */
object TimestampShareFormatter {

    data class SharePayload(
        val subject: String,
        val body: String,
        val timestampUrl: String?,
    )

    fun isPublicHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }

    fun buildTimestampedPublicUrl(rawUrl: String?, startPositionMs: Long): String? {
        if (!isPublicHttpUrl(rawUrl)) return null
        val url = rawUrl!!.trim()
        val seconds = (startPositionMs.coerceAtLeast(0L) / 1_000L)
        val ytVideoId = PodcastSourceResolver.extractYouTubeVideoId(url)
        if (!ytVideoId.isNullOrBlank()) {
            return "https://youtu.be/$ytVideoId?t=$seconds"
        }
        return url
    }

    fun formatTimestampShare(
        episode: Episode,
        startPositionMs: Long,
        endPositionMs: Long? = null,
        quoteText: String? = null,
        noteText: String? = null,
        headline: String? = null,
        speaker: String? = null,
    ): SharePayload {
        val sourceUrl = episode.youtubeUrl ?: episode.sourceUri
        val timestampUrl = buildTimestampedPublicUrl(sourceUrl, startPositionMs)
        val body = buildShareMessage(
            episodeTitle = episode.title,
            podcastOrAlbumTitle = episode.podcastTitle,
            hostOrArtistName = episode.hostName,
            startPositionMs = startPositionMs,
            endPositionMs = endPositionMs,
            headline = headline,
            quoteText = quoteText,
            noteText = noteText,
            speaker = speaker,
            sourceUrl = sourceUrl,
        )
        val subject = "${episode.title} (${formatMillisecondTimestamp(startPositionMs)})"
        return SharePayload(subject = subject, body = body, timestampUrl = timestampUrl)
    }

    fun formatUnifiedItemShare(
        item: UnifiedHighlightItem,
        episode: Episode? = null,
    ): SharePayload {
        val sourceUrl = item.sourceUrl ?: episode?.youtubeUrl ?: episode?.sourceUri
        val timestampUrl = buildTimestampedPublicUrl(sourceUrl, item.startPositionMs)
        val body = buildShareMessage(
            episodeTitle = item.episodeTitle.ifBlank { episode?.title.orEmpty() },
            podcastOrAlbumTitle = item.podcastTitle.ifBlank { episode?.podcastTitle.orEmpty() },
            hostOrArtistName = item.hostName.ifBlank { episode?.hostName.orEmpty() },
            startPositionMs = item.startPositionMs,
            endPositionMs = item.endPositionMs,
            headline = if (item.itemType != HighlightItemType.QUOTE) item.title else null,
            quoteText = if (item.itemType == HighlightItemType.QUOTE) item.title else null,
            noteText = item.body.takeIf { it.isNotBlank() },
            speaker = item.speaker,
            sourceUrl = sourceUrl,
        )
        val subject = "${item.episodeTitle.ifBlank { episode?.title ?: "Podcasty" }} (${formatMillisecondTimestamp(item.startPositionMs)})"
        return SharePayload(subject = subject, body = body, timestampUrl = timestampUrl)
    }

    fun buildShareMessage(
        episodeTitle: String,
        podcastOrAlbumTitle: String,
        hostOrArtistName: String,
        startPositionMs: Long,
        endPositionMs: Long? = null,
        headline: String? = null,
        quoteText: String? = null,
        noteText: String? = null,
        speaker: String? = null,
        sourceUrl: String? = null,
    ): String {
        val timeRange = if (endPositionMs != null && endPositionMs > startPositionMs) {
            "${formatMillisecondTimestamp(startPositionMs)} – ${formatMillisecondTimestamp(endPositionMs)}"
        } else {
            formatMillisecondTimestamp(startPositionMs)
        }
        val creatorPart = listOf(hostOrArtistName.trim(), podcastOrAlbumTitle.trim())
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" · ")

        return buildString {
            if (!quoteText.isNullOrBlank()) {
                append('“').append(quoteText.trim()).append('”')
                if (!speaker.isNullOrBlank()) {
                    append(" — ").append(speaker.trim())
                }
                appendLine()
            } else if (!headline.isNullOrBlank()) {
                append(headline.trim()).appendLine()
            }
            if (!noteText.isNullOrBlank()) {
                append(noteText.trim()).appendLine()
            }
            append("🎧 ").append(episodeTitle.ifBlank { "Audio Track" })
            if (creatorPart.isNotEmpty()) {
                append(" (").append(creatorPart).append(')')
            }
            append(" @ ").append(timeRange)
            val publicLink = buildTimestampedPublicUrl(sourceUrl, startPositionMs)
            if (publicLink != null) {
                appendLine()
                append(publicLink)
            }
        }.trim()
    }
}

/**
 * Offline UTF-8 Markdown (.md) and Plain Text (.txt) exporter for Bookmarks, Personal Notes,
 * Transcript Quotes, A–B Loops, and Smart Highlight Collections (Section 9).
 */
object HighlightDocumentExporter {

    private fun formatIsoDate(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(epochMs))

    fun export(
        format: HighlightExportFormat,
        documentTitle: String,
        items: List<UnifiedHighlightItem>,
        collectionsByItemKey: Map<String, List<String>> = emptyMap(),
        config: HighlightExportConfig = HighlightExportConfig(),
    ): String = when (format) {
        HighlightExportFormat.Markdown -> exportToMarkdown(documentTitle, items, collectionsByItemKey, config)
        HighlightExportFormat.PlainText -> exportToPlainText(documentTitle, items, collectionsByItemKey, config)
    }

    fun exportToMarkdown(
        documentTitle: String,
        items: List<UnifiedHighlightItem>,
        collectionsByItemKey: Map<String, List<String>> = emptyMap(),
        config: HighlightExportConfig = HighlightExportConfig(),
    ): String = buildString {
        append("# ").appendLine(documentTitle.ifBlank { "Podcasty Highlights & Notes" })
        appendLine()
        append("_Exported from Podcasty on ").append(formatIsoDate(System.currentTimeMillis()))
            .append(" · ").append(items.size).appendLine(" items_")
        appendLine()

        val grouped = items.groupBy { it.episodeId.ifBlank { "general" } }
        for ((_, episodeItems) in grouped) {
            val first = episodeItems.first()
            if (config.includeMediaTitle) {
                append("## ").appendLine(first.episodeTitle.ifBlank { "Untitled Audio" })
            }
            if (config.includeCreator) {
                val meta = listOf(first.hostName.trim(), first.podcastTitle.trim())
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(" · ")
                if (meta.isNotEmpty()) {
                    append("**Creator / Show:** ").appendLine(meta)
                }
            }
            if (config.includeSourceUrl) {
                val pubUrl = TimestampShareFormatter.buildTimestampedPublicUrl(first.sourceUrl, 0L)
                if (pubUrl != null) {
                    append("**Source:** ").appendLine(pubUrl)
                }
            }
            appendLine()

            for (item in episodeItems.sortedBy { it.startPositionMs }) {
                val timeLabel = if (config.includeTimestamps) {
                    val end = item.endPositionMs
                    if (end != null && end > item.startPositionMs) {
                        "`[${formatMillisecondTimestamp(item.startPositionMs)} – ${formatMillisecondTimestamp(end)}]` "
                    } else {
                        "`[${formatMillisecondTimestamp(item.startPositionMs)}]` "
                    }
                } else {
                    ""
                }

                when (item.itemType) {
                    HighlightItemType.QUOTE -> {
                        if (config.includeQuotes) {
                            append("### ").append(timeLabel).append("Saved Quote")
                            if (!item.speaker.isNullOrBlank()) append(" (").append(item.speaker).append(')')
                            appendLine()
                            append("> ").appendLine(item.title.replace("\n", "\n> "))
                            if (config.includePersonalNotes && item.body.isNotBlank()) {
                                appendLine()
                                append("**Note:** ").appendLine(item.body)
                            }
                        }
                    }
                    HighlightItemType.NOTE -> {
                        if (config.includePersonalNotes) {
                            append("### ").append(timeLabel).append("Note: ").appendLine(item.title.ifBlank { "Personal Note" })
                            if (item.body.isNotBlank()) {
                                appendLine(item.body)
                            }
                        }
                    }
                    HighlightItemType.BOOKMARK -> {
                        append("### ").append(timeLabel).append("Bookmark: ").appendLine(item.title)
                        if (config.includePersonalNotes && item.body.isNotBlank()) {
                            appendLine(item.body)
                        }
                    }
                    HighlightItemType.REPEAT_RANGE -> {
                        append("### ").append(timeLabel).append("A–B Loop: ").appendLine(item.title)
                        if (item.body.isNotBlank()) {
                            appendLine(item.body)
                        }
                    }
                }

                if (config.includeTagsAndCollections) {
                    val collections = collectionsByItemKey[item.compositeKey].orEmpty()
                    if (item.tags.isNotEmpty() || collections.isNotEmpty()) {
                        val parts = buildList {
                            if (item.tags.isNotEmpty()) add("Tags: " + item.tags.joinToString(", ") { "#$it" })
                            if (collections.isNotEmpty()) add("Collections: " + collections.joinToString(", "))
                        }
                        append("_").append(parts.joinToString(" | ")).appendLine("_")
                    }
                }
                if (config.includeCreationDate) {
                    append("_Saved: ").append(formatIsoDate(item.createdAt)).appendLine("_")
                }
                if (config.includeSourceUrl) {
                    val itemLink = TimestampShareFormatter.buildTimestampedPublicUrl(item.sourceUrl, item.startPositionMs)
                    if (itemLink != null) {
                        append("[Open at Timestamp](").append(itemLink).appendLine(")")
                    }
                }
                appendLine()
            }
            appendLine("---")
            appendLine()
        }
    }.trim()

    fun exportToPlainText(
        documentTitle: String,
        items: List<UnifiedHighlightItem>,
        collectionsByItemKey: Map<String, List<String>> = emptyMap(),
        config: HighlightExportConfig = HighlightExportConfig(),
    ): String = buildString {
        appendLine(documentTitle.ifBlank { "Podcasty Highlights & Notes" }.uppercase(Locale.ROOT))
        appendLine("=".repeat(48))
        append("Exported: ").append(formatIsoDate(System.currentTimeMillis()))
            .append(" (").append(items.size).appendLine(" items)")
        appendLine()

        val grouped = items.groupBy { it.episodeId.ifBlank { "general" } }
        for ((_, episodeItems) in grouped) {
            val first = episodeItems.first()
            if (config.includeMediaTitle) {
                append("Track / Episode: ").appendLine(first.episodeTitle.ifBlank { "Untitled Audio" })
            }
            if (config.includeCreator) {
                val meta = listOf(first.hostName.trim(), first.podcastTitle.trim())
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(" · ")
                if (meta.isNotEmpty()) {
                    append("Creator / Show:  ").appendLine(meta)
                }
            }
            if (config.includeSourceUrl) {
                val pubUrl = TimestampShareFormatter.buildTimestampedPublicUrl(first.sourceUrl, 0L)
                if (pubUrl != null) {
                    append("Source URL:      ").appendLine(pubUrl)
                }
            }
            appendLine("-".repeat(48))

            for (item in episodeItems.sortedBy { it.startPositionMs }) {
                val timePart = if (config.includeTimestamps) {
                    val end = item.endPositionMs
                    if (end != null && end > item.startPositionMs) {
                        "[${formatMillisecondTimestamp(item.startPositionMs)} - ${formatMillisecondTimestamp(end)}] "
                    } else {
                        "[${formatMillisecondTimestamp(item.startPositionMs)}] "
                    }
                } else {
                    ""
                }
                append("* ").append(timePart).append('(').append(item.itemType.displayName).append(") ")
                when (item.itemType) {
                    HighlightItemType.QUOTE -> {
                        if (config.includeQuotes) {
                            append('“').append(item.title).append('”')
                            if (!item.speaker.isNullOrBlank()) append(" — ").append(item.speaker)
                            appendLine()
                            if (config.includePersonalNotes && item.body.isNotBlank()) {
                                append("  Note: ").appendLine(item.body)
                            }
                        } else {
                            appendLine()
                        }
                    }
                    else -> {
                        appendLine(item.title)
                        if (config.includePersonalNotes && item.body.isNotBlank()) {
                            append("  ").appendLine(item.body)
                        }
                    }
                }
                if (config.includeTagsAndCollections) {
                    val collections = collectionsByItemKey[item.compositeKey].orEmpty()
                    if (item.tags.isNotEmpty()) {
                        append("  Tags: ").appendLine(item.tags.joinToString(", "))
                    }
                    if (collections.isNotEmpty()) {
                        append("  Collections: ").appendLine(collections.joinToString(", "))
                    }
                }
                if (config.includeCreationDate) {
                    append("  Saved: ").appendLine(formatIsoDate(item.createdAt))
                }
                if (config.includeSourceUrl) {
                    val link = TimestampShareFormatter.buildTimestampedPublicUrl(item.sourceUrl, item.startPositionMs)
                    if (link != null) {
                        append("  Link: ").appendLine(link)
                    }
                }
                appendLine()
            }
        }
    }.trim()
}
