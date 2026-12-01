package com.xeylabs.vmusic.data.player

import com.xeylabs.vmusic.data.model.Track
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * SimilarTracksEngine ranks a YouTube Music Automix Radio (or trending fallback)
 * candidate list by how similar each candidate is to the track that is playing
 * now. Scoring is fully on-device and deterministic: the same seed, candidates
 * and context always produce the same order.
 *
 * Scoring weights (applied in score(), summed into one integer):
 *   Artist: exact artist match (normalized, case and whitespace insensitive)
 *           +50; otherwise +15 per shared artist token, capped at +30.
 *   Title:  +8 per shared content word between seed and candidate titles,
 *           capped at +24. Content words are lowercase alphanumeric tokens
 *           with noise tokens dropped (official, video, audio, lyric, lyrics,
 *           remix, cover, live, version, feat, ft, hd, 4k, full, album,
 *           single, music, song).
 *   Duration: candidate within 20 percent of the seed duration +10, else
 *           within 30 seconds +5. Only when both durations are above zero.
 *   Favorites and recents: candidate is a favorite +20; candidate id appears
 *           in the recent list +10.
 *   Server order: +max(0, 10 - radioPosition), so YouTube's own Automix
 *           order still counts a little and breaks ties toward the server.
 *   Penalties: candidate id in the most recent 20 recent ids -40, to avoid
 *           immediate repeats; candidate artist equal to the artist of the
 *           track that will play right before it (context.queueArtist) -15,
 *           to avoid same-artist runs.
 *
 * rank() performs a stable sort by score descending, so equal scores keep
 * the original server order. Dedup (same id, same normalized title) is NOT
 * done here; the call sites keep their existing dedup filters and only the
 * resulting order changes.
 */
object SimilarTracksEngine {

    data class SimilarContext(
        val favoriteIds: Set<String> = emptySet(),
        val recentIds: List<String> = emptyList(),
        val queueArtist: String? = null
    )

    private val NOISE_TOKENS = setOf(
        "official", "video", "audio", "lyric", "lyrics", "remix", "cover",
        "live", "version", "feat", "ft", "hd", "4k", "full", "album",
        "single", "music", "song"
    )

    private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")

    private fun normalizeArtist(value: String): String {
        return value.trim().lowercase()
    }

    private fun artistTokens(value: String): Set<String> {
        return value.lowercase()
            .split(TOKEN_SPLIT_REGEX)
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun titleContentTokens(title: String): Set<String> {
        return title.lowercase()
            .split(TOKEN_SPLIT_REGEX)
            .filter { it.isNotBlank() && it !in NOISE_TOKENS }
            .toSet()
    }

    fun score(seed: Track, candidate: Track, radioPosition: Int, context: SimilarContext): Int {
        var total = 0

        val seedArtist = normalizeArtist(seed.artist)
        val candidateArtist = normalizeArtist(candidate.artist)
        if (seedArtist.isNotEmpty() && seedArtist == candidateArtist) {
            total += 50
        } else {
            val sharedArtistTokens = artistTokens(seed.artist).intersect(artistTokens(candidate.artist)).size
            total += min(sharedArtistTokens * 15, 30)
        }

        val sharedTitleTokens = titleContentTokens(seed.title).intersect(titleContentTokens(candidate.title)).size
        total += min(sharedTitleTokens * 8, 24)

        if (seed.durationSeconds > 0 && candidate.durationSeconds > 0) {
            val diff = abs(seed.durationSeconds - candidate.durationSeconds)
            val twentyPercent = seed.durationSeconds * 20L / 100L
            if (diff <= twentyPercent) {
                total += 10
            } else if (diff <= 30L) {
                total += 5
            }
        }

        if (candidate.id in context.favoriteIds) {
            total += 20
        }
        if (candidate.id in context.recentIds) {
            total += 10
        }

        total += max(0, 10 - radioPosition)

        if (candidate.id in context.recentIds.take(20)) {
            total -= 40
        }
        val queueArtist = context.queueArtist?.let { normalizeArtist(it) }.orEmpty()
        if (queueArtist.isNotEmpty() && candidateArtist.isNotEmpty() && candidateArtist == queueArtist) {
            total -= 15
        }

        return total
    }

    fun rank(seed: Track, candidates: List<Track>, context: SimilarContext): List<Track> {
        if (candidates.size <= 1) return candidates
        return candidates.mapIndexed { index, track -> IndexedValue(index, track) }
            .sortedWith(compareByDescending<IndexedValue<Track>> { score(seed, it.value, it.index, context) })
            .map { it.value }
    }

    fun pickNext(seed: Track, candidates: List<Track>, context: SimilarContext): Track? {
        return rank(seed, candidates, context).firstOrNull()
    }
}
