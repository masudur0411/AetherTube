package com.aethertube.app

import android.util.Log
import com.aethertube.app.potoken.PoTokenGenerator
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult

class AetherPoTokenProvider(private val generator: PoTokenGenerator) : PoTokenProvider {
    companion object {
        private const val TAG = "AetherPoTokenProvider"
        /**
         * When set, the provider serves cached tokens only and refuses to run a
         * fresh BotGuard generation. StreamCache flips this on for its fallback
         * extraction attempt after the first attempt has already burned its
         * short window, so playback never queues behind a second slow run.
         */
        @Volatile
        @JvmStatic
        var cachedOnly = false

        /** A session token is reused for this long before a fresh one is minted. */
        private const val TTL_MS = 25 * 60_000L
    }

    private val lock = Any()
    private var cachedSession: String? = null
    private var cachedResult: PoTokenResult? = null
    private var cachedAt = 0L

    private fun resolvePoToken(videoId: String?): PoTokenResult? {
        videoId ?: return null
        return try {
            val sessionId = Account.visitorData() ?: ("guest_" + System.currentTimeMillis())
            synchronized(lock) {
                val hit = cachedResult
                if (hit != null && cachedSession == sessionId && System.currentTimeMillis() - cachedAt < TTL_MS) {
                    Log.d(TAG, "PoToken cache hit for $videoId")
                    return hit
                }
            }
            if (cachedOnly) {
                Log.d(TAG, "PoToken cache miss in cachedOnly mode; proceeding without a token")
                return null
            }
            val res = generator.getWebClientPoToken(videoId, sessionId) ?: return null
            val result = PoTokenResult(
                sessionId,
                res.playerRequestPoToken,
                res.streamingDataPoToken
            )
            synchronized(lock) {
                cachedSession = sessionId
                cachedResult = result
                cachedAt = System.currentTimeMillis()
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Failed to generate PoToken for $videoId: ${e.message}")
            null
        }
    }

    override fun getWebClientPoToken(videoId: String?): PoTokenResult? = resolvePoToken(videoId)

    override fun getWebEmbedClientPoToken(videoId: String?): PoTokenResult? = resolvePoToken(videoId)

    override fun getAndroidClientPoToken(videoId: String?): PoTokenResult? = resolvePoToken(videoId)

    override fun getIosClientPoToken(videoId: String?): PoTokenResult? = resolvePoToken(videoId)
}
