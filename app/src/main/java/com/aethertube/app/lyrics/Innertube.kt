package com.aethertube.app.lyrics

import com.aethertube.app.Account
import com.aethertube.app.InnerTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * AetherTube seam for the BitChord lyrics stack: the small slice of the
 * youtubei (Innertube) client its lyrics sources need — YouTube Music's
 * watch-next page, the music browse endpoints and the caption transcript.
 */
object Innertube {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val MUSIC_BASE = "https://music.youtube.com/youtubei/v1/"
    private const val MUSIC_ORIGIN = "https://music.youtube.com"
    private const val ANDROID_MUSIC_CLIENT_ID = "21"
    private const val ANDROID_MUSIC_VERSION = "7.21.50"

    private val mobileClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /** YouTube Music's watch-next answer, asked under the app's own music session. */
    suspend fun next(videoId: String): JsonObject = postAppMusic("next") { put("videoId", videoId) }

    suspend fun browse(browseId: String, params: String? = null, language: String? = null): JsonObject =
        postAppMusic("browse") {
            put("browseId", browseId)
            params?.let { put("params", it) }
        }

    /**
     * The same page asked as the Android Music client — the one YouTube Music
     * hands its timed lyrics to. Anonymous on purpose, as in BitChord.
     */
    suspend fun browseMobile(browseId: String, params: String? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val body = JSONObject().apply {
                put("browseId", browseId)
                params?.let { put("params", it) }
                put("context", mobileContext())
            }
            val request = Request.Builder()
                .url("$MUSIC_BASE/browse?prettyPrint=false")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .header("User-Agent", "com.google.android.apps.youtube.music/$ANDROID_MUSIC_VERSION (Linux; U; Android 13) gzip")
                .header("X-YouTube-Client-Name", ANDROID_MUSIC_CLIENT_ID)
                .header("X-YouTube-Client-Version", ANDROID_MUSIC_VERSION)
                .header("Origin", MUSIC_ORIGIN)
                .header("Referer", "$MUSIC_ORIGIN/")
                .build()
            val text = mobileClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw java.io.IOException("YouTube Music returned ${response.code}")
                response.body?.string().orEmpty()
            }
            json.parseToJsonElement(text).jsonObject
        }

    /** Timed caption transcript used as a last-resort lyrics source. */
    suspend fun transcript(videoId: String): JsonObject = postAppMusic("get_transcript") {
        val bytes = byteArrayOf(10, videoId.toByteArray().size.toByte()) + videoId.toByteArray()
        put("params", Base64.getEncoder().encodeToString(bytes))
    }

    private fun mobileContext(): JSONObject = JSONObject().apply {
        put(
            "client",
            JSONObject()
                .put("clientName", "ANDROID_MUSIC")
                .put("clientVersion", ANDROID_MUSIC_VERSION)
                .put("androidSdkVersion", 33)
                .put("osName", "Android")
                .put("osVersion", "13"),
        )
    }

    /** Runs an endpoint through the app's own music session, converting to kotlinx JSON. */
    private suspend fun postAppMusic(endpoint: String, body: JSONObject.() -> Unit): JsonObject =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().apply(body)
            val response = InnerTube.postMusic(endpoint, payload)
            json.parseToJsonElement(response.toString()).jsonObject
        }
}
