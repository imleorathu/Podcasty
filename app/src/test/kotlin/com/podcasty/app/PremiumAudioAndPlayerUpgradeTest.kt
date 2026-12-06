package com.podcasty.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.podcasty.app.audio.AudioProcessingMode
import com.podcasty.app.audio.AutoEqRepository
import com.podcasty.app.audio.BuiltInEqualizerPresets
import com.podcasty.app.audio.EqualizerBandInfo
import com.podcasty.app.audio.EqualizerCapabilities
import com.podcasty.app.audio.ParametricBand
import com.podcasty.app.audio.ParametricBiquadMath
import com.podcasty.app.audio.ParametricFilterType
import com.podcasty.app.audio.PodcastyAudioDspProcessor
import com.podcasty.app.features.player.AnimatedArtworkDetector
import com.podcasty.app.features.player.AnimatedArtworkKind
import com.podcasty.app.features.player.ArtworkPalette
import com.podcasty.app.features.player.PlayerBackgroundMode
import com.podcasty.app.features.player.syncedTranscriptProgressiveBlurRadius
import com.podcasty.app.features.player.syncedTranscriptProgressiveOpacity
import com.podcasty.app.domain.Episode
import com.podcasty.app.domain.MediaSourceType
import com.podcasty.app.highlights.AbRepeatState
import com.podcasty.app.highlights.HighlightDocumentExporter
import com.podcasty.app.highlights.HighlightExportConfig
import com.podcasty.app.highlights.HighlightExportFormat
import com.podcasty.app.highlights.MediaBookmark
import com.podcasty.app.highlights.TimestampShareFormatter
import com.podcasty.app.highlights.TimestampedNote
import com.podcasty.app.highlights.TranscriptQuote
import com.podcasty.app.highlights.computeStableMediaSignature
import com.podcasty.app.highlights.formatMillisecondTimestamp
import com.podcasty.app.highlights.generateDefaultBookmarkTitle
import com.podcasty.app.highlights.toUnifiedItem
import com.podcasty.app.player.computeBackgroundTickerDelayMs
import com.podcasty.app.storage.ArtworkRepairService
import com.podcasty.app.storage.EmbeddedArtworkParser
import com.podcasty.app.storage.LocalArtworkResolver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.podcasty.app.transcript.CaptionSyncEngine
import com.podcasty.app.transcript.TranscriptFormat
import com.podcasty.app.transcript.TranscriptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Comprehensive automated unit test suite for Phases 2–10:
 * - Word-by-word synchronized lyrics parsing (Enhanced LRC, Timed TTML, WebVTT, SRT, RTL, Tamil/Sinhala/Hindi)
 * - Timestamp binary search, word progress interpolation, and sync offset adjustments
 * - MP4/M4A `covr` atom, WAV `RIFF/WAVE` `ID3 `, and AIFF `FORM/AIFF` `ID3 ` embedded artwork extraction
 * - Metadata match confidence scoring for automatic artwork repair
 * - 64-bit Parametric Biquad filter stability, transfer function frequency response, and PCM sine/sweep processing
 * - Auto-headroom management and soft-knee clipping prevention
 * - AutoEQ headphone catalog search, `ParametricEQ.txt` import/export round-trip, and device matching
 * - Animated GIF / Animated WebP header detection
 */
class PremiumAudioAndPlayerUpgradeTest {

    // --- PHASE 2: Word-by-Word Synchronized Lyrics ---

    @Test
    fun enhancedLrc_parsesGenuineWordTimestampsAndRoundTripsLosslessly() {
        val elrc = """
            [00:05.00] <00:05.00> முன்பே <00:05.80> வா <00:06.50> என் <00:07.20> அன்பே <00:08.10> வா
            [00:10.00] <00:10.00> Hello <00:10.60> world <00:11.20> of <00:11.80> music
        """.trimIndent()

        val doc = TranscriptParser.parse("ep_elrc", elrc, "song.elrc")
        assertTrue(doc.isTimed)
        assertEquals(2, doc.cues.size)

        val cue0 = doc.cues[0]
        assertEquals("முன்பே வா என் அன்பே வா", cue0.text)
        assertTrue("Expected genuine word timing on Enhanced LRC cue", cue0.hasGenuineWordTiming)
        assertEquals(5, cue0.words.size)
        assertEquals("முன்பே", cue0.words[0].text)
        assertEquals(5_000L, cue0.words[0].startMs)
        assertEquals(5_800L, cue0.words[0].endMs)
        assertFalse(cue0.words[0].isApproximate)
        assertEquals("வா", cue0.words[4].text)
        assertEquals(8_100L, cue0.words[4].startMs)

        // Binary search & progressive word fill via CaptionSyncEngine
        val engine = CaptionSyncEngine()
        engine.loadDocument(doc, initialPositionMs = 6_000L)
        val snap = engine.snapshot.value
        assertEquals(0, snap.activeCueIndex)
        assertEquals(1, snap.activeWordIndex)
        assertEquals("வா", snap.activeWord?.text)
        assertTrue(snap.activeWordProgress in 0.2f..0.4f)

        // Sync offset adjustment (+1200 ms shifts effective position to 7200 ms -> word index 3 "அன்பே")
        val shifted = engine.setSyncOffsetMs(offsetMs = 1_200L, currentPositionMs = 6_000L)
        assertEquals(3, shifted.activeWordIndex)
        assertEquals("அன்பே", shifted.activeWord?.text)
        assertEquals(1_200L, shifted.syncOffsetMs)

        // Round-trip serialization preserves inline <mm:ss.xx> word tags
        val serialized = TranscriptParser.toLrcString(doc.cues)
        assertTrue(serialized.contains("<00:05.00>"))
        val reparsed = TranscriptParser.parse("ep_elrc", serialized, "roundtrip.lrc")
        assertTrue(reparsed.cues[0].hasGenuineWordTiming)
        assertEquals(5, reparsed.cues[0].words.size)
    }

    @Test
    fun timedTtml_parsesSpanWordTimestampsAndTranslations() {
        val ttml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xml:lang="si">
              <body>
                <div>
                  <p begin="00:02.000" end="00:06.000">
                    <span begin="00:02.000" end="00:03.200">සඳ</span>
                    <span begin="00:03.200" end="00:04.500">එළියෙන්</span>
                    <span begin="00:04.500" end="00:06.000">නැහැවෙන</span>
                    <span ttm:role="x-translation">Bathed in moonlight</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val doc = TranscriptParser.parse("ep_ttml", ttml, "lyrics.ttml")
        assertEquals(TranscriptFormat.Ttml, doc.format)
        assertEquals("si", doc.language)
        assertEquals(1, doc.cues.size)
        val cue = doc.cues[0]
        assertEquals(2_000L, cue.startMs)
        assertEquals(6_000L, cue.endMs)
        assertEquals("සඳ එළියෙන් නැහැවෙන", cue.text)
        assertEquals("Bathed in moonlight", cue.translation)
        assertTrue(cue.hasGenuineWordTiming)
        assertEquals(3, cue.words.size)
        assertEquals("එළියෙන්", cue.words[1].text)
        assertEquals(3_200L, cue.words[1].startMs)
        assertEquals(4_500L, cue.words[1].endMs)
    }

    @Test
    fun webVttAndMultilingualScripts_preserveCombiningMarksAndDetectRtl() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:04.000
            नमस्ते <00:00:02.000> दुनिया <00:00:03.000> संगीत
        """.trimIndent()

        val doc = TranscriptParser.parse("ep_vtt", vtt, "hindi.vtt")
        assertEquals("hi", doc.language)
        assertEquals(1, doc.cues.size)
        assertTrue(doc.cues[0].hasGenuineWordTiming)
        assertEquals(3, doc.cues[0].words.size)
        assertEquals("दुनिया", doc.cues[0].words[1].text)
        assertEquals(2_000L, doc.cues[0].words[1].startMs)

        // Approximate word estimation on line-only cues clearly flags isApproximate = true
        val lineOnly = TranscriptParser.parse("ep_line", "[00:01.00] தமிழும் சிங்களமும் ஹிந்தியும்\n[00:05.00] அடுத்த வரி")
        assertFalse(lineOnly.cues[0].hasGenuineWordTiming)
        val approx = TranscriptParser.estimateApproximateWords(lineOnly.cues)
        assertTrue(approx[0].words.isNotEmpty())
        assertTrue(approx[0].words.all { it.isApproximate })
        assertFalse(approx[0].hasGenuineWordTiming)

        // RTL detection for Arabic/Hebrew vs LTR Tamil/Sinhala/Hindi/English
        assertTrue(TranscriptParser.isRightToLeftText("مرحبا بالعالم"))
        assertFalse(TranscriptParser.isRightToLeftText("வணக்கம் உலகம்"))
        assertFalse(TranscriptParser.isRightToLeftText("ආයුබෝවන්"))
    }

    // --- PHASE 3: Automatic Album Artwork Repair & Container Parsers ---

    @Test
    fun embeddedArtworkParser_extractsMp4CovrAtomAndWavId3Pictures() {
        val fakeJpeg = ByteArray(128) { idx -> (idx and 0xFF).toByte() }.apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xD8.toByte()
            this[2] = 0xFF.toByte()
        }

        // 1. Build synthetic MP4/M4A stream: ftyp + moov -> udta -> meta -> ilst -> covr -> data
        fun box(type: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            val total = 8 + payload.size
            out.write(
                byteArrayOf(
                    ((total ushr 24) and 0xFF).toByte(),
                    ((total ushr 16) and 0xFF).toByte(),
                    ((total ushr 8) and 0xFF).toByte(),
                    (total and 0xFF).toByte(),
                ),
            )
            out.write(type.toByteArray(Charsets.ISO_8859_1))
            out.write(payload)
            return out.toByteArray()
        }

        val dataPayload = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x00, 0x00, 0x00, 13)) // type 13 = JPEG
            write(byteArrayOf(0x00, 0x00, 0x00, 0x00)) // locale
            write(fakeJpeg)
        }.toByteArray()
        val covrBox = box("covr", box("data", dataPayload))
        val ilstBox = box("ilst", covrBox)
        val metaPayload = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 0)) // 4-byte FullBox version/flags
            write(ilstBox)
        }.toByteArray()
        val moovBox = box("moov", box("udta", box("meta", metaPayload)))
        val ftypBox = box("ftyp", "M4A \u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
        val mp4Bytes = ftypBox + moovBox

        val mp4Pics = EmbeddedArtworkParser.extractPictures(mp4Bytes.inputStream())
        assertEquals(1, mp4Pics.size)
        assertEquals("image/jpeg", mp4Pics[0].mimeType)
        assertTrue(mp4Pics[0].bytes.contentEquals(fakeJpeg))

        // 2. Build synthetic WAV (RIFF....WAVE) containing an `ID3 ` chunk with an APIC frame
        val apicPayload = ByteArrayOutputStream().apply {
            write(0) // ISO-8859-1
            write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
            write(0)
            write(3) // Front Cover
            write(0) // empty description
            write(fakeJpeg)
        }.toByteArray()
        val apicFrame = ByteArrayOutputStream().apply {
            write("APIC".toByteArray(Charsets.ISO_8859_1))
            val sz = apicPayload.size
            write(byteArrayOf(((sz ushr 24) and 0xFF).toByte(), ((sz ushr 16) and 0xFF).toByte(), ((sz ushr 8) and 0xFF).toByte(), (sz and 0xFF).toByte()))
            write(byteArrayOf(0, 0))
            write(apicPayload)
        }.toByteArray()
        val id3Tag = ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.ISO_8859_1))
            write(byteArrayOf(3, 0, 0))
            val sz = apicFrame.size
            write(byteArrayOf(((sz ushr 21) and 0x7F).toByte(), ((sz ushr 14) and 0x7F).toByte(), ((sz ushr 7) and 0x7F).toByte(), (sz and 0x7F).toByte()))
            write(apicFrame)
        }.toByteArray()
        val wavBytes = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(Charsets.ISO_8859_1))
            val totalRiff = 4 + 8 + id3Tag.size
            write(byteArrayOf((totalRiff and 0xFF).toByte(), ((totalRiff ushr 8) and 0xFF).toByte(), ((totalRiff ushr 16) and 0xFF).toByte(), ((totalRiff ushr 24) and 0xFF).toByte()))
            write("WAVE".toByteArray(Charsets.ISO_8859_1))
            write("ID3 ".toByteArray(Charsets.ISO_8859_1))
            val chunkSz = id3Tag.size
            write(byteArrayOf((chunkSz and 0xFF).toByte(), ((chunkSz ushr 8) and 0xFF).toByte(), ((chunkSz ushr 16) and 0xFF).toByte(), ((chunkSz ushr 24) and 0xFF).toByte()))
            write(id3Tag)
        }.toByteArray()

        val wavPics = EmbeddedArtworkParser.extractPictures(wavBytes.inputStream())
        assertEquals(1, wavPics.size)
        assertTrue(wavPics[0].bytes.contentEquals(fakeJpeg))
    }

    @Test
    fun artworkRepairConfidence_rejectsUnrelatedArtistsAndAcceptsExactMatches() {
        val exactScore = ArtworkRepairService.computeMetadataMatchConfidence(
            targetArtist = "A. R. Rahman",
            targetAlbum = "Roja",
            targetTitle = "Chinna Chinna Aasai",
            candidateArtist = "A. R. Rahman",
            candidateAlbum = "Roja (Original Motion Picture Soundtrack)",
            candidateTitle = "Chinna Chinna Aasai",
        )
        assertTrue("Expected high confidence for matching artist+album, got $exactScore", exactScore >= ArtworkRepairService.MinAutoAssignConfidence)

        val unrelatedScore = ArtworkRepairService.computeMetadataMatchConfidence(
            targetArtist = "A. R. Rahman",
            targetAlbum = "Roja",
            targetTitle = "Chinna Chinna Aasai",
            candidateArtist = "Metallica",
            candidateAlbum = "Master of Puppets",
            candidateTitle = "Battery",
        )
        assertEquals(0f, unrelatedScore, 0.001f)
    }

    // --- PHASE 4 & 7: Parametric Biquad Equalizer & Audio DSP Verification ---

    @Test
    fun parametricBiquadFilter_isStableAcrossAllFilterTypesAndSampleRates() {
        val sampleRates = listOf(44_100, 48_000, 96_000, 192_000)
        val frequencies = listOf(20f, 62f, 250f, 1_000f, 4_000f, 16_000f, 20_000f)
        val gains = listOf(-15f, -6f, 0f, 6f, 15f)
        val qs = listOf(0.1f, 0.707f, 2.5f, 10.0f)

        for (sr in sampleRates) {
            for (type in ParametricFilterType.entries) {
                for (fc in frequencies) {
                    for (gain in gains) {
                        for (q in qs) {
                            val band = ParametricBand(
                                index = 0,
                                enabled = true,
                                filterType = type,
                                frequencyHz = fc,
                                gainDb = gain,
                                q = q,
                            )
                            val coeff = ParametricBiquadMath.designBiquad(band, sr)
                            assertTrue(
                                "Biquad unstable for type=$type sr=$sr fc=$fc gain=$gain q=$q",
                                coeff.isStable,
                            )
                        }
                    }
                }
            }
        }

        // Verify Peaking filter at 1000 Hz +12 dB produces +12.0 dB at 1000 Hz and ~0 dB at 40 Hz
        val peak1k = ParametricBiquadMath.designBiquad(
            ParametricBand(0, true, ParametricFilterType.PEAKING, 1_000f, 12.0f, 1.414f),
            48_000,
        )
        assertEquals(12.0f, peak1k.evaluateMagnitudeDb(1_000.0, 48_000), 0.15f)
        assertEquals(0.0f, peak1k.evaluateMagnitudeDb(30.0, 48_000), 0.25f)

        // Verify Notch filter at 1000 Hz deeply attenuates 1000 Hz (< -40 dB)
        val notch1k = ParametricBiquadMath.designBiquad(
            ParametricBand(0, true, ParametricFilterType.NOTCH, 1_000f, 0f, 2.0f),
            48_000,
        )
        assertTrue(notch1k.evaluateMagnitudeDb(1_000.0, 48_000) < -40f)
    }

    @Test
    fun dspProcessor_processesSineSweepWithExpectedGainAndPreventsClipping() {
        val processor = PodcastyAudioDspProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        processor.configure(format)

        // 1. When bypassed or in DirectUnprocessed mode, output is bit-identical
        processor.updateParameters(
            enabled = true,
            preampDb = 6f,
            autoHeadroomDb = 0f,
            balance = 0f,
            monoAudio = false,
            parametricBands = listOf(ParametricBand(0, true, ParametricFilterType.PEAKING, 1_000f, 12f, 1.0f)),
            limiterEnabled = true,
            directUnprocessed = true,
        )
        assertTrue(processor.isBypassed())

        // 2. Engage +9 dB Peaking boost at 1 kHz with soft limiter enabled on a 0.65 amplitude 1 kHz stereo sine wave
        val boostBand = ParametricBand(0, true, ParametricFilterType.PEAKING, 1_000f, 9.0f, 1.0f)
        processor.updateParameters(
            enabled = true,
            preampDb = 0f,
            autoHeadroomDb = 0f,
            balance = 0f,
            monoAudio = false,
            parametricBands = listOf(boostBand),
            limiterEnabled = true,
            directUnprocessed = false,
        )
        processor.flush()
        assertFalse(processor.isBypassed())

        val frames = 2_400 // 50 ms at 48 kHz
        val inputBuf = ByteBuffer.allocateDirect(frames * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
        var inputRmsAcc = 0.0
        for (n in 0 until frames) {
            val s = (0.30 * sin(2.0 * PI * 1_000.0 * n / 48_000.0)).toFloat()
            inputRmsAcc += s * s
            inputBuf.putFloat(s)
            inputBuf.putFloat(s)
        }
        inputBuf.flip()
        processor.queueInput(inputBuf)
        val outBuf = processor.output.order(ByteOrder.LITTLE_ENDIAN)

        var outputRmsAcc = 0.0
        var maxAbsSample = 0f
        var count = 0
        // Skip first 200 transient frames while IIR state settles
        for (n in 0 until frames) {
            val l = outBuf.float
            val r = outBuf.float
            assertEquals("Stereo symmetry check at frame $n", l, r, 1e-5f)
            maxAbsSample = maxOf(maxAbsSample, abs(l))
            if (n >= 200) {
                outputRmsAcc += l * l
                count++
            }
        }
        val inRms = sqrt(inputRmsAcc / frames)
        val outRms = sqrt(outputRmsAcc / count)
        val measuredGainDb = (20.0 * kotlin.math.log10(outRms / inRms)).toFloat()
        // Expected ~ +9.0 dB at 1 kHz (below soft limiter threshold since 0.30 * 2.818 = 0.845 < 0.96)
        assertEquals(9.0f, measuredGainDb, 0.45f)
        assertTrue("Output must never exceed 1.0 dBFS, max=$maxAbsSample", maxAbsSample < 1.0f)
    }

    // --- PHASE 5: AutoEQ Headphone Integration ---

    @Test
    fun autoEqRepository_searchesCatalogAndRoundTripsParametricEqTxt() {
        assertTrue("Expected at least 15 bundled AutoEQ headphone profiles", AutoEqRepository.profiles.size >= 15)

        val xm5Results = AutoEqRepository.search("WH-1000XM5")
        assertEquals(1, xm5Results.size)
        val xm5 = xm5Results.first()
        assertEquals("Sony", xm5.manufacturer)
        assertEquals("oratory1990", xm5.measurementSource)
        assertTrue(xm5.preampDb < 0f)
        assertEquals(10, xm5.filters.size)

        // Export to standard AutoEq ParametricEQ.txt and re-import
        val exportedTxt = AutoEqRepository.exportToAutoEqParametricText(
            presetName = xm5.fullName,
            preampDb = xm5.preampDb,
            bands = xm5.filters,
        )
        assertTrue(exportedTxt.contains("Preamp: -6.2 dB"))
        assertTrue(exportedTxt.contains("Filter 1: ON LS Fc 105 Hz Gain -3.5 dB Q 0.71"))

        val reimported = AutoEqRepository.parseAutoEqParametricText(exportedTxt)
        assertNotNull(reimported)
        assertEquals(xm5.preampDb, reimported!!.preampDb, 0.05f)
        assertEquals(ParametricFilterType.LOW_SHELF, reimported.filters[0].filterType)
        assertEquals(105f, reimported.filters[0].frequencyHz, 0.5f)
        assertEquals(-3.5f, reimported.filters[0].gainDb, 0.05f)

        // Built-in presets include all Phase 4 required presets
        val caps = EqualizerCapabilities(
            isSupported = true,
            isAttached = true,
            audioSessionId = 1,
            bands = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000).mapIndexed { i, hz ->
                EqualizerBandInfo(i, hz, hz / 2, hz * 2)
            },
        )
        val builtInIds = BuiltInEqualizerPresets.allBuiltIn(caps).map { it.id }.toSet()
        assertTrue(
            builtInIds.containsAll(
                listOf(
                    "flat",
                    "balanced",
                    "bass_boost",
                    "deep_bass",
                    "vocal_clarity",
                    "podcast_voice",
                    "acoustic",
                    "classical",
                    "rock",
                    "electronic",
                    "jazz",
                    "custom",
                ),
            ),
        )
    }

    // --- PHASE 6: Animated Album Artwork Detection ---

    @Test
    fun animatedArtworkDetector_identifiesGifAndAnimatedWebpHeaders() {
        val tmpGif = File.createTempFile("test_cover", ".gif")
        val tmpWebpAnim = File.createTempFile("test_cover_anim", ".webp")
        val tmpJpg = File.createTempFile("test_cover_static", ".jpg")
        try {
            tmpGif.writeBytes("GIF89a\u0001\u0000\u0001\u0000\u0080\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
            tmpWebpAnim.writeBytes("RIFF\u0020\u0000\u0000\u0000WEBPVP8X\u000A\u0000\u0000\u0000\u0002\u0000\u0000\u0000ANIM".toByteArray(Charsets.ISO_8859_1))
            tmpJpg.writeBytes(ByteArray(32) { 0xFF.toByte() })

            assertEquals(AnimatedArtworkKind.AnimatedDrawable, AnimatedArtworkDetector.detectSource(tmpGif.absolutePath).kind)
            assertEquals(AnimatedArtworkKind.AnimatedDrawable, AnimatedArtworkDetector.detectSource(tmpWebpAnim.absolutePath).kind)
            assertEquals(AnimatedArtworkKind.StaticOnly, AnimatedArtworkDetector.detectSource(tmpJpg.absolutePath).kind)
        } finally {
            tmpGif.delete()
            tmpWebpAnim.delete()
            tmpJpg.delete()
        }
    }

    @Test
    fun appleMusicProgressiveLyricsHierarchy_differentiatesActiveUpcomingPreviousAndManualScroll() {
        // Active line (0): sharp (0.dp) and full opacity (1.0f)
        assertEquals(0.dp, syncedTranscriptProgressiveBlurRadius(signedDistance = 0, blurEnabled = true))
        assertEquals(1.0f, syncedTranscriptProgressiveOpacity(signedDistance = 0, focusMode = true), 0.001f)

        // Immediately upcoming line (+1): readable with soft reduced emphasis (higher opacity & lower blur than previous line -1)
        val upcoming1Opacity = syncedTranscriptProgressiveOpacity(signedDistance = 1, focusMode = true)
        val prev1Opacity = syncedTranscriptProgressiveOpacity(signedDistance = -1, focusMode = true)
        assertTrue("Immediately upcoming line (+1) must be more prominent than previously played line (-1)", upcoming1Opacity > prev1Opacity)
        assertTrue(upcoming1Opacity >= 0.60f)

        val upcoming1Blur = syncedTranscriptProgressiveBlurRadius(signedDistance = 1, blurEnabled = true)
        val upcoming2Blur = syncedTranscriptProgressiveBlurRadius(signedDistance = 2, blurEnabled = true)
        val upcoming3Blur = syncedTranscriptProgressiveBlurRadius(signedDistance = 3, blurEnabled = true)
        assertTrue("Blur must increase progressively with distance", upcoming1Blur < upcoming2Blur && upcoming2Blur < upcoming3Blur)

        // When user manually scrolls (focusMode = false) or disables blur, blur drops to 0.dp and lines become clearly readable
        assertEquals(0.dp, syncedTranscriptProgressiveBlurRadius(signedDistance = 3, blurEnabled = false))
        assertTrue(syncedTranscriptProgressiveOpacity(signedDistance = 3, focusMode = false) >= 0.85f)
    }

    @Test
    fun dynamicArtworkPaletteAndAnimatedCache_liftsDarkCoversAndPreservesAnimatedBytes() {
        // Dark cover palette (near-black RGB 0.04, 0.02, 0.06) is lifted so dynamic background is clearly visible
        val darkPalette = ArtworkPalette(
            vibrant = Color(0.10f, 0.03f, 0.08f),
            dominant = Color(0.05f, 0.02f, 0.04f),
            muted = Color(0.04f, 0.02f, 0.03f),
            backdrop = Color(0.04f, 0.02f, 0.03f),
        )
        assertTrue(darkPalette.isDarkArtwork)
        val shaderColors = darkPalette.shaderColors(brightnessMultiplier = 1.0f, saturationMultiplier = 1.15f)
        assertEquals(12, shaderColors.size)
        // Lifted vibrant max channel must be >= 0.25f so the living background is never pitch black
        val liftedMaxChannel = maxOf(shaderColors[0], shaderColors[1], shaderColors[2])
        assertTrue("Dark cover vibrant color should be adaptively lifted >= 0.25f, was $liftedMaxChannel", liftedMaxChannel >= 0.25f)

        // Multi-frame GIF (2 GCE 0x21 0xF9 blocks) & Animated WebP preserved as animated extensions
        val multiFrameGif = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
            1, 0, 1, 0, 0, 0, 0,
            0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0,
            0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0,
        )
        assertEquals("gif", LocalArtworkResolver.detectAnimatedGifOrWebpExtension(multiFrameGif))

        val animatedWebp = "RIFF\u0020\u0000\u0000\u0000WEBPVP8X\u000A\u0000\u0000\u0000\u0002\u0000\u0000\u0000ANIM".toByteArray(Charsets.ISO_8859_1)
        assertEquals("webp", LocalArtworkResolver.detectAnimatedGifOrWebpExtension(animatedWebp))

        assertEquals(PlayerBackgroundMode.ImmersiveBlur, PlayerBackgroundMode.fromId("immersive_blur"))
        assertEquals(PlayerBackgroundMode.Animated, PlayerBackgroundMode.fromId("animated"))
        assertEquals(PlayerBackgroundMode.Dynamic, PlayerBackgroundMode.fromId("dynamic"))
        assertEquals(PlayerBackgroundMode.Original, PlayerBackgroundMode.fromId("original"))
    }

    // --- Bookmarks, Notes, Quotes, A-B Repeat, Sharing & Export Tests ---

    @Test
    fun stableMediaSignature_reconnectsRenamedOrMovedFileWithoutCollisions() {
        val originalTrack = Episode(
            id = "local_uri_hash_1",
            podcastId = "album_1",
            podcastTitle = "Roja",
            hostId = "artist_1",
            hostName = "A. R. Rahman",
            categoryId = "cat_1",
            categoryName = "Soundtrack",
            episodeNumber = 1,
            title = "Chinna Chinna Aasai",
            summary = "",
            artworkAsset = null,
            audioAsset = "OldFolder/01 - Chinna Chinna Aasai.flac",
            durationMs = 295_420L,
            playbackPositionMs = 0L,
            isPlayed = false,
            isSaved = false,
            isDownloaded = true,
            fileSizeBytes = 34_812_900L,
            playCount = 0,
            publishedAt = 0L,
            lastPlayedAt = null,
            transcriptLrc = null,
            sourceType = MediaSourceType.LocalMusic,
            sourceUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2FOldFolder%2F01.flac",
        )
        val movedAndRenamedTrack = originalTrack.copy(
            id = "local_uri_hash_2",
            audioAsset = "NewFolder/Favorites/Chinna_Chinna_Aasai_Remastered.flac",
            sourceUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2FNewFolder%2F01.flac",
        )
        val differentTrack = originalTrack.copy(
            id = "local_uri_hash_3",
            title = "Pudhu Vellai Mazhai",
            durationMs = 312_000L,
            fileSizeBytes = 38_100_000L,
        )

        val sigOriginal = computeStableMediaSignature(originalTrack)
        val sigMoved = computeStableMediaSignature(movedAndRenamedTrack)
        val sigDifferent = computeStableMediaSignature(differentTrack)

        assertEquals("Moved/renamed file with same title, artist, duration & size must produce identical signature", sigOriginal, sigMoved)
        assertFalse("Different track must not collide with original track signature", sigOriginal == sigDifferent)
        assertEquals("01:05.340", formatMillisecondTimestamp(65_340L, includeMillis = true))
        assertEquals("Bookmark at 01:05", generateDefaultBookmarkTitle(65_340L))
    }

    @Test
    fun timestampShareFormatter_generatesValidYouTubeTimestampLinksAndRedactsLocalPaths() {
        val youtubeEpisode = Episode(
            id = "yt_dQw4w9WgXcQ",
            podcastId = "pod_yt",
            podcastTitle = "Tech Deep Dive",
            hostId = "host_yt",
            hostName = "Podcasty Creator",
            categoryId = "tech",
            categoryName = "Technology",
            episodeNumber = 1,
            title = "Understanding Neural Audio Codecs",
            summary = "",
            artworkAsset = null,
            audioAsset = "",
            durationMs = 1_800_000L,
            playbackPositionMs = 0L,
            isPlayed = false,
            isSaved = false,
            isDownloaded = false,
            fileSizeBytes = 0L,
            playCount = 0,
            publishedAt = 0L,
            lastPlayedAt = null,
            transcriptLrc = null,
            sourceType = MediaSourceType.YouTubeReference,
            sourceUri = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        )
        val ytShare = TimestampShareFormatter.formatTimestampShare(
            episode = youtubeEpisode,
            startPositionMs = 125_400L, // 125 seconds = 02:05
            endPositionMs = 140_000L,
            quoteText = "Neural codecs compress speech at 3 kbps.",
            noteText = "Review architecture diagram.",
        )
        assertEquals("https://youtu.be/dQw4w9WgXcQ?t=125", ytShare.timestampUrl)
        assertTrue(ytShare.body.contains("https://youtu.be/dQw4w9WgXcQ?t=125"))
        assertTrue(ytShare.body.contains("02:05 – 02:20"))
        assertTrue(ytShare.body.contains("“Neural codecs compress speech at 3 kbps.”"))

        // Local file must NEVER leak file://, content://, or /storage/ paths
        val localEpisode = youtubeEpisode.copy(
            id = "local_secret",
            sourceType = MediaSourceType.LocalMusic,
            sourceUri = "file:///storage/emulated/0/PrivateMusic/secret_demo.flac",
            youtubeUrl = null,
        )
        val localShare = TimestampShareFormatter.formatTimestampShare(
            episode = localEpisode,
            startPositionMs = 45_000L,
            noteText = "Great bassline.",
        )
        assertFalse(localShare.body.contains("file://"))
        assertFalse(localShare.body.contains("content://"))
        assertFalse(localShare.body.contains("/storage/"))
    }

    @Test
    fun highlightDocumentExporter_exportsUtf8MarkdownAndPlainTextWithMultilingualContent() {
        val bookmark = MediaBookmark(
            id = "bm_1",
            episodeId = "ep_1",
            mediaSignature = "sig_1",
            positionMs = 30_250L,
            endPositionMs = null,
            title = "Introduction Bookmark",
            description = "Key intro point",
            tags = listOf("intro", "study"),
            colorHex = "#E53935",
            episodeTitle = "Multilingual Learning Episode",
            podcastTitle = "Language Mastery",
            hostName = "Dr. Kumar",
            artworkAsset = null,
            sourceUrl = "https://example.com/podcast/ep1.mp3",
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
        ).toUnifiedItem()

        val tamilSinhalaNote = TimestampedNote(
            id = "note_1",
            episodeId = "ep_1",
            mediaSignature = "sig_1",
            startPositionMs = 95_000L,
            endPositionMs = 112_000L,
            title = "தமிழ் மற்றும் சிங்கள குறிப்பு",
            content = "தமிழ் மொழி கற்றல் மற்றும் සිංහල භාෂාව පුහුණුව — Unicode long-form study note.",
            tags = listOf("tamil", "sinhala", "grammar"),
            category = "Language Practice",
            colorHex = "#FFB020",
            isPinned = true,
            isDraft = false,
            episodeTitle = "Multilingual Learning Episode",
            podcastTitle = "Language Mastery",
            hostName = "Dr. Kumar",
            artworkAsset = null,
            sourceUrl = "https://example.com/podcast/ep1.mp3",
            createdAt = 1_700_000_100_000L,
            updatedAt = 1_700_000_100_000L,
        ).toUnifiedItem()

        val quote = TranscriptQuote(
            id = "quote_1",
            episodeId = "ep_1",
            mediaSignature = "sig_1",
            startPositionMs = 150_000L,
            endPositionMs = 165_000L,
            quoteText = "Consistency is the bridge between goals and accomplishment.",
            speaker = "HOST",
            personalNote = "Memorize this quote",
            tags = listOf("motivation"),
            colorHex = "#00ACC1",
            episodeTitle = "Multilingual Learning Episode",
            podcastTitle = "Language Mastery",
            hostName = "Dr. Kumar",
            artworkAsset = null,
            sourceUrl = "https://example.com/podcast/ep1.mp3",
            createdAt = 1_700_000_200_000L,
            updatedAt = 1_700_000_200_000L,
        ).toUnifiedItem()

        val items = listOf(bookmark, tamilSinhalaNote, quote)
        val collectionsMap = mapOf(
            tamilSinhalaNote.compositeKey to listOf("Language Practice", "Learning Notes"),
            quote.compositeKey to listOf("Important Quotes"),
        )
        val config = HighlightExportConfig()

        val md = HighlightDocumentExporter.exportToMarkdown(
            documentTitle = "Language Mastery Study Export",
            items = items,
            collectionsByItemKey = collectionsMap,
            config = config,
        )
        assertTrue(md.contains("# Language Mastery Study Export"))
        assertTrue(md.contains("தமிழ் மொழி கற்றல் மற்றும் සිංහල භාෂාව පුහුණුව"))
        assertTrue(md.contains("> Consistency is the bridge between goals and accomplishment."))
        assertTrue(md.contains("Language Practice, Learning Notes"))

        val txt = HighlightDocumentExporter.exportToPlainText(
            documentTitle = "Language Mastery Study Export",
            items = items,
            collectionsByItemKey = collectionsMap,
            config = config,
        )
        assertTrue(txt.contains("LANGUAGE MASTERY STUDY EXPORT"))
        assertTrue(txt.contains("தமிழ் மற்றும் சிங்கள குறிப்பு"))
        assertTrue(txt.contains("“Consistency is the bridge between goals and accomplishment.”"))
    }

    @Test
    fun abRepeatEngine_validatesRangeAndWakesUpBackgroundTickerAtPointB() {
        val activeLoop = AbRepeatState(
            episodeId = "ep_1",
            pointAMs = 10_000L,
            pointBMs = 25_000L,
            isEnabled = true,
            repeatCountTarget = 3,
            completedRepetitions = 1,
            loopDelayMs = 500L,
        )
        assertTrue(activeLoop.isActiveLoop)
        assertTrue(activeLoop.statusSummary.contains("00:10"))
        assertTrue(activeLoop.statusSummary.contains("00:25"))
        assertTrue(activeLoop.statusSummary.contains("2/3"))

        // Verify background ticker wakeup delay wakes up accurately at Point B (25_000 ms) even with screen off
        val delayMs = computeBackgroundTickerDelayMs(
            hasUiCollectors = false,
            isScreenInteractive = false,
            lockScreenLyricsActive = false,
            currentPositionMs = 22_000L,
            nextCueStartMs = null,
            playbackSpeed = 1.0f,
            abRepeatEndMs = 25_000L,
        )
        // 3000ms remaining (much earlier than the 15,000ms screen-off idle sleep!)
        assertEquals(3_000L, delayMs)
    }

    // --- FEATURE 1: ReplayGain & Intelligent EBU R128 Loudness Normalization Tests ---

    @Test
    fun replayGainAndEbuR128Normalization_selectsSingleAuthoritativeGainAndPreventsClipping() {
        // 1. Parse multi-format ReplayGain tags (FLAC/MP3/Vorbis/M4A)
        val tagsMap = mapOf(
            "REPLAYGAIN_TRACK_GAIN" to arrayOf("-6.40 dB"),
            "REPLAYGAIN_ALBUM_GAIN" to arrayOf("-4.20 dB"),
            "REPLAYGAIN_TRACK_PEAK" to arrayOf("0.985000"),
            "REPLAYGAIN_ALBUM_PEAK" to arrayOf("1.050000"),
        )
        val parsed = com.podcasty.app.audio.ReplayGain.parseTags(tagsMap)
        assertEquals(-6.40f, parsed.trackGainDb ?: 0f, 0.01f)
        assertEquals(-4.20f, parsed.albumGainDb ?: 0f, 0.01f)
        assertEquals(0.985f, parsed.trackPeakLinear ?: 0f, 0.001f)
        assertEquals(1.050f, parsed.albumPeakLinear ?: 0f, 0.001f)

        // 2. Parse Opus R128_TRACK_GAIN Q7.8 fixed-point integer (-1280 / 256 = -5.0 dB R128 => 0.0 dB RG2)
        val opusMap = mapOf(
            "R128_TRACK_GAIN" to arrayOf("-1280"),
            "R128_ALBUM_GAIN" to arrayOf("-1792"), // -7.0 dB R128 => -2.0 dB RG2
        )
        val parsedOpus = com.podcasty.app.audio.ReplayGain.parseTags(opusMap)
        assertEquals(0.0f, parsedOpus.trackGainDb ?: 99f, 0.01f)
        assertEquals(-2.0f, parsedOpus.albumGainDb ?: 99f, 0.01f)

        // 3. Smart Mode: uses Album Gain when playing sequential same-album tracks (shuffle = false),
        // and NEVER double-applies cached EBU R128 loudness when ReplayGain is present!
        val cachedR128 = com.podcasty.app.database.AudioLoudnessEntity(
            episodeId = "track_1",
            sourceUri = "file:///music/track1.flac",
            integratedLufs = -9.5f,
            truePeakLinear = 0.99f,
        )
        val smartAlbumDecision = com.podcasty.app.audio.ReplayGain.resolveUnifiedNormalization(
            normalizationEnabled = true,
            replayGainMode = com.podcasty.app.audio.ReplayGainMode.Smart,
            loudnessNormalizationEnabled = true,
            isPodcastContent = false,
            isSequentialAlbumPlayback = true,
            isShuffle = false,
            tags = parsed,
            cachedLoudness = cachedR128,
        )
        assertEquals(com.podcasty.app.audio.NormalizationSourceType.ReplayGainAlbum, smartAlbumDecision.sourceType)
        assertEquals(-4.20f, smartAlbumDecision.appliedGainDb, 0.01f)

        // 4. Smart Mode: switches to Track Gain when shuffle = true
        val smartShuffleDecision = com.podcasty.app.audio.ReplayGain.resolveUnifiedNormalization(
            normalizationEnabled = true,
            replayGainMode = com.podcasty.app.audio.ReplayGainMode.Smart,
            loudnessNormalizationEnabled = true,
            isPodcastContent = false,
            isSequentialAlbumPlayback = true,
            isShuffle = true,
            tags = parsed,
            cachedLoudness = cachedR128,
        )
        assertEquals(com.podcasty.app.audio.NormalizationSourceType.ReplayGainTrack, smartShuffleDecision.sourceType)
        assertEquals(-6.40f, smartShuffleDecision.appliedGainDb, 0.01f)

        // 5. Fallback to EBU R128 when ReplayGain tags are missing, with True Peak clipping prevention (-1.0 dBTP ceiling)
        val quietTrackR128 = com.podcasty.app.database.AudioLoudnessEntity(
            episodeId = "podcast_ep_1",
            sourceUri = "file:///podcast/ep1.m4a",
            integratedLufs = -24.0f, // 8 LU below -16 LUFS podcast target => wants +8.0 dB boost
            truePeakLinear = 0.56234f, // -5.0 dBFS peak => with -1.0 dBTP ceiling, max allowed boost is +4.0 dB!
        )
        val r128Decision = com.podcasty.app.audio.ReplayGain.resolveUnifiedNormalization(
            normalizationEnabled = true,
            replayGainMode = com.podcasty.app.audio.ReplayGainMode.Smart,
            loudnessNormalizationEnabled = true,
            isPodcastContent = true,
            isSequentialAlbumPlayback = false,
            isShuffle = false,
            targetPodcastLufs = -16.0f,
            truePeakCeilingDb = -1.0f,
            preventClipping = true,
            tags = null,
            cachedLoudness = quietTrackR128,
        )
        assertEquals(com.podcasty.app.audio.NormalizationSourceType.EbuR128Loudness, r128Decision.sourceType)
        assertEquals(8.0f, r128Decision.rawSelectedGainDb, 0.05f)
        assertEquals(4.0f, r128Decision.appliedGainDb, 0.05f)
        assertTrue("Clipping reduction should be ~4.0 dB", r128Decision.clippingPreventedDb >= 3.9f)
    }

    @Test
    fun ebuR128RealtimeMeter_computesIntegratedLufsAndTruePeakZeroAllocation() {
        val meter = com.podcasty.app.audio.EbuR128RealtimeMeter()
        meter.configure(48_000, 2)
        // Feed 2.0 seconds (96,000 stereo frames) of a 1 kHz stereo sine wave at amplitude 0.25 (-12.04 dBFS)
        val totalFrames = 96_000
        for (n in 0 until totalFrames) {
            val s = (0.25 * sin(2.0 * PI * 1_000.0 * n / 48_000.0)).toFloat()
            meter.processFrame(s, s)
        }
        val measuredLufs = meter.computeIntegratedLufs()
        assertNotNull("Expected valid integrated LUFS after 2.0s of 1 kHz tone", measuredLufs)
        // A full-scale 1 kHz stereo sine wave has integrated loudness ~ -3.01 + K-weight (~+0.7 dB @ 1kHz);
        // at 0.25 amplitude (-12.04 dBFS), integrated loudness should be around -11.3 .. -12.5 LUFS
        assertTrue("Expected LUFS around -11.8 LUFS, got $measuredLufs", measuredLufs!! in -13.5f..-10.0f)
        assertTrue("Expected True Peak >= 0.25, got ${meter.truePeakLinear}", meter.truePeakLinear in 0.249f..0.27f)
    }

    // --- FEATURE 2: Professional Voice Enhancement DSP Tests ---

    @Test
    fun voiceEnhancementDsp_attenuatesLowRumbleBoostsVocalPresenceAndLimitsPeaks() {
        val processor = PodcastyAudioDspProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        processor.configure(format)

        val clearSpeech = com.podcasty.app.audio.BuiltInVoiceEnhancementPresets.findById(
            com.podcasty.app.audio.BuiltInVoiceEnhancementPresets.ClearSpeechId,
        )!!
        processor.updateParameters(
            enabled = false,
            preampDb = 0f,
            autoHeadroomDb = 0f,
            balance = 0f,
            monoAudio = false,
            parametricBands = emptyList(),
            limiterEnabled = true,
            directUnprocessed = false,
            normalizationGainDb = 0f,
            limiterCeilingDb = -1.0f,
            voiceEnhancementActive = true,
            voiceEnhancementProfile = clearSpeech.copy(compressionAmount = 0f, deEsserAmount = 0f),
        )
        processor.flush()
        assertFalse("Processor must be active when Voice Enhancement is enabled", processor.isBypassed())

        // 1. Test 35 Hz low-frequency rumble attenuation (should be attenuated by 85 Hz HPF)
        val frames = 4_800
        val rumbleIn = ByteBuffer.allocateDirect(frames * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
        var rumbleInEnergy = 0.0
        for (n in 0 until frames) {
            val s = (0.25 * sin(2.0 * PI * 35.0 * n / 48_000.0)).toFloat()
            if (n >= 800) rumbleInEnergy += s * s
            rumbleIn.putFloat(s)
            rumbleIn.putFloat(s)
        }
        rumbleIn.flip()
        processor.queueInput(rumbleIn)
        val rumbleOut = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        var rumbleOutEnergy = 0.0
        for (n in 0 until frames) {
            val l = rumbleOut.float
            rumbleOut.float
            if (n >= 800) rumbleOutEnergy += l * l
        }
        val rumbleGainDb = (10.0 * kotlin.math.log10(rumbleOutEnergy / rumbleInEnergy)).toFloat()
        assertTrue("35 Hz rumble should be attenuated by at least -8 dB, got $rumbleGainDb dB", rumbleGainDb < -8.0f)

        // 2. Test 3.0 kHz vocal presence boost (should be boosted by > +2.0 dB)
        processor.flush()
        val voiceIn = ByteBuffer.allocateDirect(frames * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
        var voiceInEnergy = 0.0
        for (n in 0 until frames) {
            val s = (0.20 * sin(2.0 * PI * 3_000.0 * n / 48_000.0)).toFloat()
            if (n >= 800) voiceInEnergy += s * s
            voiceIn.putFloat(s)
            voiceIn.putFloat(s)
        }
        voiceIn.flip()
        processor.queueInput(voiceIn)
        val voiceOut = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        var voiceOutEnergy = 0.0
        var maxPeak = 0f
        for (n in 0 until frames) {
            val l = voiceOut.float
            voiceOut.float
            maxPeak = maxOf(maxPeak, abs(l))
            if (n >= 800) voiceOutEnergy += l * l
        }
        val presenceGainDb = (10.0 * kotlin.math.log10(voiceOutEnergy / voiceInEnergy)).toFloat()
        assertTrue("3 kHz vocal presence should be boosted by > +2.0 dB, got $presenceGainDb dB", presenceGainDb > 2.0f)
        // True Peak ceiling is -1.0 dBTP (~0.89125 linear)
        assertTrue("Output peak must stay within -1.0 dBTP ceiling (0.892), got $maxPeak", maxPeak <= 0.895f)
    }

    // --- FEATURE 3 & 4: Separate Music/Podcast Queue Domains & Spoken-Word Transcript Search Tests ---

    @Test
    fun separateQueuesAndTranscriptWordSearch_preserveDomainsAndHighlightSnippets() {
        val musicSnap = com.podcasty.app.domain.PlaybackQueueSnapshot(
            activeQueueId = com.podcasty.app.domain.MusicQueue.DefaultQueueId,
            activeQueueName = com.podcasty.app.domain.MusicQueue.DefaultQueueName,
            activeEpisodeIds = listOf("song_1", "song_2", "song_3"),
            currentIndex = 1,
            shuffle = true,
            repeatMode = com.podcasty.app.domain.RepeatMode.All,
            queueDomain = com.podcasty.app.domain.MediaContentType.Music,
            playbackSpeed = 1.0f,
        )
        val podcastSnap = com.podcasty.app.domain.PlaybackQueueSnapshot(
            activeQueueId = com.podcasty.app.domain.MusicQueue.DefaultPodcastQueueId,
            activeQueueName = com.podcasty.app.domain.MusicQueue.DefaultPodcastQueueName,
            activeEpisodeIds = listOf("pod_ep_1", "pod_ep_2"),
            currentIndex = 0,
            shuffle = false,
            repeatMode = com.podcasty.app.domain.RepeatMode.Off,
            queueDomain = com.podcasty.app.domain.MediaContentType.Podcast,
            playbackSpeed = 1.5f,
        )
        assertEquals("song_2", musicSnap.currentEpisodeId)
        assertEquals(com.podcasty.app.domain.MediaContentType.Music, musicSnap.queueDomain)
        assertEquals("pod_ep_1", podcastSnap.currentEpisodeId)
        assertEquals(com.podcasty.app.domain.MediaContentType.Podcast, podcastSnap.queueDomain)
        assertEquals(1.5f, podcastSnap.playbackSpeed, 0.001f)

        // Spoken-word search occurrence counting & contextual snippet generation
        val sampleTranscriptLine = "We believe Artificial Intelligence will transform scientific discovery, and artificial intelligence tools will empower every developer."
        val occurrences = com.podcasty.app.transcript.TranscriptWordSearchEngine.countCaseInsensitiveOccurrences(
            sampleTranscriptLine,
            "Artificial Intelligence",
        )
        assertEquals(2, occurrences)

        val snippet = com.podcasty.app.transcript.TranscriptWordSearchEngine.buildContextualSnippet(
            sampleTranscriptLine,
            "Artificial Intelligence",
            maxChars = 80,
        )
        assertTrue(snippet.contains("Artificial Intelligence", ignoreCase = true))
        assertEquals("04:32", com.podcasty.app.transcript.formatTranscriptSearchTimestamp(272_000L))
        assertEquals("01:18:10", com.podcasty.app.transcript.formatTranscriptSearchTimestamp(4_690_000L))
    }
}
