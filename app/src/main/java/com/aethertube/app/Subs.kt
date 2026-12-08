package com.aethertube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ONE shared subscription state, the same pattern as MyList. The player
 * pill, the channel bar/pill and the Subscriptions feed all read and write
 * it, so subscribing or unsubscribing on any surface updates every other
 * surface at once — no disagreement, no app restart.
 */
object Subs {
    var states by mutableStateOf<Map<String, Boolean>>(emptyMap())
        private set

    /** Set when a subscribe/unsubscribe happens anywhere; the Subscriptions feed reloads. */
    var feedDirty by mutableStateOf(false)
        private set

    fun known(channelId: String?): Boolean? = channelId?.let { states[it] }

    /** A surface's own read seeds the shared state so every surface starts from it. */
    fun seed(channelId: String?, subscribed: Boolean?) {
        if (channelId == null || subscribed == null) return
        if (states[channelId] == subscribed) return
        states = states + (channelId to subscribed)
    }

    /** Marks the Subscriptions feed stale after a change anywhere. */
    fun markFeedDirty() {
        feedDirty = true
    }

    /** The feed has picked the change up. */
    fun feedSeen() {
        feedDirty = false
    }

    /**
     * The one write path: optimistic flip, revert on failure, every surface
     * follows. Returns the new state, or null when the server refused.
     */
    suspend fun toggle(channelId: String): Boolean? {
        if (!Account.signedIn) return null
        val before = states[channelId] ?: false
        val after = !before
        states = states + (channelId to after)
        feedDirty = true
        val ok = withContext(Dispatchers.IO) {
            runCatching { InnerTube.setSubscribed(channelId, after) }.isSuccess
        }
        if (!ok) {
            states = states + (channelId to before)
            feedDirty = true
            return null
        }
        // The notification permission is asked in context, on the first
        // subscribe, never at first launch.
        Notifs.onSubscribed()
        return after
    }

    /** Reads the channel's state once for surfaces that parsed nothing. */
    suspend fun ensure(channelId: String): Boolean? {
        known(channelId)?.let { return it }
        val got = withContext(Dispatchers.IO) {
            runCatching { InnerTube.channelSubscribed(channelId) }.getOrNull()
        } ?: return null
        seed(channelId, got)
        return got
    }

    fun reset() {
        states = emptyMap()
        feedDirty = false
    }
}
