/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.highlights

import com.podcasty.app.database.HighlightCollectionEntity
import com.podcasty.app.database.HighlightCollectionItemEntity
import com.podcasty.app.database.MediaBookmarkEntity
import com.podcasty.app.database.PodcastyDao
import com.podcasty.app.database.RepeatRangeEntity
import com.podcasty.app.database.TimestampedNoteEntity
import com.podcasty.app.database.TranscriptQuoteEntity
import com.podcasty.app.domain.Episode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID
import kotlin.math.abs

/**
 * Offline-first repository for Timestamp Bookmarks, Personal Notes (with auto-draft saving),
 * Synchronized Transcript Quotes, A–B Repeat Ranges, Smart Highlight Collections, and
 * moved-file media signature reconnection.
 */
class HighlightsRepository(
    private val dao: PodcastyDao,
) {

    fun observeBookmarksForEpisode(episodeId: String): Flow<List<MediaBookmark>> =
        dao.observeMediaBookmarksForEpisode(episodeId).map { list -> list.map { it.toDomain() } }

    fun observeAllBookmarks(): Flow<List<MediaBookmark>> =
        dao.observeAllMediaBookmarks().map { list -> list.map { it.toDomain() } }

    fun observeNotesForEpisode(episodeId: String): Flow<List<TimestampedNote>> =
        dao.observeNotesForEpisode(episodeId).map { list -> list.map { it.toDomain() } }

    fun observeAllNotes(): Flow<List<TimestampedNote>> =
        dao.observeAllNotes().map { list -> list.map { it.toDomain() } }

    fun observeQuotesForEpisode(episodeId: String): Flow<List<TranscriptQuote>> =
        dao.observeQuotesForEpisode(episodeId).map { list -> list.map { it.toDomain() } }

    fun observeAllQuotes(): Flow<List<TranscriptQuote>> =
        dao.observeAllQuotes().map { list -> list.map { it.toDomain() } }

    fun observeRepeatRangesForEpisode(episodeId: String): Flow<List<RepeatRange>> =
        dao.observeRepeatRangesForEpisode(episodeId).map { list -> list.map { it.toDomain() } }

    fun observeAllRepeatRanges(): Flow<List<RepeatRange>> =
        dao.observeAllRepeatRanges().map { list -> list.map { it.toDomain() } }

    fun observeCollections(): Flow<List<HighlightCollection>> =
        combine(
            dao.observeHighlightCollections(),
            dao.observeAllHighlightCollectionItems(),
        ) { collections, items ->
            val counts = items.groupingBy { it.collectionId }.eachCount()
            collections.map { entity ->
                entity.toDomain(itemCount = counts[entity.id] ?: 0)
            }
        }

    fun observeAllCollectionItems(): Flow<List<HighlightCollectionItemEntity>> =
        dao.observeAllHighlightCollectionItems()

    fun observeUnifiedHighlightsForEpisode(episodeId: String): Flow<List<UnifiedHighlightItem>> =
        combine(
            observeBookmarksForEpisode(episodeId),
            observeNotesForEpisode(episodeId),
            observeQuotesForEpisode(episodeId),
            observeRepeatRangesForEpisode(episodeId),
        ) { bookmarks, notes, quotes, loops ->
            buildList {
                bookmarks.forEach { add(it.toUnifiedItem()) }
                notes.forEach { add(it.toUnifiedItem()) }
                quotes.forEach { add(it.toUnifiedItem()) }
                loops.forEach { add(it.toUnifiedItem()) }
            }.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenBy { it.startPositionMs })
        }

    fun observeAllUnifiedHighlights(): Flow<List<UnifiedHighlightItem>> =
        combine(
            observeAllBookmarks(),
            observeAllNotes(),
            observeAllQuotes(),
            observeAllRepeatRanges(),
        ) { bookmarks, notes, quotes, loops ->
            buildList {
                bookmarks.forEach { add(it.toUnifiedItem()) }
                notes.forEach { add(it.toUnifiedItem()) }
                quotes.forEach { add(it.toUnifiedItem()) }
                loops.forEach { add(it.toUnifiedItem()) }
            }.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenByDescending { it.updatedAt })
        }

    suspend fun ensureDefaultCollectionsSeeded() {
        val existing = dao.getAllHighlightCollections()
        if (existing.isNotEmpty()) return
        val now = System.currentTimeMillis()
        val defaults = listOf(
            Triple("hcol_favorites", "Favorites", "Starred moments, top bookmarks, and key audio highlights" to "#E11D48"),
            Triple("hcol_important_quotes", "Important Quotes", "Memorable transcript quotes and spoken insights" to "#E879F9"),
            Triple("hcol_learning_notes", "Learning Notes", "Detailed timestamped study notes and takeaways" to "#F59E0B"),
            Triple("hcol_language_practice", "Language Practice", "Pronunciation drills, vocabulary, and A–B repeat loops" to "#38BDF8"),
            Triple("hcol_educational_podcasts", "Educational Podcasts", "Lectures, interviews, and deep-dive podcast segments" to "#4ADE80"),
            Triple("hcol_technology", "Technology", "Engineering, AI, science, and software insights" to "#818CF8"),
            Triple("hcol_personal_development", "Personal Development", "Habits, mindset, and productivity reflections" to "#FB923C"),
        )
        defaults.forEachIndexed { idx, (id, name, descColor) ->
            val (desc, color) = descColor
            val pinned = idx < 2
            dao.upsertHighlightCollection(
                HighlightCollectionEntity(
                    id = id,
                    name = name,
                    description = desc,
                    iconName = "star",
                    colorHex = color,
                    isPinned = pinned,
                    isFavorite = pinned,
                    isDefaultSeed = true,
                    createdAt = now - idx * 1000L,
                    updatedAt = now - idx * 1000L,
                ),
            )
        }
    }

    /**
     * Creates or updates a timestamp bookmark.
     * Gracefully handles duplicate quick-bookmarks within [duplicateWindowMs] (default 750ms)
     * on the same episode by updating the existing bookmark instead of creating clutter.
     */
    suspend fun addOrUpdateBookmark(
        episode: Episode,
        positionMs: Long,
        endPositionMs: Long? = null,
        title: String? = null,
        description: String = "",
        tags: List<String> = emptyList(),
        colorHex: String = "#E11D48",
        existingId: String? = null,
        duplicateWindowMs: Long = 750L,
    ): MediaBookmark {
        val safePos = positionMs.coerceAtLeast(0L)
        val now = System.currentTimeMillis()
        val existingForEpisode = dao.getMediaBookmarksForEpisode(episode.id)
        val duplicate = if (existingId != null) {
            existingForEpisode.firstOrNull { it.id == existingId }
        } else {
            existingForEpisode.firstOrNull { abs(it.positionMs - safePos) <= duplicateWindowMs }
        }

        val resolvedId = duplicate?.id ?: existingId ?: "bm_${UUID.randomUUID()}"
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: duplicate?.title?.takeIf { it.isNotBlank() }
            ?: generateDefaultBookmarkTitle(safePos)
        val entity = MediaBookmarkEntity(
            id = resolvedId,
            episodeId = episode.id,
            mediaSignature = computeStableMediaSignature(episode),
            positionMs = safePos,
            endPositionMs = endPositionMs?.takeIf { it > safePos },
            title = resolvedTitle,
            description = description.trim().ifEmpty { duplicate?.description.orEmpty() },
            tagsCsv = if (tags.isNotEmpty()) formatTagsCsv(tags) else duplicate?.tagsCsv.orEmpty(),
            colorHex = colorHex.ifBlank { "#E11D48" },
            episodeTitle = episode.title,
            podcastTitle = episode.podcastTitle,
            hostName = episode.hostName,
            artworkAsset = episode.artworkAsset,
            sourceUrl = episode.youtubeUrl ?: episode.sourceUri,
            createdAt = duplicate?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertMediaBookmark(entity)
        return entity.toDomain()
    }

    suspend fun deleteBookmark(bookmarkId: String) {
        dao.removeHighlightItemFromAllCollections(HighlightItemType.BOOKMARK.id, bookmarkId)
        dao.deleteMediaBookmarkById(bookmarkId)
    }

    suspend fun saveNote(
        episode: Episode,
        startPositionMs: Long,
        endPositionMs: Long? = null,
        title: String,
        content: String,
        tags: List<String> = emptyList(),
        category: String = "",
        colorHex: String = "#F59E0B",
        isPinned: Boolean = false,
        isDraft: Boolean = false,
        existingId: String? = null,
    ): TimestampedNote {
        val now = System.currentTimeMillis()
        val safeStart = startPositionMs.coerceAtLeast(0L)
        val existing = existingId?.let { dao.getNoteById(it) }
            ?: if (isDraft) dao.getDraftNoteForEpisode(episode.id) else null
        val resolvedId = existing?.id ?: existingId ?: "note_${UUID.randomUUID()}"
        val resolvedTitle = title.trim().ifEmpty {
            "Note at ${formatMillisecondTimestamp(safeStart)}"
        }
        val entity = TimestampedNoteEntity(
            id = resolvedId,
            episodeId = episode.id,
            mediaSignature = computeStableMediaSignature(episode),
            startPositionMs = safeStart,
            endPositionMs = endPositionMs?.takeIf { it > safeStart },
            title = resolvedTitle,
            content = content.trim(),
            tagsCsv = formatTagsCsv(tags),
            category = category.trim(),
            colorHex = colorHex.ifBlank { "#F59E0B" },
            isPinned = isPinned,
            isDraft = isDraft,
            episodeTitle = episode.title,
            podcastTitle = episode.podcastTitle,
            hostName = episode.hostName,
            artworkAsset = episode.artworkAsset,
            sourceUrl = episode.youtubeUrl ?: episode.sourceUri,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertTimestampedNote(entity)
        if (!isDraft) {
            // Clear any temporary draft for this episode once the note is finalized
            val draft = dao.getDraftNoteForEpisode(episode.id)
            if (draft != null && draft.id != resolvedId) {
                dao.deleteTimestampedNoteById(draft.id)
            }
        }
        return entity.toDomain()
    }

    suspend fun getDraftNote(episodeId: String): TimestampedNote? =
        dao.getDraftNoteForEpisode(episodeId)?.toDomain()

    suspend fun clearDraftNote(episodeId: String) {
        dao.deleteDraftNotesForEpisode(episodeId)
    }

    suspend fun duplicateNote(noteId: String): TimestampedNote? {
        val orig = dao.getNoteById(noteId) ?: return null
        val now = System.currentTimeMillis()
        val copy = orig.copy(
            id = "note_${UUID.randomUUID()}",
            title = "${orig.title} (Copy)",
            isDraft = false,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertTimestampedNote(copy)
        return copy.toDomain()
    }

    suspend fun toggleNotePinned(noteId: String): TimestampedNote? {
        val orig = dao.getNoteById(noteId) ?: return null
        val updated = orig.copy(isPinned = !orig.isPinned, updatedAt = System.currentTimeMillis())
        dao.upsertTimestampedNote(updated)
        return updated.toDomain()
    }

    suspend fun deleteNote(noteId: String) {
        dao.removeHighlightItemFromAllCollections(HighlightItemType.NOTE.id, noteId)
        dao.deleteTimestampedNoteById(noteId)
    }

    suspend fun saveTranscriptQuote(
        episode: Episode,
        startPositionMs: Long,
        endPositionMs: Long,
        quoteText: String,
        speaker: String? = null,
        language: String = "en",
        personalNote: String = "",
        tags: List<String> = emptyList(),
        colorHex: String = "#E879F9",
        existingId: String? = null,
    ): TranscriptQuote {
        val now = System.currentTimeMillis()
        val safeStart = startPositionMs.coerceAtLeast(0L)
        val safeEnd = maxOf(safeStart + 500L, endPositionMs)
        val existing = existingId?.let { dao.getQuoteById(it) }
        val resolvedId = existing?.id ?: existingId ?: "quote_${UUID.randomUUID()}"
        val entity = TranscriptQuoteEntity(
            id = resolvedId,
            episodeId = episode.id,
            mediaSignature = computeStableMediaSignature(episode),
            startPositionMs = safeStart,
            endPositionMs = safeEnd,
            quoteText = quoteText.trim(),
            speaker = speaker?.trim()?.takeIf { it.isNotEmpty() },
            language = language.ifBlank { "en" },
            personalNote = personalNote.trim(),
            tagsCsv = formatTagsCsv(tags),
            colorHex = colorHex.ifBlank { "#E879F9" },
            episodeTitle = episode.title,
            podcastTitle = episode.podcastTitle,
            hostName = episode.hostName,
            artworkAsset = episode.artworkAsset,
            sourceUrl = episode.youtubeUrl ?: episode.sourceUri,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertTranscriptQuote(entity)
        return entity.toDomain()
    }

    suspend fun deleteQuote(quoteId: String) {
        dao.removeHighlightItemFromAllCollections(HighlightItemType.QUOTE.id, quoteId)
        dao.deleteTranscriptQuoteById(quoteId)
    }

    suspend fun saveRepeatRange(
        episode: Episode,
        startPositionMs: Long,
        endPositionMs: Long,
        label: String? = null,
        repeatCountTarget: Int = 0,
        loopDelayMs: Long = 0L,
        playbackSpeed: Float = 1.0f,
        existingId: String? = null,
    ): RepeatRange {
        val now = System.currentTimeMillis()
        val safeStart = startPositionMs.coerceAtLeast(0L)
        val safeEnd = maxOf(safeStart + MinAbRepeatDurationMs, endPositionMs)
        val existing = existingId?.let { dao.getRepeatRangeById(it) }
        val resolvedId = existing?.id ?: existingId ?: "loop_${UUID.randomUUID()}"
        val resolvedLabel = label?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Loop ${formatMillisecondTimestamp(safeStart)} – ${formatMillisecondTimestamp(safeEnd)}"
        val entity = RepeatRangeEntity(
            id = resolvedId,
            episodeId = episode.id,
            mediaSignature = computeStableMediaSignature(episode),
            startPositionMs = safeStart,
            endPositionMs = safeEnd,
            label = resolvedLabel,
            repeatCountTarget = repeatCountTarget.coerceAtLeast(0),
            loopDelayMs = loopDelayMs.coerceIn(0L, 30_000L),
            playbackSpeed = playbackSpeed.coerceIn(0.5f, 2.5f),
            episodeTitle = episode.title,
            podcastTitle = episode.podcastTitle,
            hostName = episode.hostName,
            artworkAsset = episode.artworkAsset,
            sourceUrl = episode.youtubeUrl ?: episode.sourceUri,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertRepeatRange(entity)
        return entity.toDomain()
    }

    suspend fun deleteRepeatRange(rangeId: String) {
        dao.removeHighlightItemFromAllCollections(HighlightItemType.REPEAT_RANGE.id, rangeId)
        dao.deleteRepeatRangeById(rangeId)
    }

    // --- Smart Highlight Collections ---

    suspend fun createOrUpdateCollection(
        name: String,
        description: String = "",
        iconName: String = "star",
        colorHex: String = "#E11D48",
        isPinned: Boolean = false,
        isFavorite: Boolean = false,
        existingId: String? = null,
    ): HighlightCollection {
        val now = System.currentTimeMillis()
        val existing = existingId?.let { dao.getHighlightCollectionById(it) }
        val resolvedId = existing?.id ?: existingId ?: "hcol_${UUID.randomUUID()}"
        val entity = HighlightCollectionEntity(
            id = resolvedId,
            name = name.trim().ifEmpty { "Highlights Collection" },
            description = description.trim(),
            iconName = iconName.ifBlank { "star" },
            colorHex = colorHex.ifBlank { "#E11D48" },
            isPinned = isPinned,
            isFavorite = isFavorite,
            isDefaultSeed = existing?.isDefaultSeed ?: false,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertHighlightCollection(entity)
        val count = dao.getHighlightCollectionItems(resolvedId).size
        return entity.toDomain(itemCount = count)
    }

    suspend fun toggleCollectionPinned(collectionId: String) {
        val existing = dao.getHighlightCollectionById(collectionId) ?: return
        dao.upsertHighlightCollection(existing.copy(isPinned = !existing.isPinned, updatedAt = System.currentTimeMillis()))
    }

    suspend fun toggleCollectionFavorite(collectionId: String) {
        val existing = dao.getHighlightCollectionById(collectionId) ?: return
        dao.upsertHighlightCollection(existing.copy(isFavorite = !existing.isFavorite, updatedAt = System.currentTimeMillis()))
    }

    /**
     * Deletes a highlight collection while strictly preserving the underlying bookmarks,
     * notes, quotes, and repeat ranges (Section 8).
     */
    suspend fun deleteCollection(collectionId: String) {
        dao.deleteHighlightCollectionPreserveItems(collectionId)
    }

    suspend fun addItemToCollection(collectionId: String, itemType: HighlightItemType, itemId: String) {
        val currentItems = dao.getHighlightCollectionItems(collectionId)
        if (currentItems.any { it.itemType == itemType.id && it.itemId == itemId }) return
        val nextPos = (currentItems.maxOfOrNull { it.position } ?: -1) + 1
        val now = System.currentTimeMillis()
        dao.upsertHighlightCollectionItem(
            HighlightCollectionItemEntity(
                collectionId = collectionId,
                itemType = itemType.id,
                itemId = itemId,
                position = nextPos,
                addedAt = now,
            ),
        )
        dao.getHighlightCollectionById(collectionId)?.let { col ->
            dao.upsertHighlightCollection(col.copy(updatedAt = now))
        }
    }

    suspend fun removeItemFromCollection(collectionId: String, itemType: HighlightItemType, itemId: String) {
        dao.removeHighlightCollectionItem(collectionId, itemType.id, itemId)
    }

    suspend fun reorderCollectionItems(collectionId: String, orderedKeys: List<Pair<HighlightItemType, String>>) {
        val existing = dao.getHighlightCollectionItems(collectionId).associateBy { "${it.itemType}:${it.itemId}" }
        orderedKeys.forEachIndexed { idx, (type, id) ->
            val key = "${type.id}:$id"
            val prev = existing[key]
            dao.upsertHighlightCollectionItem(
                HighlightCollectionItemEntity(
                    collectionId = collectionId,
                    itemType = type.id,
                    itemId = id,
                    position = idx,
                    addedAt = prev?.addedAt ?: System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Safely reconnects existing bookmarks, notes, quotes, and repeat ranges when an audio file
     * is renamed or moved by matching its deterministic [computeStableMediaSignature] (Section 3 & 12).
     */
    suspend fun reconnectMovedMediaHighlights(episode: Episode): Int {
        val signature = computeStableMediaSignature(episode)
        return dao.relinkAllHighlightsBySignature(
            mediaSignature = signature,
            newEpisodeId = episode.id,
            newTitle = episode.title,
        )
    }
}
