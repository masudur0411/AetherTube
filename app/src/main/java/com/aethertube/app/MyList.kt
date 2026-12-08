package com.aethertube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Single source of truth for the signed-in account's Watch Later list
 * ("My List"). The Home hero button, the Library section and the My List
 * screen all read this state, so saving or removing a video updates every
 * surface at once, with no app restart.
 */
object MyList {
    var videos by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var next by mutableStateOf<String?>(null)
        private set
    var ids by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Loads the list once per sign-in; safe to call from anywhere. */
    suspend fun ensureLoaded() {
        if (!Account.signedIn || loaded || loading) return
        loading = true
        runCatching {
            val page = InnerTube.watchLater(null)
            videos = page.videos.distinctBy { it.id }
            ids = videos.map { it.id }.toSet()
            next = page.next
            loaded = true
        }
        loading = false
    }

    /** Re-reads the list from the server (pull to refresh, sign-in). */
    suspend fun refresh() {
        loaded = false
        next = null
        ensureLoaded()
    }

    /** Next page of the list, in the server's order. No-op when there is none. */
    suspend fun loadMore() {
        val token = next ?: return
        if (loadingMore) return
        loadingMore = true
        runCatching {
            val page = InnerTube.watchLater(token)
            videos = (videos + page.videos).distinctBy { it.id }
            ids = videos.map { it.id }.toSet()
            next = page.next
        }
        loadingMore = false
    }

    /** The Home hero saved this video: it appears at the top at once. */
    fun markAdded(video: VideoItem) {
        videos = listOf(video) + videos.filterNot { it.id == video.id }
        ids = videos.map { it.id }.toSet()
        loaded = true
    }

    /** Dropped from the menu or the hero: it leaves every surface at once. */
    fun markRemoved(videoId: String) {
        videos = videos.filterNot { it.id == videoId }
        ids = ids - videoId
    }

    /** Removes on the server, then drops it everywhere immediately. */
    suspend fun remove(videoId: String) {
        markRemoved(videoId)
        withContext(Dispatchers.IO) { runCatching { InnerTube.setInWatchLater(videoId, false) } }
    }

    fun reset() {
        videos = emptyList()
        ids = emptySet()
        next = null
        loaded = false
        loading = false
        loadingMore = false
    }
}
