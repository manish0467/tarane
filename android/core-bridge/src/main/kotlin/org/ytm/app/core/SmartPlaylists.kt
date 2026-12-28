package org.ytm.app.core

import uniffi.ytm_ffi.Track

/** Dynamic local playlists computed on-device from listening history and offline storage. */
enum class SmartPlaylistKind(
    val id: String,
    val title: String,
    val subtitle: String,
    val hue: Float,
) {
    MOST_PLAYED("most-played", "Most Played", "Your top tracks on repeat", 340f),
    FORGOTTEN_FAVORITES("forgotten-favorites", "Forgotten Favorites", "Loved before, not heard lately", 275f),
    RECENTLY_ADDED("recently-added", "Recently Added", "Newest tracks in your rotation", 200f),
    OFFLINE_READY("offline-ready", "Offline Ready", "Downloaded & cached for zero signal", 145f);

    companion object {
        fun fromId(id: String): SmartPlaylistKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Computes the ordered track list for [kind] from on-device [plays] and [offlineTracks].
 */
fun buildSmartPlaylist(
    kind: SmartPlaylistKind,
    plays: List<PlayRow>,
    offlineTracks: List<Track>,
    nowMs: Long = System.currentTimeMillis(),
    limit: Int = 50,
): List<Track> = when (kind) {
    SmartPlaylistKind.OFFLINE_READY -> offlineTracks.distinctBy { it.id }.take(limit)
    SmartPlaylistKind.MOST_PLAYED -> {
        plays
            .groupBy { it.videoId }
            .values
            .sortedWith(
                compareByDescending<List<PlayRow>> { it.size }
                    .thenByDescending { group -> group.sumOf { it.listenedMs } }
                    .thenByDescending { group -> group.maxOf { it.playedAt } },
            )
            .take(limit)
            .map { group -> group.maxBy { it.playedAt }.track() }
    }
    SmartPlaylistKind.FORGOTTEN_FAVORITES -> {
        val cutoff = nowMs - 7L * 24L * 60L * 60L * 1000L
        val grouped = plays.groupBy { it.videoId }.values.filter { it.size >= 2 }
        val stale = grouped.filter { group -> group.maxOf { it.playedAt } < cutoff }
        val pool = if (stale.isNotEmpty()) stale else grouped
        pool
            .sortedWith(
                compareByDescending<List<PlayRow>> { it.size }
                    .thenBy { group -> group.maxOf { it.playedAt } },
            )
            .take(limit)
            .map { group -> group.maxBy { it.playedAt }.track() }
    }
    SmartPlaylistKind.RECENTLY_ADDED -> {
        plays
            .groupBy { it.videoId }
            .values
            .sortedByDescending { group -> group.minOf { it.playedAt } }
            .take(limit)
            .map { group -> group.maxBy { it.playedAt }.track() }
    }
}
