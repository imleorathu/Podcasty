/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.transcript

import com.podcasty.app.database.EpisodeEntity
import com.podcasty.app.database.PodcastyDatabase
import com.podcasty.app.database.TranscriptSearchSegmentEntity
import com.podcasty.app.domain.Episode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale

/**
 * Single timestamped spoken-word search match inside a podcast episode transcript.
 */
data class TranscriptWordSearchMatch(
    val segmentId: String,
    val episodeId: String,
    val episodeTitle: String,
    val podcastId: String,
    val podcastTitle: String,
    val hostName: String,
    val artworkAsset: String?,
    val cueIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val snippetText: String,
    val fullCueText: String,
    val speaker: String? = null,
    val matchedQuery: String = "",
    val occurrencesInSegment: Int = 1,
) {
    val formattedTimestamp: String
        get() = formatTranscriptSearchTimestamp(startMs)
}

/**
 * Summary of spoken-word search results across a single episode or all podcast episodes.
 */
data class TranscriptWordSearchResult(
    val query: String,
    val totalMatchCount: Int,
    val episodeCount: Int,
    val matches: List<TranscriptWordSearchMatch>,
    val episodeHasTranscript: Boolean = true,
)

fun formatTranscriptSearchTimestamp(positionMs: Long): String {
    val totalSeconds = (positionMs.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/**
 * Incremental Full-Text Spoken-Word Search Engine for Podcast Episodes (Feature 4).
 *
 * Capabilities:
 * - Incrementally indexes episode transcripts from all supported sources:
 *   1. Multi-format transcripts (`TranscriptEntity` / `TranscriptCueEntity`: SRT, VTT, LRC, ELRC, TTML, JSON, TXT)
 *   2. Embedded or YouTube/RSS `episode.transcriptLrc`
 *   3. Real-time AI caption history (`live_captions`)
 *   4. Active in-memory [TranscriptDocument] loaded in the player
 * - Uses content hashing (`contentHash`) so unchanged transcripts are never re-indexed.
 * - Populates both `transcript_search_segments` and the SQLite FTS4 virtual table `transcript_search_fts`
 *   for fast word and phrase search across 2-hour+ podcast episodes.
 */
class TranscriptWordSearchEngine(
    private val database: PodcastyDatabase,
) {
    private val dao = database.dao()
    private val indexMutex = Mutex()
    @Volatile
    private var lastBulkIndexCheckMs: Long = 0L

    /**
     * Ensures a specific episode's transcript cues are indexed into `transcript_search_segments`
     * and `transcript_search_fts`. Returns `true` if the episode has an indexed transcript.
     */
    suspend fun ensureEpisodeIndexed(
        episode: Episode,
        activeDocument: TranscriptDocument? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        indexMutex.withLock {
            indexEpisodeInternal(
                episodeId = episode.id,
                episodeTitle = episode.title,
                podcastId = episode.podcastId,
                podcastTitle = episode.podcastTitle,
                hostName = episode.hostName,
                artworkAsset = episode.artworkAsset,
                transcriptLrc = episode.transcriptLrc,
                transcriptLanguage = episode.transcriptLanguage,
                activeDocument = activeDocument?.takeIf { it.episodeId == episode.id },
            )
        }
    }

    /**
     * Incrementally indexes all podcast episodes that have transcripts or live captions.
     * Skips any episode whose `contentHash` has not changed.
     */
    suspend fun ensureAllPodcastTranscriptsIndexed(force: Boolean = false) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && now - lastBulkIndexCheckMs < 15_000L) return@withContext
        indexMutex.withLock {
            if (!force && now - lastBulkIndexCheckMs < 15_000L) return@withLock
            val candidates = dao.getPodcastEpisodesForTranscriptIndexing(limit = 500)
            for (ep in candidates) {
                indexEpisodeEntityInternal(ep)
            }
            lastBulkIndexCheckMs = System.currentTimeMillis()
        }
    }

    private suspend fun indexEpisodeEntityInternal(ep: EpisodeEntity): Boolean =
        indexEpisodeInternal(
            episodeId = ep.id,
            episodeTitle = ep.title,
            podcastId = ep.podcastId,
            podcastTitle = ep.podcastTitle,
            hostName = ep.hostName,
            artworkAsset = ep.artworkAsset,
            transcriptLrc = ep.transcriptLrc,
            transcriptLanguage = ep.transcriptLanguage,
            activeDocument = null,
        )

    private suspend fun indexEpisodeInternal(
        episodeId: String,
        episodeTitle: String,
        podcastId: String,
        podcastTitle: String,
        hostName: String,
        artworkAsset: String?,
        transcriptLrc: String?,
        transcriptLanguage: String,
        activeDocument: TranscriptDocument?,
    ): Boolean {
        // Resolve cues from activeDocument -> stored transcripts -> episode.transcriptLrc -> live_captions
        val resolvedDoc: TranscriptDocument? = when {
            activeDocument != null && activeDocument.cues.isNotEmpty() -> activeDocument
            else -> {
                val stored = dao.getTranscriptsForEpisode(episodeId)
                val firstStored = stored.firstOrNull()
                if (firstStored != null) {
                    val cueRows = dao.getCuesForTranscript(firstStored.id)
                    if (cueRows.isNotEmpty()) {
                        TranscriptDocument(
                            episodeId = episodeId,
                            language = firstStored.language,
                            format = TranscriptFormat.fromKey(firstStored.format),
                            source = TranscriptSource.fromKey(firstStored.source),
                            cues = cueRows.map {
                                TranscriptCue(
                                    id = it.id,
                                    startMs = it.startMs,
                                    endMs = it.endMs,
                                    text = it.text,
                                    speaker = it.speaker,
                                )
                            },
                        )
                    } else if (firstStored.rawContent.isNotBlank()) {
                        TranscriptParser.parse(
                            episodeId = episodeId,
                            content = firstStored.rawContent,
                            language = firstStored.language,
                            source = TranscriptSource.fromKey(firstStored.source),
                        )
                    } else {
                        null
                    }
                } else if (!transcriptLrc.isNullOrBlank()) {
                    TranscriptParser.parse(
                        episodeId = episodeId,
                        content = transcriptLrc,
                        language = transcriptLanguage,
                        source = TranscriptSource.AuthorizedImport,
                    )
                } else {
                    val liveRows = dao.getLiveCaptionsForEpisode(episodeId)
                    if (liveRows.isNotEmpty()) {
                        TranscriptDocument(
                            episodeId = episodeId,
                            language = liveRows.first().language,
                            format = TranscriptFormat.Lrc,
                            source = TranscriptSource.AuthorizedImport,
                            cues = liveRows.mapIndexed { idx, row ->
                                TranscriptCue(
                                    id = idx.toLong(),
                                    startMs = row.startMs,
                                    endMs = row.endMs,
                                    text = row.text,
                                    speaker = null,
                                )
                            },
                        )
                    } else {
                        null
                    }
                }
            }
        }

        val cues = resolvedDoc?.cues?.filter { it.text.isNotBlank() }.orEmpty()
        if (cues.isEmpty()) {
            return dao.getIndexedTranscriptSegmentCount(episodeId) > 0
        }

        val signatureInput = "${cues.size}::${cues.first().startMs}::${cues.last().startMs}::${cues.first().text.take(48)}::${cues.last().text.take(48)}"
        val contentHash = sha256Short(signatureInput)
        val existingHash = dao.getIndexedTranscriptContentHash(episodeId)
        if (existingHash == contentHash) {
            return true
        }

        val now = System.currentTimeMillis()
        val lang = resolvedDoc?.language ?: transcriptLanguage
        val segments = cues.mapIndexed { idx, cue ->
            TranscriptSearchSegmentEntity(
                id = "${episodeId}_seg_$idx",
                episodeId = episodeId,
                episodeTitle = episodeTitle,
                podcastId = podcastId,
                podcastTitle = podcastTitle,
                hostName = hostName,
                artworkAsset = artworkAsset,
                cueIndex = idx,
                startMs = cue.startMs.coerceAtLeast(0L),
                endMs = cue.endMs.coerceAtLeast(cue.startMs.coerceAtLeast(0L)),
                text = cue.text.trim(),
                speaker = cue.speaker?.trim()?.takeIf { it.isNotEmpty() },
                language = lang,
                contentHash = contentHash,
                indexedAt = now,
            )
        }
        dao.replaceTranscriptSearchSegmentsForEpisode(episodeId, segments)

        // Synchronize SQLite FTS4 virtual table
        runCatching {
            val writableDb = database.openHelper.writableDatabase
            writableDb.beginTransaction()
            try {
                writableDb.execSQL("DELETE FROM `transcript_search_fts` WHERE `episodeId` = ?", arrayOf<Any>(episodeId))
                for (seg in segments) {
                    writableDb.execSQL(
                        "INSERT INTO `transcript_search_fts` (`segmentId`, `episodeId`, `text`, `speaker`) VALUES (?, ?, ?, ?)",
                        arrayOf<Any>(seg.id, seg.episodeId, seg.text, seg.speaker.orEmpty()),
                    )
                }
                writableDb.setTransactionSuccessful()
            } finally {
                writableDb.endTransaction()
            }
        }
        return true
    }

    /**
     * Searches for specific words or phrases inside a single episode or across all podcast episodes.
     */
    suspend fun search(
        query: String,
        episodeId: String? = null,
        currentEpisode: Episode? = null,
        activeDocument: TranscriptDocument? = null,
        limit: Int = 250,
    ): TranscriptWordSearchResult = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val hasTranscript = if (episodeId != null && currentEpisode?.id == episodeId) {
            ensureEpisodeIndexed(currentEpisode, activeDocument)
        } else if (episodeId != null) {
            val epEntity = dao.getEpisodeById(episodeId)
            if (epEntity != null) {
                indexMutex.withLock { indexEpisodeEntityInternal(epEntity) }
            } else {
                dao.getIndexedTranscriptSegmentCount(episodeId) > 0
            }
        } else {
            if (currentEpisode != null) {
                ensureEpisodeIndexed(currentEpisode, activeDocument)
            }
            ensureAllPodcastTranscriptsIndexed(force = false)
            true
        }

        if (cleanQuery.isEmpty()) {
            return@withContext TranscriptWordSearchResult(
                query = "",
                totalMatchCount = 0,
                episodeCount = 0,
                matches = emptyList(),
                episodeHasTranscript = hasTranscript,
            )
        }

        // 1. Query FTS4 virtual table first for fast multi-word / phrase lookup, then union/fallback with case-insensitive substring search
        val ftsSegmentIds = queryFtsSegmentIds(cleanQuery, episodeId, limit)
        val segments = if (ftsSegmentIds.isNotEmpty()) {
            val ftsRows = dao.getTranscriptSearchSegmentsByIds(ftsSegmentIds)
            val likeRows = if (episodeId != null) {
                dao.searchTranscriptSegmentsInEpisode(episodeId, cleanQuery, limit)
            } else {
                dao.searchTranscriptSegmentsAllEpisodes(cleanQuery, limit)
            }
            (likeRows + ftsRows).distinctBy { it.id }
                .sortedWith(compareBy<TranscriptSearchSegmentEntity> { it.episodeId }.thenBy { it.startMs }.thenBy { it.cueIndex })
                .take(limit)
        } else {
            if (episodeId != null) {
                dao.searchTranscriptSegmentsInEpisode(episodeId, cleanQuery, limit)
            } else {
                dao.searchTranscriptSegmentsAllEpisodes(cleanQuery, limit)
            }
        }

        var totalOccurrences = 0
        val matches = segments.map { seg ->
            val occurrences = countCaseInsensitiveOccurrences(seg.text, cleanQuery)
                .coerceAtLeast(1)
            totalOccurrences += occurrences
            TranscriptWordSearchMatch(
                segmentId = seg.id,
                episodeId = seg.episodeId,
                episodeTitle = seg.episodeTitle,
                podcastId = seg.podcastId,
                podcastTitle = seg.podcastTitle,
                hostName = seg.hostName,
                artworkAsset = seg.artworkAsset,
                cueIndex = seg.cueIndex,
                startMs = seg.startMs,
                endMs = seg.endMs,
                snippetText = buildContextualSnippet(seg.text, cleanQuery),
                fullCueText = seg.text,
                speaker = seg.speaker,
                matchedQuery = cleanQuery,
                occurrencesInSegment = occurrences,
            )
        }

        TranscriptWordSearchResult(
            query = cleanQuery,
            totalMatchCount = totalOccurrences,
            episodeCount = matches.map { it.episodeId }.distinct().size,
            matches = matches,
            episodeHasTranscript = hasTranscript,
        )
    }

    private fun queryFtsSegmentIds(
        rawQuery: String,
        episodeId: String?,
        limit: Int,
    ): List<String> = runCatching {
        val tokens = rawQuery
            .replace("\"", " ")
            .replace("'", " ")
            .split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return@runCatching emptyList()
        val ftsMatchExpr = if (tokens.size == 1) {
            "${tokens[0]}*"
        } else {
            "\"${tokens.joinToString(" ")}\""
        }
        val db = database.openHelper.readableDatabase
        val ids = ArrayList<String>()
        val cursor = if (episodeId != null) {
            db.query(
                "SELECT `segmentId` FROM `transcript_search_fts` WHERE `transcript_search_fts` MATCH ? AND `episodeId` = ? LIMIT ?",
                arrayOf<Any>(ftsMatchExpr, episodeId, limit),
            )
        } else {
            db.query(
                "SELECT `segmentId` FROM `transcript_search_fts` WHERE `transcript_search_fts` MATCH ? LIMIT ?",
                arrayOf<Any>(ftsMatchExpr, limit),
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                if (!id.isNullOrBlank()) ids.add(id)
            }
        }
        ids
    }.getOrDefault(emptyList())

    companion object {
        fun countCaseInsensitiveOccurrences(text: String, query: String): Int {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty() || text.isEmpty()) return 0
            var count = 0
            var startIndex = 0
            while (startIndex < text.length) {
                val found = text.indexOf(cleanQuery, startIndex, ignoreCase = true)
                if (found < 0) break
                count++
                startIndex = found + cleanQuery.length.coerceAtLeast(1)
            }
            return count
        }

        fun buildContextualSnippet(text: String, query: String, maxChars: Int = 140): String {
            val cleanText = text.replace('\n', ' ').trim()
            if (cleanText.length <= maxChars || query.isBlank()) return cleanText
            val idx = cleanText.indexOf(query.trim(), ignoreCase = true)
            if (idx < 0) return cleanText.take(maxChars).trimEnd() + "…"
            val halfWindow = ((maxChars - query.length) / 2).coerceAtLeast(24)
            val start = (idx - halfWindow).coerceAtLeast(0)
            val end = (idx + query.length + halfWindow).coerceAtMost(cleanText.length)
            val prefix = if (start > 0) "…" else ""
            val suffix = if (end < cleanText.length) "…" else ""
            return prefix + cleanText.substring(start, end).trim() + suffix
        }

        private fun sha256Short(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.take(10).joinToString("") { "%02x".format(it) }
        }
    }
}
