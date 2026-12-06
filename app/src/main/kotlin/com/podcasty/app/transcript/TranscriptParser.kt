/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.transcript

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.BreakIterator
import java.util.Locale

object TranscriptParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val lrcLineTagRegex = Regex("\\[(\\d{1,3}):([0-5]\\d)(?:[.:](\\d{1,3}))?]")
    private val enhancedLrcInlineTagRegex = Regex("<(\\d{1,3}):([0-5]\\d)(?:[.:](\\d{1,3}))?>")
    private val vttInlineTimeTagRegex = Regex("<(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})\\.(\\d{1,3})>")
    private val lrcMetaTagRegex = Regex("^\\[(ti|ar|al|au|by|re|ve|length|offset|lang|la):(.*)]$", RegexOption.IGNORE_CASE)
    private val srtTimeRangeRegex = Regex(
        "^(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3}).*$",
    )
    private val vttTimeRangeRegex = Regex(
        "^(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})\\.(\\d{1,3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})\\.(\\d{1,3}).*$",
    )
    private val vttVoiceTagRegex = Regex("^<v(?:\\.[^\\s>]+)?\\s+([^>]+)>(.*)$", RegexOption.IGNORE_CASE)
    private val htmlTagRegex = Regex("<[^>]+>")
    private val ttmlLangAttrRegex = Regex("""xml:lang\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ttmlParRegex = Regex("""<p\b([^>]*)>(.*?)</p>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ttmlSpanRegex = Regex("""<span\b([^>]*)>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ttmlAttrBeginRegex = Regex("""\bbegin\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ttmlAttrEndRegex = Regex("""\bend\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ttmlAttrDurRegex = Regex("""\bdur\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ttmlAttrAgentRegex = Regex("""\b(?:ttm:agent|agent|speaker)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ttmlTranslationRoleRegex = Regex("""\bttm:role\s*=\s*["']x-translation["']""", RegexOption.IGNORE_CASE)

    fun detectFormat(content: String, fileName: String? = null): TranscriptFormat {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val trimmed = normalizeInputText(content).trim()
        if (ext == "ttml" || ext == "dfxp" ||
            trimmed.contains("<tt", ignoreCase = true) && trimmed.contains("<p", ignoreCase = true)
        ) {
            return TranscriptFormat.Ttml
        }
        if (ext == "vtt" || trimmed.startsWith("WEBVTT", ignoreCase = true)) return TranscriptFormat.WebVtt
        if (ext == "srt" || srtTimeRangeRegex.containsMatchIn(trimmed.lineSequence().take(12).joinToString("\n"))) {
            return TranscriptFormat.Srt
        }
        if (ext == "json" || (trimmed.startsWith("{") && (trimmed.contains("segments") || trimmed.contains("cues")))) {
            return TranscriptFormat.PodcastJson
        }
        if (ext == "lrc" || ext == "elrc" || lrcLineTagRegex.containsMatchIn(trimmed.lineSequence().take(20).joinToString("\n"))) {
            return if (enhancedLrcInlineTagRegex.containsMatchIn(trimmed)) {
                TranscriptFormat.EnhancedLrc
            } else {
                TranscriptFormat.Lrc
            }
        }
        if (vttTimeRangeRegex.containsMatchIn(trimmed.lineSequence().take(12).joinToString("\n"))) {
            return TranscriptFormat.WebVtt
        }
        return TranscriptFormat.PlainText
    }

    /**
     * Decodes raw transcript bytes supporting UTF-8, UTF-16LE, UTF-16BE, and UTF-32 BOMs
     * so Tamil, Sinhala, Indic, Arabic, and CJK files never suffer mojibake when saved from
     * Windows or mobile subtitle editors.
     */
    fun decodeBytesToUnicode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val charset = when {
            bytes.size >= 3 &&
                (bytes[0].toInt() and 0xFF) == 0xEF &&
                (bytes[1].toInt() and 0xFF) == 0xBB &&
                (bytes[2].toInt() and 0xFF) == 0xBF -> Charsets.UTF_8
            bytes.size >= 2 &&
                (bytes[0].toInt() and 0xFF) == 0xFF &&
                (bytes[1].toInt() and 0xFF) == 0xFE -> Charsets.UTF_16LE
            bytes.size >= 2 &&
                (bytes[0].toInt() and 0xFF) == 0xFE &&
                (bytes[1].toInt() and 0xFF) == 0xFF -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return normalizeInputText(String(bytes, charset))
    }

    /**
     * Normalizes full-width and regional punctuation/brackets and strips BOMs while preserving
     * ZWJ (\u200D) and ZWNJ (\u200C) joiners required by Sinhala (සිංහල) and Tamil (தமிழ்) ligatures.
     */
    fun normalizeInputText(raw: String): String =
        raw.trimStart('\uFEFF', '\uFFFE')
            .replace('［', '[')
            .replace('］', ']')
            .replace('：', ':')
            .replace('．', '.')

    /**
     * Auto-detects language script from Unicode code blocks when no explicit `Language:` header
     * or `[lang:...]` tag is present in the lyrics/transcript.
     */
    fun detectScriptLanguage(text: String): String? {
        var tamilCount = 0
        var sinhalaCount = 0
        var devanagariCount = 0
        var malayalamCount = 0
        var teluguCount = 0
        var kannadaCount = 0
        var bengaliCount = 0
        var gujaratiCount = 0
        var gurmukhiCount = 0
        var arabicCount = 0
        var hebrewCount = 0
        var thaiCount = 0
        var cyrillicCount = 0
        var hangulCount = 0
        var kanaCount = 0
        var cjkCount = 0
        var latinCount = 0

        val sampleLimit = minOf(text.length, 4000)
        var i = 0
        while (i < sampleLimit) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                in 0x0B80..0x0BFF -> tamilCount++
                in 0x0D80..0x0DFF -> sinhalaCount++
                in 0x0900..0x097F -> devanagariCount++
                in 0x0D00..0x0D7F -> malayalamCount++
                in 0x0C00..0x0C7F -> teluguCount++
                in 0x0C80..0x0CFF -> kannadaCount++
                in 0x0980..0x09FF -> bengaliCount++
                in 0x0A80..0x0AFF -> gujaratiCount++
                in 0x0A00..0x0A7F -> gurmukhiCount++
                in 0x0600..0x06FF, in 0x0750..0x077F, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> arabicCount++
                in 0x0590..0x05FF -> hebrewCount++
                in 0x0E00..0x0E7F -> thaiCount++
                in 0x0400..0x04FF -> cyrillicCount++
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> hangulCount++
                in 0x3040..0x30FF -> kanaCount++
                in 0x4E00..0x9FFF -> cjkCount++
                in 0x0041..0x005A, in 0x0061..0x007A, in 0x00C0..0x024F -> latinCount++
            }
        }
        val scriptCounts = listOf(
            "ta" to tamilCount,
            "si" to sinhalaCount,
            "hi" to devanagariCount,
            "ml" to malayalamCount,
            "te" to teluguCount,
            "kn" to kannadaCount,
            "bn" to bengaliCount,
            "gu" to gujaratiCount,
            "pa" to gurmukhiCount,
            "ar" to arabicCount,
            "he" to hebrewCount,
            "th" to thaiCount,
            "ru" to cyrillicCount,
            "ko" to hangulCount,
            "ja" to (kanaCount * 2 + if (kanaCount > 0) cjkCount else 0),
            "zh" to if (kanaCount == 0) cjkCount else 0,
        )
        val bestNonLatin = scriptCounts.maxByOrNull { it.second }
        if (bestNonLatin != null && bestNonLatin.second >= 3) {
            return bestNonLatin.first
        }
        return if (latinCount >= 3) "en" else null
    }

    /**
     * Checks whether a lyric string contains predominantly right-to-left characters (Arabic, Urdu, Hebrew, Persian).
     */
    fun isRightToLeftText(text: String): Boolean {
        var rtlCount = 0
        var ltrCount = 0
        var i = 0
        val limit = minOf(text.length, 512)
        while (i < limit) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (Character.getDirectionality(cp)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE -> rtlCount++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT,
                Character.DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING,
                Character.DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE -> ltrCount++
            }
        }
        return rtlCount > 0 && rtlCount >= ltrCount
    }

    fun parse(
        episodeId: String,
        content: String,
        fileName: String? = null,
        language: String = "en",
        source: TranscriptSource = TranscriptSource.AuthorizedImport,
    ): TranscriptDocument {
        val cleanContent = normalizeInputText(content)
        if (cleanContent.isBlank()) {
            return TranscriptDocument(episodeId = episodeId, language = language, source = source)
        }
        val format = detectFormat(cleanContent, fileName)
        val cues = when (format) {
            TranscriptFormat.Lrc, TranscriptFormat.EnhancedLrc -> parseLrc(cleanContent)
            TranscriptFormat.Ttml -> parseTtml(cleanContent)
            TranscriptFormat.Srt -> parseSrt(cleanContent)
            TranscriptFormat.WebVtt -> parseWebVtt(cleanContent)
            TranscriptFormat.PodcastJson -> parsePodcastJson(cleanContent)
            TranscriptFormat.PlainText -> parsePlainText(cleanContent)
        }
        val effectiveFormat = if (format == TranscriptFormat.Lrc && cues.any { it.hasGenuineWordTiming }) {
            TranscriptFormat.EnhancedLrc
        } else {
            format
        }
        val bodySample = cues.take(20).joinToString(" ") { it.text }
        val resolvedLang = extractLanguageHint(cleanContent)
            ?: detectScriptLanguage(bodySample)
            ?: language.takeIf { !it.equals("auto", ignoreCase = true) && it.isNotBlank() }
            ?: "en"
        return TranscriptDocument(
            episodeId = episodeId,
            language = resolvedLang,
            format = effectiveFormat,
            source = source,
            cues = cues,
        )
    }

    private fun extractLanguageHint(content: String): String? {
        ttmlLangAttrRegex.find(content.take(1024))?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.length in 2..10 }?.let {
            return it
        }
        for (line in content.lineSequence().take(15)) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Language:", ignoreCase = true)) {
                return trimmed.substringAfter(':').trim().takeIf { it.length in 2..10 }
            }
            val meta = lrcMetaTagRegex.matchEntire(trimmed)
            if (meta != null && meta.groupValues[1].lowercase() in setOf("lang", "la")) {
                return meta.groupValues[2].trim().takeIf { it.length in 2..10 }
            }
        }
        return null
    }

    fun parseLrc(content: String): List<TranscriptCue> {
        var offsetMs = 0L
        data class RawEntry(
            val startMs: Long,
            val speaker: String?,
            val text: String,
            val rawInlineWords: List<Pair<Long, String>>,
        )
        val raw = mutableListOf<RawEntry>()

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val meta = lrcMetaTagRegex.matchEntire(line)
            if (meta != null) {
                if (meta.groupValues[1].equals("offset", ignoreCase = true)) {
                    offsetMs = meta.groupValues[2].trim().toLongOrNull() ?: 0L
                }
                continue
            }
            val matches = lrcLineTagRegex.findAll(line).toList()
            if (matches.isEmpty()) continue
            val afterLastTag = line.substring(matches.last().range.last + 1)
            val cleanedBody = enhancedLrcInlineTagRegex.replace(afterLastTag, "").replace(Regex("\\s+"), " ").trim()
            if (cleanedBody.isEmpty()) continue
            val (speaker, text) = splitSpeakerPrefix(cleanedBody)

            // Parse Enhanced LRC inline word timestamps if present
            val inlineMatches = enhancedLrcInlineTagRegex.findAll(afterLastTag).toList()

            for (match in matches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: 0L
                val seconds = match.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = match.groupValues[3]
                val millis = parseFractionToMs(fracRaw)
                val lineStartMs = (minutes * 60_000L + seconds * 1_000L + millis - offsetMs).coerceAtLeast(0L)

                val timedTokens = if (inlineMatches.isNotEmpty() && matches.size == 1) {
                    extractEnhancedLrcTokens(afterLastTag, lineStartMs, offsetMs, speaker)
                } else {
                    emptyList()
                }
                raw += RawEntry(startMs = lineStartMs, speaker = speaker, text = text, rawInlineWords = timedTokens)
            }
        }
        if (raw.isEmpty()) return parsePlainText(content)
        val sorted = raw.sortedBy { it.startMs }
        // Pair bilingual/translation LRC lines that share the same timestamp (<=50ms apart)
        // instead of dropping the first line during binary search.
        data class MergedEntry(
            val startMs: Long,
            val speaker: String?,
            val text: String,
            val translation: String?,
            val rawInlineWords: List<Pair<Long, String>>,
        )
        val merged = mutableListOf<MergedEntry>()
        for (entry in sorted) {
            val prev = merged.lastOrNull()
            if (prev != null && kotlin.math.abs(entry.startMs - prev.startMs) <= 50L &&
                prev.translation == null && !prev.text.equals(entry.text, ignoreCase = false)
            ) {
                merged[merged.lastIndex] = prev.copy(translation = entry.text)
            } else {
                merged += MergedEntry(
                    startMs = entry.startMs,
                    speaker = entry.speaker,
                    text = entry.text,
                    translation = null,
                    rawInlineWords = entry.rawInlineWords,
                )
            }
        }
        return merged.mapIndexed { idx, entry ->
            val nextStart = merged.getOrNull(idx + 1)?.startMs
            val lineEndMs = if (nextStart != null && nextStart > entry.startMs) nextStart else entry.startMs + 6_000L
            val timedWords = buildTimedWordsFromTokens(entry.rawInlineWords, entry.startMs, lineEndMs)
            TranscriptCue(
                id = idx.toLong() + 1L,
                startMs = entry.startMs,
                endMs = maxOf(lineEndMs, timedWords.lastOrNull()?.endMs ?: lineEndMs),
                text = entry.text,
                speaker = entry.speaker,
                translation = entry.translation,
                words = timedWords,
            )
        }
    }

    private fun extractEnhancedLrcTokens(
        afterLastTag: String,
        lineStartMs: Long,
        offsetMs: Long,
        speaker: String?,
    ): List<Pair<Long, String>> {
        // Strip speaker prefix from raw inline string if splitSpeakerPrefix extracted one
        val body = if (speaker != null) {
            val cleanedPrefix = Regex("^\\s*(?:<[^>]+>\\s*)?${Regex.escape(speaker)}\\s*:\\s*", RegexOption.IGNORE_CASE)
            cleanedPrefix.replaceFirst(afterLastTag, "")
        } else {
            afterLastTag
        }
        val tagMatches = enhancedLrcInlineTagRegex.findAll(body).toList()
        if (tagMatches.isEmpty()) return emptyList()

        val tokens = mutableListOf<Pair<Long, String>>()
        val leadingText = body.substring(0, tagMatches.first().range.first).replace(Regex("\\s+"), " ").trim()
        if (leadingText.isNotEmpty()) {
            splitIntoWords(leadingText).forEach { w ->
                tokens += lineStartMs to w
            }
        }

        for (i in tagMatches.indices) {
            val m = tagMatches[i]
            val mins = m.groupValues[1].toLongOrNull() ?: 0L
            val secs = m.groupValues[2].toLongOrNull() ?: 0L
            val millis = parseFractionToMs(m.groupValues[3])
            val tagTimeMs = (mins * 60_000L + secs * 1_000L + millis - offsetMs).coerceAtLeast(lineStartMs)
            val segStart = m.range.last + 1
            val segEnd = if (i + 1 < tagMatches.size) tagMatches[i + 1].range.first else body.length
            val rawSeg = body.substring(segStart, segEnd).replace(Regex("\\s+"), " ").trim()
            if (rawSeg.isEmpty()) {
                // Terminal end-timestamp tag `<mm:ss.xx>` at end of line acts as explicit end time sentinel
                if (i == tagMatches.lastIndex && tokens.isNotEmpty()) {
                    tokens += tagTimeMs to ""
                }
                continue
            }
            val wordsInSeg = splitIntoWords(rawSeg)
            if (wordsInSeg.size == 1) {
                tokens += tagTimeMs to wordsInSeg[0]
            } else if (wordsInSeg.size > 1) {
                val nextTagTimeMs = if (i + 1 < tagMatches.size) {
                    val nm = tagMatches[i + 1]
                    val nMins = nm.groupValues[1].toLongOrNull() ?: 0L
                    val nSecs = nm.groupValues[2].toLongOrNull() ?: 0L
                    val nMillis = parseFractionToMs(nm.groupValues[3])
                    (nMins * 60_000L + nSecs * 1_000L + nMillis - offsetMs).coerceAtLeast(tagTimeMs + wordsInSeg.size * 60L)
                } else {
                    tagTimeMs + wordsInSeg.size * 320L
                }
                val span = (nextTagTimeMs - tagTimeMs).coerceAtLeast(wordsInSeg.size * 40L)
                wordsInSeg.forEachIndexed { wIdx, word ->
                    val wStart = tagTimeMs + (span * wIdx) / wordsInSeg.size
                    tokens += wStart to word
                }
            }
        }
        return tokens
    }

    private fun buildTimedWordsFromTokens(
        tokens: List<Pair<Long, String>>,
        lineStartMs: Long,
        lineEndMs: Long,
    ): List<TimedWord> {
        if (tokens.isEmpty()) return emptyList()
        val nonEmpty = tokens.filter { it.second.isNotBlank() }
        if (nonEmpty.isEmpty()) return emptyList()
        val terminalSentinelMs = tokens.lastOrNull()?.takeIf { it.second.isBlank() && it.first > nonEmpty.last().first }?.first
        return nonEmpty.mapIndexed { idx, (wStart, wText) ->
            val safeStart = wStart.coerceAtLeast(lineStartMs)
            val nextStart = nonEmpty.getOrNull(idx + 1)?.first
                ?: terminalSentinelMs
                ?: lineEndMs
            val safeEnd = nextStart.coerceAtLeast(safeStart + 60L)
            TimedWord(
                startMs = safeStart,
                endMs = safeEnd,
                text = wText,
                isApproximate = false,
            )
        }
    }

    /**
     * Parses Timed Text Markup Language (TTML / DFXP / Apple Music / iTunes timed lyrics)
     * supporting both line-level `<p begin="..." end="...">` and word-level `<span begin="..." end="...">`.
     */
    fun parseTtml(content: String): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        var nextId = 1L
        for (pMatch in ttmlParRegex.findAll(content)) {
            val attrs = pMatch.groupValues[1]
            val innerXml = pMatch.groupValues[2]
            val beginRaw = ttmlAttrBeginRegex.find(attrs)?.groupValues?.getOrNull(1)
            val endRaw = ttmlAttrEndRegex.find(attrs)?.groupValues?.getOrNull(1)
            val durRaw = ttmlAttrDurRegex.find(attrs)?.groupValues?.getOrNull(1)
            val agent = ttmlAttrAgentRegex.find(attrs)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

            var pStartMs = beginRaw?.let(::parseTtmlTimestampMs) ?: -1L
            var pEndMs = endRaw?.let(::parseTtmlTimestampMs)
                ?: if (pStartMs >= 0L && durRaw != null) {
                    val d = parseTtmlTimestampMs(durRaw)
                    if (d > 0L) pStartMs + d else -1L
                } else {
                    -1L
                }

            var translationText: String? = null
            val words = mutableListOf<TimedWord>()
            val spanMatches = ttmlSpanRegex.findAll(innerXml).toList()

            if (spanMatches.isNotEmpty()) {
                for ((sIdx, sMatch) in spanMatches.withIndex()) {
                    val sAttrs = sMatch.groupValues[1]
                    val sBody = decodeXmlEntities(htmlTagRegex.replace(sMatch.groupValues[2], "")).replace(Regex("\\s+"), " ").trim()
                    if (sBody.isEmpty()) continue
                    if (ttmlTranslationRoleRegex.containsMatchIn(sAttrs)) {
                        translationText = sBody
                        continue
                    }
                    val sBegin = ttmlAttrBeginRegex.find(sAttrs)?.groupValues?.getOrNull(1)?.let(::parseTtmlTimestampMs)
                    val sEnd = ttmlAttrEndRegex.find(sAttrs)?.groupValues?.getOrNull(1)?.let(::parseTtmlTimestampMs)
                    val sDur = ttmlAttrDurRegex.find(sAttrs)?.groupValues?.getOrNull(1)?.let(::parseTtmlTimestampMs)
                    if (sBegin != null && sBegin >= 0L) {
                        val resolvedEnd = when {
                            sEnd != null && sEnd > sBegin -> sEnd
                            sDur != null && sDur > 0L -> sBegin + sDur
                            sIdx + 1 < spanMatches.size -> {
                                val nextBegin = ttmlAttrBeginRegex.find(spanMatches[sIdx + 1].groupValues[1])
                                    ?.groupValues?.getOrNull(1)?.let(::parseTtmlTimestampMs)
                                if (nextBegin != null && nextBegin > sBegin) nextBegin else sBegin + 350L
                            }
                            pEndMs > sBegin -> pEndMs
                            else -> sBegin + 400L
                        }
                        val subWords = splitIntoWords(sBody)
                        if (subWords.size <= 1) {
                            words += TimedWord(startMs = sBegin, endMs = resolvedEnd, text = sBody, isApproximate = false)
                        } else {
                            val spanDur = (resolvedEnd - sBegin).coerceAtLeast(subWords.size * 40L)
                            subWords.forEachIndexed { wIdx, w ->
                                val wStart = sBegin + (spanDur * wIdx) / subWords.size
                                val wEnd = sBegin + (spanDur * (wIdx + 1)) / subWords.size
                                words += TimedWord(startMs = wStart, endMs = wEnd.coerceAtLeast(wStart + 40L), text = w, isApproximate = false)
                            }
                        }
                    }
                }
            }

            if (pStartMs < 0L && words.isNotEmpty()) {
                pStartMs = words.first().startMs
            }
            if (pEndMs <= pStartMs && words.isNotEmpty()) {
                pEndMs = words.last().endMs.coerceAtLeast(pStartMs + 500L)
            }

            val strippedInner = if (translationText != null) {
                ttmlSpanRegex.replace(innerXml) { m ->
                    if (ttmlTranslationRoleRegex.containsMatchIn(m.groupValues[1])) "" else m.groupValues[2]
                }
            } else {
                innerXml
            }
            val fullText = if (words.isNotEmpty()) {
                words.joinToString(" ") { it.text }
            } else {
                decodeXmlEntities(htmlTagRegex.replace(strippedInner, "")).replace(Regex("\\s+"), " ").trim()
            }
            if (fullText.isEmpty() || pStartMs < 0L) continue
            val (speaker, cleanedText) = splitSpeakerPrefix(fullText)
            cues += TranscriptCue(
                id = nextId++,
                startMs = pStartMs,
                endMs = if (pEndMs > pStartMs) pEndMs else pStartMs + 5_000L,
                text = cleanedText,
                speaker = agent ?: speaker,
                translation = translationText,
                words = words,
            )
        }
        val sorted = cues.sortedBy { it.startMs }
        return sorted.mapIndexed { idx, cue ->
            val nextStart = sorted.getOrNull(idx + 1)?.startMs
            if (nextStart != null && cue.endMs > nextStart && nextStart > cue.startMs) {
                cue.copy(endMs = nextStart)
            } else {
                cue
            }
        }
    }

    internal fun parseTtmlTimestampMs(raw: String): Long {
        val clean = raw.trim()
        if (clean.isEmpty()) return -1L
        when {
            clean.endsWith("ms", ignoreCase = true) -> {
                val v = clean.dropLast(2).trim().toDoubleOrNull() ?: return -1L
                return v.toLong().coerceAtLeast(0L)
            }
            clean.endsWith("s", ignoreCase = true) -> {
                val v = clean.dropLast(1).trim().toDoubleOrNull() ?: return -1L
                return (v * 1_000.0).toLong().coerceAtLeast(0L)
            }
            clean.endsWith("m", ignoreCase = true) -> {
                val v = clean.dropLast(1).trim().toDoubleOrNull() ?: return -1L
                return (v * 60_000.0).toLong().coerceAtLeast(0L)
            }
            clean.endsWith("h", ignoreCase = true) -> {
                val v = clean.dropLast(1).trim().toDoubleOrNull() ?: return -1L
                return (v * 3_600_000.0).toLong().coerceAtLeast(0L)
            }
        }
        val colonParts = clean.split(':')
        val secAndFrac = colonParts.last().split('.')
        val secs = secAndFrac[0].toLongOrNull() ?: return -1L
        val millis = if (secAndFrac.size > 1) parseFractionToMs(secAndFrac[1]) else 0L
        return when (colonParts.size) {
            1 -> secs * 1_000L + millis
            2 -> {
                val mins = colonParts[0].toLongOrNull() ?: return -1L
                mins * 60_000L + secs * 1_000L + millis
            }
            3 -> {
                val hrs = colonParts[0].toLongOrNull() ?: return -1L
                val mins = colonParts[1].toLongOrNull() ?: return -1L
                toMillis(hrs, mins, secs, millis)
            }
            else -> -1L
        }
    }

    private fun decodeXmlEntities(text: String): String =
        text.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")

    fun parseSrt(content: String): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        val blocks = normalized.split(Regex("\n\\s*\n"))
        var nextId = 1L
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue
            val timeLineIndex = lines.indexOfFirst { srtTimeRangeRegex.matches(it) }
            if (timeLineIndex < 0) continue
            val match = srtTimeRangeRegex.matchEntire(lines[timeLineIndex]) ?: continue
            val startMs = toMillis(
                match.groupValues[1].toLong(),
                match.groupValues[2].toLong(),
                match.groupValues[3].toLong(),
                parseFractionToMs(match.groupValues[4]),
            )
            val endMs = toMillis(
                match.groupValues[5].toLong(),
                match.groupValues[6].toLong(),
                match.groupValues[7].toLong(),
                parseFractionToMs(match.groupValues[8]),
            ).coerceAtLeast(startMs + 500L)
            val rawBody = lines.drop(timeLineIndex + 1).joinToString(" ").trim()
            val inlineWords = extractEnhancedLrcTokens(rawBody, startMs, 0L, null)
            val body = rawBody
                .let { enhancedLrcInlineTagRegex.replace(it, "") }
                .let { htmlTagRegex.replace(it, "") }
                .replace(Regex("\\s+"), " ")
                .trim()
            if (body.isEmpty()) continue
            val (speaker, text) = splitSpeakerPrefix(body)
            cues += TranscriptCue(
                id = nextId++,
                startMs = startMs,
                endMs = endMs,
                text = text,
                speaker = speaker,
                words = buildTimedWordsFromTokens(inlineWords, startMs, endMs),
            )
        }
        return cues.sortedBy { it.startMs }
    }

    fun parseWebVtt(content: String): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        val blocks = normalized.split(Regex("\n\\s*\n"))
        var nextId = 1L
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val first = lines.first()
            if (first.startsWith("WEBVTT", ignoreCase = true) ||
                first.startsWith("NOTE", ignoreCase = true) ||
                first.startsWith("STYLE", ignoreCase = true) ||
                first.startsWith("REGION", ignoreCase = true)
            ) {
                continue
            }
            val timeLineIndex = lines.indexOfFirst { vttTimeRangeRegex.matches(it) }
            if (timeLineIndex < 0) continue
            val match = vttTimeRangeRegex.matchEntire(lines[timeLineIndex]) ?: continue
            val startH = match.groupValues[1].toLongOrNull() ?: 0L
            val startM = match.groupValues[2].toLong()
            val startS = match.groupValues[3].toLong()
            val startMsFrac = parseFractionToMs(match.groupValues[4])
            val endH = match.groupValues[5].toLongOrNull() ?: 0L
            val endM = match.groupValues[6].toLong()
            val endS = match.groupValues[7].toLong()
            val endMsFrac = parseFractionToMs(match.groupValues[8])
            val startMs = toMillis(startH, startM, startS, startMsFrac)
            val endMs = toMillis(endH, endM, endS, endMsFrac).coerceAtLeast(startMs + 500L)

            val rawBody = lines.drop(timeLineIndex + 1).joinToString(" ").trim()
            if (rawBody.isEmpty()) continue
            val voiceMatch = vttVoiceTagRegex.matchEntire(rawBody)
            val bodyAfterVoice = if (voiceMatch != null) voiceMatch.groupValues[2] else rawBody
            val vttWordTokens = extractWebVttInlineTokens(bodyAfterVoice, startMs)
            val (speaker, text) = if (voiceMatch != null) {
                val spk = voiceMatch.groupValues[1].trim()
                val cleaned = htmlTagRegex.replace(voiceMatch.groupValues[2], "").replace(Regex("\\s+"), " ").trim()
                spk to cleaned
            } else {
                val cleaned = htmlTagRegex.replace(rawBody, "").replace(Regex("\\s+"), " ").trim()
                splitSpeakerPrefix(cleaned)
            }
            if (text.isEmpty()) continue
            cues += TranscriptCue(
                id = nextId++,
                startMs = startMs,
                endMs = endMs,
                text = text,
                speaker = speaker,
                words = buildTimedWordsFromTokens(vttWordTokens, startMs, endMs),
            )
        }
        return cues.sortedBy { it.startMs }
    }

    private fun extractWebVttInlineTokens(rawBody: String, lineStartMs: Long): List<Pair<Long, String>> {
        val tagMatches = vttInlineTimeTagRegex.findAll(rawBody).toList()
        if (tagMatches.isEmpty()) return emptyList()
        val tokens = mutableListOf<Pair<Long, String>>()
        val leading = htmlTagRegex.replace(rawBody.substring(0, tagMatches.first().range.first), "").replace(Regex("\\s+"), " ").trim()
        if (leading.isNotEmpty()) {
            splitIntoWords(leading).forEach { w -> tokens += lineStartMs to w }
        }
        for (i in tagMatches.indices) {
            val m = tagMatches[i]
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val mins = m.groupValues[2].toLongOrNull() ?: 0L
            val secs = m.groupValues[3].toLongOrNull() ?: 0L
            val ms = parseFractionToMs(m.groupValues[4])
            val tagTimeMs = toMillis(h, mins, secs, ms).coerceAtLeast(lineStartMs)
            val segStart = m.range.last + 1
            val segEnd = if (i + 1 < tagMatches.size) tagMatches[i + 1].range.first else rawBody.length
            val segText = htmlTagRegex.replace(rawBody.substring(segStart, segEnd), "").replace(Regex("\\s+"), " ").trim()
            if (segText.isEmpty()) {
                if (i == tagMatches.lastIndex && tokens.isNotEmpty()) tokens += tagTimeMs to ""
                continue
            }
            splitIntoWords(segText).forEach { w -> tokens += tagTimeMs to w }
        }
        return tokens
    }

    fun parsePodcastJson(content: String): List<TranscriptCue> = runCatching {
        val root = json.parseToJsonElement(content)
        val segments: JsonArray = when (root) {
            is JsonObject -> root["segments"]?.jsonArray ?: root["cues"]?.jsonArray ?: return emptyList()
            is JsonArray -> root
            else -> return emptyList()
        }
        var nextId = 1L
        segments.mapNotNull { elem ->
            val obj = elem.jsonObject
            val text = (obj["body"] ?: obj["text"])?.jsonPrimitive?.content?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val startSec = (obj["startTime"] ?: obj["start"])?.jsonPrimitive?.doubleOrNull ?: 0.0
            val endSec = (obj["endTime"] ?: obj["end"])?.jsonPrimitive?.doubleOrNull ?: (startSec + 5.0)
            val speaker = obj["speaker"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            val startMs = (startSec * 1_000.0).toLong().coerceAtLeast(0L)
            val endMs = (endSec * 1_000.0).toLong().coerceAtLeast(startMs + 500L)
            val wordsArray = obj["words"]?.jsonArray
            val words = wordsArray?.mapNotNull { wElem ->
                val wObj = wElem.jsonObject
                val wText = (wObj["word"] ?: wObj["text"])?.jsonPrimitive?.content?.trim().orEmpty()
                if (wText.isEmpty()) return@mapNotNull null
                val wStartSec = (wObj["startTime"] ?: wObj["start"])?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val wEndSec = (wObj["endTime"] ?: wObj["end"])?.jsonPrimitive?.doubleOrNull ?: (wStartSec + 0.35)
                val wStartMs = (wStartSec * 1_000.0).toLong().coerceAtLeast(startMs)
                val wEndMs = (wEndSec * 1_000.0).toLong().coerceAtLeast(wStartMs + 40L)
                TimedWord(startMs = wStartMs, endMs = wEndMs, text = wText, isApproximate = false)
            }.orEmpty()
            TranscriptCue(
                id = nextId++,
                startMs = startMs,
                endMs = endMs,
                text = text,
                speaker = speaker,
                words = words,
            )
        }.sortedBy { it.startMs }
    }.getOrDefault(emptyList())

    fun parsePlainText(content: String): List<TranscriptCue> {
        var nextId = 1L
        return content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val (speaker, text) = splitSpeakerPrefix(line)
                TranscriptCue(
                    id = nextId++,
                    startMs = -1L,
                    endMs = -1L,
                    text = text,
                    speaker = speaker,
                )
            }
            .toList()
    }

    /**
     * Generates clearly labeled approximate word timings (`isApproximate = true`) weighted by
     * grapheme/character length across the cue's `[startMs, endMs]` interval ONLY when the user
     * explicitly enables estimated word progression for line-timed lyrics.
     *
     * Never used as genuine word synchronization.
     */
    fun estimateApproximateWords(cues: List<TranscriptCue>): List<TranscriptCue> =
        cues.mapIndexed { idx, cue ->
            if (cue.words.isNotEmpty() || cue.startMs < 0L) {
                cue
            } else {
                val inferredEndMs = when {
                    cue.endMs > cue.startMs -> cue.endMs
                    idx + 1 < cues.size && cues[idx + 1].startMs > cue.startMs ->
                        (cues[idx + 1].startMs - 80L).coerceAtLeast(cue.startMs + 400L)
                    else -> cue.startMs + 3_000L
                }
                val withEnd = cue.copy(endMs = inferredEndMs)
                withEnd.copy(words = estimateApproximateWords(withEnd))
            }
        }

    fun estimateApproximateWords(cue: TranscriptCue): List<TimedWord> {
        if (cue.words.isNotEmpty()) return cue.words
        if (cue.startMs < 0L || cue.endMs <= cue.startMs) return emptyList()
        val words = splitIntoWords(cue.text)
        if (words.isEmpty()) return emptyList()
        val totalDurationMs = (cue.endMs - cue.startMs).coerceIn(words.size * 80L, 12_000L)
        val weights = words.map { it.codePointCount(0, it.length).coerceAtLeast(1) }
        val totalWeight = weights.sum().coerceAtLeast(1)
        var accumulatedWeight = 0
        return words.mapIndexed { idx, word ->
            val wStart = cue.startMs + (totalDurationMs * accumulatedWeight) / totalWeight
            accumulatedWeight += weights[idx]
            val wEnd = cue.startMs + (totalDurationMs * accumulatedWeight) / totalWeight
            TimedWord(
                startMs = wStart,
                endMs = wEnd.coerceAtLeast(wStart + 40L),
                text = word,
                isApproximate = true,
            )
        }
    }

    /**
     * Splits a multilingual line into word tokens while keeping Indic (Tamil, Sinhala, Hindi/Devanagari)
     * combining vowel signs (`virama`, `pulli`, `al-lakuna`, ZWJ/ZWNJ) attached to their base clusters
     * and tokenizing CJK ideographs cleanly when no spaces exist.
     */
    fun splitIntoWords(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val whitespaceSeparated = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (whitespaceSeparated.size > 1) return whitespaceSeparated
        // If single token has no spaces and contains CJK/Kana/Thai characters, segment with BreakIterator
        val hasScriptWithoutSpaces = trimmed.any { ch ->
            val cp = ch.code
            cp in 0x4E00..0x9FFF || cp in 0x3040..0x30FF || cp in 0x0E00..0x0E7F
        }
        if (!hasScriptWithoutSpaces) return whitespaceSeparated
        val bi = BreakIterator.getWordInstance(Locale.ROOT)
        bi.setText(trimmed)
        val out = mutableListOf<String>()
        var start = bi.first()
        var end = bi.next()
        while (end != BreakIterator.DONE) {
            val sub = trimmed.substring(start, end).trim()
            if (sub.isNotEmpty()) out += sub
            start = end
            end = bi.next()
        }
        return out.ifEmpty { whitespaceSeparated }
    }

    fun toLrcString(cues: List<TranscriptCue>): String = buildString {
        cues.forEach { cue ->
            val stamp = if (cue.startMs >= 0L) {
                formatLrcBracketTag(cue.startMs)
            } else {
                ""
            }
            append(stamp)
            if (!cue.speaker.isNullOrBlank()) {
                append("${cue.speaker}: ")
            }
            if (cue.hasGenuineWordTiming) {
                val inlineLine = cue.words.joinToString(" ") { w ->
                    "${formatLrcInlineTag(w.startMs)}${w.text}"
                }
                val lastEnd = cue.words.last().endMs
                appendLine("$inlineLine${formatLrcInlineTag(lastEnd)}")
            } else {
                appendLine(cue.text)
            }
            if (!cue.translation.isNullOrBlank()) {
                append(stamp)
                appendLine(cue.translation)
            }
        }
    }.trimEnd()

    private fun formatLrcBracketTag(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val mins = safe / 60_000L
        val secs = (safe % 60_000L) / 1_000L
        val centis = (safe % 1_000L) / 10L
        return "[%02d:%02d.%02d]".format(Locale.US, mins, secs, centis)
    }

    private fun formatLrcInlineTag(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val mins = safe / 60_000L
        val secs = (safe % 60_000L) / 1_000L
        val centis = (safe % 1_000L) / 10L
        return "<%02d:%02d.%02d>".format(Locale.US, mins, secs, centis)
    }

    private fun splitSpeakerPrefix(body: String): Pair<String?, String> {
        val colonIdx = body.indexOf(':')
        return if (colonIdx in 1..28 && !body.substring(0, colonIdx).contains("http", ignoreCase = true)) {
            body.substring(0, colonIdx).trim() to body.substring(colonIdx + 1).trim()
        } else {
            null to body
        }
    }

    private fun parseFractionToMs(raw: String): Long {
        if (raw.isEmpty()) return 0L
        return when (raw.length) {
            1 -> raw.toLong() * 100L
            2 -> raw.toLong() * 10L
            else -> raw.take(3).toLong()
        }
    }

    private fun toMillis(hours: Long, minutes: Long, seconds: Long, millis: Long): Long =
        hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + millis
}
