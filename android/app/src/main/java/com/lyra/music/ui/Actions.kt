package com.lyra.music.ui

import com.lyra.music.AppContainer
import com.lyra.music.SessionState
import com.lyra.music.core.LyraApi
import com.lyra.music.core.Track

/** The signed-in API client, or null when logged out. */
val AppContainer.api: LyraApi?
    get() = (session.value as? SessionState.LoggedIn)?.api

/** Plays [tracks] on the shared player; [shuffle] enables ExoPlayer's shuffle order. */
fun AppContainer.playTracks(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
    if (tracks.isEmpty()) return
    val player = currentPlayer ?: return
    player.playQueue(tracks, startIndex.coerceIn(0, tracks.lastIndex), shuffle)
}

/** Fetches every track in the given order (pages of 500) for play-all / shuffle-all. */
suspend fun LyraApi.fetchAllTracks(sort: String = ""): List<Track> {
    val out = ArrayList<Track>()
    var offset = 0
    while (true) {
        val page = tracks(sort = sort, limit = 500, offset = offset)
        out.addAll(page.tracks)
        offset += page.tracks.size
        if (page.tracks.isEmpty() || offset >= page.total) break
    }
    return out
}
