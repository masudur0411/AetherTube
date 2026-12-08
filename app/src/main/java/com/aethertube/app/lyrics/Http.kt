package com.aethertube.app.lyrics

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * AetherTube seam for the BitChord lyrics stack: the shared HTTP client the
 * lyric providers derive their short-deadline client from.
 */
object Http {
    val client: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
