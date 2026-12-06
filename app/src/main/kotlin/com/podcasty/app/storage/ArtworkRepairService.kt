/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.storage

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.podcasty.app.core.UnicodeSortUtil
import com.podcasty.app.database.EpisodeEntity
import com.podcasty.app.database.HostEntity
import com.podcasty.app.database.PodcastEntity
import com.podcasty.app.database.PodcastyDao
import com.podcasty.app.storage.core.StorageLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class OnlineArtworkCandidate(
    val source: String,
    val title: String,
    val artist: String,
    val album: String,
    val imageUrl: String,
    val confidenceScore: Float,
)

data class ArtworkRepairReport(
    val inspectedCount: Int,
    val repairedLocalCount: Int,
    val repairedOnlineCount: Int,
    val skippedCustomCount: Int,
    val remainingMissingCount: Int,
)

/**
 * Automatic & manual album artwork repair service (Phase 3).
 *
 * Strictly enforces the 8-tier artwork resolution hierarchy:
 * 1. User-selected custom artwork (`custom_art_<episodeId>.*`) — NEVER overwritten automatically.
 * 2. Valid embedded front-cover artwork (TagLib + EmbeddedArtworkParser + MediaMetadataRetriever).
 * 3. Previously verified cached artwork.
 * 4. Accessible MediaStore artwork.
 * 5. Associated local folder artwork (`cover.jpg`, `folder.jpg`, `front.png`, `album.jpg`).
 * 6. Existing podcast or track metadata artwork (sibling tracks in the same album).
 * 7. Optional authorized online artwork providers (MusicBrainz / Cover Art Archive & iTunes Search API)
 *    with strict artist + album/title similarity matching, rate-limiting, and disk caching.
 * 8. Existing Podcasty placeholder.
 *
 * Never modifies original audio files without explicit user action through the Tag Editor.
 */
class ArtworkRepairService(
    private val context: Context,
    private val dao: PodcastyDao,
    private val artworkResolver: LocalArtworkResolver,
) {
    /**
     * Repairs missing, invalid, or corrupted artwork across existing library entries in place
     * without requiring a full library rescan or modifying original audio files.
     */
    suspend fun repairExistingLibraryArtwork(
        allowOnlineLookup: Boolean,
        preferWifiOnly: Boolean,
        onProgress: ((repaired: Int, inspected: Int) -> Unit)? = null,
    ): ArtworkRepairReport = withContext(Dispatchers.IO) {
        val folders = dao.getAllMusicFolders()
        val albumKnownArtwork = HashMap<String, String>()
        val folderCoverMemo = HashMap<String, String?>()

        // First pass: collect all tracks and map albums that already have verified valid artwork
        val allTracks = ArrayList<EpisodeEntity>(512)
        for (folder in folders) {
            val stamps = dao.getExistingTrackStampsForFolder(folder.treeUri)
            for (stamp in stamps) {
                val ep = dao.getEpisodeById(stamp.id) ?: continue
                allTracks += ep
                val art = ep.artworkAsset
                if (!art.isNullOrBlank() && LocalArtworkResolver.isUsableCachedArtworkFile(art)) {
                    albumKnownArtwork.putIfAbsent(ep.podcastId, art)
                }
            }
        }

        var inspected = 0
        var repairedLocal = 0
        var repairedOnline = 0
        var skippedCustom = 0
        var remainingMissing = 0
        val canUseNetwork = allowOnlineLookup && isNetworkAllowed(preferWifiOnly)
        var onlineLookupsPerformed = 0

        for (track in allTracks) {
            inspected++
            val currentArt = track.artworkAsset
            if (artworkResolver.isUserCustomArtwork(track.id, currentArt)) {
                skippedCustom++
                continue
            }
            if (!currentArt.isNullOrBlank() && LocalArtworkResolver.isUsableCachedArtworkFile(currentArt)) {
                continue
            }

            // Tier 1: Check if user custom artwork file exists on disk for this episodeId
            var resolvedPath: String? = artworkResolver.findUserCustomArtworkFile(track.id)?.absolutePath

            // Tier 2–5: Re-extract from audio URI (TagLib + Direct Container Parser + MediaMetadataRetriever + MediaStore + Folder cover)
            if (resolvedPath == null) {
                val srcUriStr = track.linkedAudioUri?.takeIf { it.isNotBlank() } ?: track.sourceUri
                if (!srcUriStr.isNullOrBlank()) {
                    val uri = runCatching { Uri.parse(srcUriStr) }.getOrNull()
                    if (uri != null) {
                        resolvedPath = artworkResolver.resolveAndCacheArtwork(
                            audioUri = uri,
                            folderCoverMemo = folderCoverMemo,
                        )
                    }
                }
            }

            // Tier 6: Sibling track artwork from the same album (only if album is not generic "Local Audio")
            if (resolvedPath == null &&
                !track.podcastTitle.equals("Local Audio", ignoreCase = true) &&
                !track.podcastTitle.equals("Unknown Album", ignoreCase = true)
            ) {
                resolvedPath = albumKnownArtwork[track.podcastId]
            }

            var usedOnline = false
            // Tier 7: Optional authorized online artwork search when artist and album/title are known
            if (resolvedPath == null && canUseNetwork && onlineLookupsPerformed < MaxOnlineLookupsPerPass) {
                val hasValidArtist = track.hostName.isNotBlank() &&
                    !track.hostName.equals("Unknown Artist", ignoreCase = true) &&
                    !track.hostName.equals("Local Artist", ignoreCase = true)
                if (hasValidArtist) {
                    onlineLookupsPerformed++
                    val candidates = searchAuthorizedOnlineArtwork(
                        artist = track.hostName,
                        album = track.podcastTitle,
                        title = track.title,
                    )
                    val highConfidence = candidates.firstOrNull { it.confidenceScore >= MinAutoAssignConfidence }
                    if (highConfidence != null) {
                        resolvedPath = downloadAndCacheCandidate(highConfidence)
                        if (resolvedPath != null) {
                            usedOnline = true
                        }
                    }
                    // Respectful rate limit between online metadata queries
                    delay(350L)
                }
            }

            if (resolvedPath != null) {
                if (!track.podcastTitle.equals("Local Audio", ignoreCase = true)) {
                    albumKnownArtwork.putIfAbsent(track.podcastId, resolvedPath)
                }
                persistRepairedTrackArtwork(track, resolvedPath)
                if (usedOnline) repairedOnline++ else repairedLocal++
            } else {
                remainingMissing++
            }
            onProgress?.invoke(repairedLocal + repairedOnline, inspected)
        }

        ArtworkRepairReport(
            inspectedCount = inspected,
            repairedLocalCount = repairedLocal,
            repairedOnlineCount = repairedOnline,
            skippedCustomCount = skippedCustom,
            remainingMissingCount = remainingMissing,
        )
    }

    /**
     * Searches authorized public metadata endpoints (iTunes Search API & MusicBrainz / Cover Art Archive)
     * for candidate album covers matching artist, album, and title.
     */
    suspend fun searchAuthorizedOnlineArtwork(
        artist: String,
        album: String,
        title: String,
    ): List<OnlineArtworkCandidate> = withContext(Dispatchers.IO) {
        val cleanArtist = artist.trim()
        val cleanAlbum = album.trim().takeUnless {
            it.equals("Local Audio", ignoreCase = true) || it.equals("Unknown Album", ignoreCase = true)
        }.orEmpty()
        val cleanTitle = title.trim()
        if (cleanArtist.isBlank() && cleanTitle.isBlank()) return@withContext emptyList()

        val results = ArrayList<OnlineArtworkCandidate>(6)
        results += queryItunesArtworkCandidates(cleanArtist, cleanAlbum, cleanTitle)
        if (results.none { it.confidenceScore >= MinAutoAssignConfidence }) {
            results += queryMusicBrainzCoverArtCandidates(cleanArtist, cleanAlbum, cleanTitle)
        }
        results
            .distinctBy { it.imageUrl }
            .sortedByDescending { it.confidenceScore }
    }

    suspend fun applyUserSelectedCustomArtwork(
        episodeId: String,
        rawImageBytes: ByteArray,
    ): String? = withContext(Dispatchers.IO) {
        val customPath = artworkResolver.saveUserCustomArtwork(episodeId, rawImageBytes) ?: return@withContext null
        val ep = dao.getEpisodeById(episodeId) ?: return@withContext customPath
        persistRepairedTrackArtwork(ep, customPath)
        customPath
    }

    suspend fun downloadAndCacheCandidate(candidate: OnlineArtworkCandidate): String? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(candidate.imageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", UserAgentHeader)
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val bytes = conn.inputStream.use { it.readBytes() }
                artworkResolver.validateAndCacheImageBytes(bytes)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private suspend fun persistRepairedTrackArtwork(track: EpisodeEntity, newArtworkPath: String) {
        val oldArtwork = track.artworkAsset
        dao.upsertEpisode(track.copy(artworkAsset = newArtworkPath))
        val podcast = dao.getPodcastById(track.podcastId)
        if (podcast != null && !LocalArtworkResolver.isUsableCachedArtworkFile(podcast.artworkAsset)) {
            dao.insertPodcasts(listOf(podcast.copy(artworkAsset = newArtworkPath)))
        }
        com.podcasty.app.ui.components.invalidateArtworkCache(oldArtwork)
        com.podcasty.app.ui.components.invalidateArtworkCache(newArtworkPath)
    }

    private fun queryItunesArtworkCandidates(
        artist: String,
        album: String,
        title: String,
    ): List<OnlineArtworkCandidate> = runCatching {
        val queryTerm = listOf(artist, album.ifBlank { title }).filter { it.isNotBlank() }.joinToString(" ")
        val encoded = URLEncoder.encode(queryTerm, "UTF-8")
        val entity = if (album.isNotBlank()) "album" else "song"
        val url = URL("https://itunes.apple.com/search?term=$encoded&media=music&entity=$entity&limit=5")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 6_000
            setRequestProperty("User-Agent", UserAgentHeader)
        }
        val body = try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val root = JSONObject(body)
        val arr = root.optJSONArray("results") ?: return@runCatching emptyList()
        val out = ArrayList<OnlineArtworkCandidate>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val itemArtist = item.optString("artistName")
            val itemAlbum = item.optString("collectionName")
            val itemTrack = item.optString("trackName", itemAlbum)
            val art100 = item.optString("artworkUrl100")
            if (art100.isBlank()) continue
            val hiResUrl = art100.replace("100x100bb", "600x600bb")
            val score = computeMetadataMatchConfidence(
                targetArtist = artist,
                targetAlbum = album,
                targetTitle = title,
                candidateArtist = itemArtist,
                candidateAlbum = itemAlbum,
                candidateTitle = itemTrack,
            )
            if (score >= 0.45f) {
                out += OnlineArtworkCandidate(
                    source = "iTunes",
                    title = itemTrack,
                    artist = itemArtist,
                    album = itemAlbum,
                    imageUrl = hiResUrl,
                    confidenceScore = score,
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    private fun queryMusicBrainzCoverArtCandidates(
        artist: String,
        album: String,
        title: String,
    ): List<OnlineArtworkCandidate> = runCatching {
        val targetRelease = album.ifBlank { title }
        if (artist.isBlank() || targetRelease.isBlank()) return@runCatching emptyList()
        val lucene = "artist:\"${artist.replace("\"", "")}\" AND release:\"${targetRelease.replace("\"", "")}\""
        val encoded = URLEncoder.encode(lucene, "UTF-8")
        val url = URL("https://musicbrainz.org/ws/2/release/?query=$encoded&fmt=json&limit=3")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 6_000
            setRequestProperty("User-Agent", UserAgentHeader)
        }
        val body = try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val root = JSONObject(body)
        val releases = root.optJSONArray("releases") ?: return@runCatching emptyList()
        val out = ArrayList<OnlineArtworkCandidate>(releases.length())
        for (i in 0 until releases.length()) {
            val rel = releases.optJSONObject(i) ?: continue
            val mbid = rel.optString("id")
            val relTitle = rel.optString("title")
            val creditArr = rel.optJSONArray("artist-credit")
            val relArtist = creditArr?.optJSONObject(0)?.optString("name").orEmpty()
            if (mbid.isBlank()) continue
            val score = computeMetadataMatchConfidence(
                targetArtist = artist,
                targetAlbum = album,
                targetTitle = title,
                candidateArtist = relArtist,
                candidateAlbum = relTitle,
                candidateTitle = relTitle,
            )
            if (score >= 0.45f) {
                out += OnlineArtworkCandidate(
                    source = "Cover Art Archive",
                    title = relTitle,
                    artist = relArtist,
                    album = relTitle,
                    imageUrl = "https://coverartarchive.org/release/$mbid/front-500",
                    confidenceScore = score,
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    private fun isNetworkAllowed(preferWifiOnly: Boolean): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
        val active = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@runCatching false
        if (preferWifiOnly) {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED).not()
        } else {
            true
        }
    }.getOrDefault(false)

    companion object {
        private const val UserAgentHeader = "Podcasty/1.1 (https://github.com/imleorathu/Podcasty)"
        private const val MaxOnlineLookupsPerPass = 25
        const val MinAutoAssignConfidence = 0.78f

        internal fun computeMetadataMatchConfidence(
            targetArtist: String,
            targetAlbum: String,
            targetTitle: String,
            candidateArtist: String,
            candidateAlbum: String,
            candidateTitle: String,
        ): Float {
            val normTargetArtist = UnicodeSortUtil.normalizeKey(targetArtist)
            val normCandArtist = UnicodeSortUtil.normalizeKey(candidateArtist)
            if (normTargetArtist.isEmpty() || normCandArtist.isEmpty()) return 0f

            val artistScore = tokenSimilarity(normTargetArtist, normCandArtist)
            if (artistScore < 0.55f) return 0f // Never assign unrelated artist artwork

            val normTargetAlbum = UnicodeSortUtil.normalizeKey(targetAlbum)
            val normCandAlbum = UnicodeSortUtil.normalizeKey(candidateAlbum)
            val normTargetTitle = UnicodeSortUtil.normalizeKey(targetTitle)
            val normCandTitle = UnicodeSortUtil.normalizeKey(candidateTitle)

            val albumScore = if (normTargetAlbum.isNotEmpty() && normCandAlbum.isNotEmpty()) {
                tokenSimilarity(normTargetAlbum, normCandAlbum)
            } else {
                0f
            }
            val titleScore = if (normTargetTitle.isNotEmpty() && normCandTitle.isNotEmpty()) {
                tokenSimilarity(normTargetTitle, normCandTitle)
            } else {
                0f
            }
            val workScore = maxOf(albumScore, titleScore)
            return (artistScore * 0.55f + workScore * 0.45f).coerceIn(0f, 1f)
        }

        private fun tokenSimilarity(a: String, b: String): Float {
            if (a == b) return 1f
            if (a.contains(b) || b.contains(a)) return 0.88f
            val tokensA = a.split(Regex("\\s+")).filter { it.length >= 2 }.toSet()
            val tokensB = b.split(Regex("\\s+")).filter { it.length >= 2 }.toSet()
            if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
            val overlap = tokensA.intersect(tokensB).size.toFloat()
            return (overlap / maxOf(tokensA.size, tokensB.size).toFloat()).coerceIn(0f, 1f)
        }
    }
}
