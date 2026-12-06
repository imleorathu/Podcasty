/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.transcript

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reusable timestamp-based caption and word-level karaoke synchronization engine.
 *
 * - Uses O(log N) binary search over sorted timed cues and O(log W) binary search over timed words
 *   within the active cue so long multi-hour transcripts and rapid seeking resolve in microseconds.
 * - Supports user-adjustable synchronization offset (`syncOffsetMs`, e.g., -5000..+5000 ms).
 * - Only emits new snapshots to [_snapshot] when the active cue, active word, offset, or document
 *   changes, preventing unnecessary UI recompositions and notification IPC updates.
 */
class CaptionSyncEngine {
    private var currentDocument: TranscriptDocument = TranscriptDocument(episodeId = "")
    private var sortedTimedCues: List<TranscriptCue> = emptyList()
    private var lastPositionMs: Long = 0L
    private var syncOffsetMs: Long = 0L

    private val _snapshot = MutableStateFlow(CaptionSyncSnapshot())
    val snapshot: StateFlow<CaptionSyncSnapshot> = _snapshot.asStateFlow()
    val hasActiveSubscribers: Boolean
        get() = _snapshot.subscriptionCount.value > 0

    fun loadDocument(document: TranscriptDocument, initialPositionMs: Long = 0L, offsetMs: Long = syncOffsetMs) {
        currentDocument = document
        syncOffsetMs = offsetMs
        sortedTimedCues = if (document.isTimed) {
            document.cues.filter { it.startMs >= 0L }.sortedBy { it.startMs }
        } else {
            emptyList()
        }
        lastPositionMs = initialPositionMs.coerceAtLeast(0L)
        val effectivePos = (lastPositionMs + syncOffsetMs).coerceAtLeast(0L)
        emitSnapshot(findActiveCueIndex(sortedTimedCues, effectivePos), effectivePos, force = true)
    }

    fun setSyncOffsetMs(offsetMs: Long, currentPositionMs: Long? = null): CaptionSyncSnapshot {
        val clampedOffset = offsetMs.coerceIn(-15_000L, 15_000L)
        if (currentPositionMs != null) {
            lastPositionMs = currentPositionMs.coerceAtLeast(0L)
        }
        if (syncOffsetMs == clampedOffset && currentPositionMs == null) return _snapshot.value
        syncOffsetMs = clampedOffset
        val effectivePos = (lastPositionMs + syncOffsetMs).coerceAtLeast(0L)
        emitSnapshot(findActiveCueIndex(sortedTimedCues, effectivePos), effectivePos, force = true)
        return _snapshot.value
    }

    fun getSyncOffsetMs(): Long = syncOffsetMs

    fun clear() {
        currentDocument = TranscriptDocument(episodeId = "")
        sortedTimedCues = emptyList()
        lastPositionMs = 0L
        _snapshot.value = CaptionSyncSnapshot(syncOffsetMs = syncOffsetMs)
    }

    fun onPositionChanged(positionMs: Long): CaptionSyncSnapshot {
        val clamped = positionMs.coerceAtLeast(0L)
        lastPositionMs = clamped
        val effectivePos = (clamped + syncOffsetMs).coerceAtLeast(0L)
        val nextIndex = findActiveCueIndex(sortedTimedCues, effectivePos)
        emitSnapshot(nextIndex, effectivePos, force = false)
        return _snapshot.value
    }

    fun onSeek(positionMs: Long): CaptionSyncSnapshot {
        val clamped = positionMs.coerceAtLeast(0L)
        lastPositionMs = clamped
        val effectivePos = (clamped + syncOffsetMs).coerceAtLeast(0L)
        val nextIndex = findActiveCueIndex(sortedTimedCues, effectivePos)
        emitSnapshot(nextIndex, effectivePos, force = true)
        return _snapshot.value
    }

    fun currentCues(): List<TranscriptCue> =
        if (sortedTimedCues.isNotEmpty()) sortedTimedCues else currentDocument.cues

    private fun emitSnapshot(activeIndex: Int, effectivePositionMs: Long, force: Boolean) {
        val activeCue = sortedTimedCues.getOrNull(activeIndex)
        val words = activeCue?.words.orEmpty()
        val activeWordIndex = if (words.isNotEmpty()) findActiveWordIndex(words, effectivePositionMs) else -1
        val activeWord = words.getOrNull(activeWordIndex)
        val wordProgress = if (activeWord != null) {
            computeWordProgress(activeWord, effectivePositionMs)
        } else if (activeCue != null && activeCue.endMs > activeCue.startMs) {
            ((effectivePositionMs - activeCue.startMs).toFloat() / (activeCue.endMs - activeCue.startMs).toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        val prev = _snapshot.value
        if (!force &&
            prev.episodeId == currentDocument.episodeId &&
            prev.language == currentDocument.language &&
            prev.activeCueIndex == activeIndex &&
            prev.activeWordIndex == activeWordIndex &&
            prev.totalCues == sortedTimedCues.size &&
            prev.syncOffsetMs == syncOffsetMs
        ) {
            return
        }
        val previousCue = if (activeIndex > 0) sortedTimedCues.getOrNull(activeIndex - 1) else null
        val nextCue = if (activeIndex >= 0) sortedTimedCues.getOrNull(activeIndex + 1) else sortedTimedCues.firstOrNull()
        _snapshot.value = CaptionSyncSnapshot(
            episodeId = currentDocument.episodeId,
            language = currentDocument.language,
            activeCueIndex = activeIndex,
            activeCue = activeCue,
            activeWordIndex = activeWordIndex,
            activeWord = activeWord,
            activeWordProgress = wordProgress,
            previousCue = previousCue,
            nextCue = nextCue,
            nextCueStartMs = nextCue?.startMs?.let { (it - syncOffsetMs).coerceAtLeast(0L) },
            totalCues = if (sortedTimedCues.isNotEmpty()) sortedTimedCues.size else currentDocument.cues.size,
            isTimed = sortedTimedCues.isNotEmpty(),
            hasWordTiming = currentDocument.hasWordTiming,
            syncOffsetMs = syncOffsetMs,
        )
    }

    companion object {
        /**
         * Binary searches for the last cue whose startMs <= positionMs.
         * Returns -1 when cues are empty or playback position is before the first lyric cue (intro).
         */
        fun findActiveCueIndex(cues: List<TranscriptCue>, positionMs: Long): Int {
            if (cues.isEmpty()) return -1
            if (positionMs < cues[0].startMs) return -1
            var low = 0
            var high = cues.lastIndex
            var result = 0
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (cues[mid].startMs <= positionMs) {
                    result = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            return result
        }

        /**
         * Binary searches for the active [TimedWord] within a cue's sorted words list at [positionMs].
         * Returns -1 when [words] is empty or [positionMs] precedes the first word in the line.
         */
        fun findActiveWordIndex(words: List<TimedWord>, positionMs: Long): Int {
            if (words.isEmpty()) return -1
            if (positionMs < words[0].startMs) return -1
            var low = 0
            var high = words.lastIndex
            var result = 0
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (words[mid].startMs <= positionMs) {
                    result = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            return result
        }

        /**
         * Computes smooth 0.0..1.0 progressive fill fraction across an active [TimedWord].
         */
        fun computeWordProgress(word: TimedWord, positionMs: Long): Float {
            val dur = (word.endMs - word.startMs).coerceAtLeast(1L)
            return ((positionMs - word.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        }
    }
}
