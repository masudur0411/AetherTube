package com.aethertube.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.util.concurrent.TimeUnit

/**
 * Subscription notifications. ONE system: a per-channel bell level, a
 * background check a few times a day (Wi-Fi/battery friendly) for new
 * uploads from subscribed channels, posted as Android notifications with
 * the video thumbnail; tapping one opens the video. Local (signed-out)
 * subscriptions are included when the account list is unavailable.
 */
object Notifs {
    const val NONE = 0
    const val SILENT = 1
    const val PERSONALISED = 2
    const val ALL = 3

    /** New subscriptions default to Silent: no sound, no vibration. */
    const val DEFAULT = SILENT

    private const val PREFS = "notif_prefs"
    private const val CH_UPLOADS = "aethertube_uploads"
    private const val CH_UPLOADS_SILENT = "aethertube_uploads_silent"
    private const val WORK_CHECK = "aethertube_upload_check"

    private val prefs by lazy {
        AetherTubeApplication.appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** Settings → Notifications: the master switch. */
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) {
            prefs.edit().putBoolean("enabled", v).apply()
        }

    fun level(channelId: String): Int = prefs.getInt("lvl_$channelId", DEFAULT)

    fun setLevel(channelId: String, level: Int) {
        prefs.edit().putInt("lvl_$channelId", level).apply()
    }

    /** MainActivity registers itself; the permission ask needs an Activity. */
    var activity: android.app.Activity? = null

    /** Asked once, in context (first subscribe), never at first launch. */
    fun onSubscribed() {
        val act = activity ?: return
        if (Build.VERSION.SDK_INT < 33) return
        if (act.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        if (prefs.getBoolean("perm_asked", false)) return
        prefs.edit().putBoolean("perm_asked", true).apply()
        runCatching {
            act.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 42001)
        }
    }

    /** Creates the notification channels and arms the background check. */
    fun init(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.createNotificationChannel(
                NotificationChannel(CH_UPLOADS, "New uploads", NotificationManager.IMPORTANCE_DEFAULT)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_UPLOADS_SILENT, "New uploads (silent)", NotificationManager.IMPORTANCE_LOW)
            )
        }
        schedule(context)
    }

    /** A few times a day, unmetered networks only, battery friendly. */
    fun schedule(context: Context) {
        runCatching {
            val req = PeriodicWorkRequestBuilder<UploadCheckWorker>(4, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_CHECK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }

    /** Manual check (Settings → Notifications → Check now). */
    fun checkNow(context: Context) {
        runCatching {
            val req = OneTimeWorkRequestBuilder<UploadCheckWorker>().build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("$WORK_CHECK-now", ExistingWorkPolicy.REPLACE, req)
        }
    }

    internal suspend fun check(context: Context) = withContext(Dispatchers.IO) {
        val channels: List<ChannelRef> = if (Account.signedIn) {
            runCatching { InnerTube.channels() }.getOrNull() ?: emptyList()
        } else {
            LocalSubscriptions.channels
        }
        var posted = 0
        for (ch in channels.take(60)) {
            val lvl = level(ch.id)
            if (lvl == NONE) continue
            val entries = runCatching { fetchRss(ch.id) }.getOrNull().orEmpty()
            val newest = entries.firstOrNull() ?: continue
            val seenId = prefs.getString("seen_${ch.id}", null)
            if (seenId == null) {
                // First sight is the baseline: seed it, no notification burst.
                prefs.edit().putString("seen_${ch.id}", newest.videoId).apply()
                continue
            }
            if (newest.videoId == seenId) continue
            // The new ones, oldest first so the stack tops out with the newest.
            for (e in entries.takeWhile { it.videoId != seenId }.take(3).reversed()) {
                if (posted >= 10) break
                notify(context, ch, e, lvl)
                posted++
            }
            prefs.edit().putString("seen_${ch.id}", newest.videoId).apply()
        }
    }

    private data class RssEntry(val videoId: String, val title: String, val thumb: String?)

    /** The channel's latest uploads, newest first, from YouTube's public RSS feed. */
    private fun fetchRss(channelId: String): List<RssEntry> {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("https://www.youtube.com/feeds/videos.xml?channel_id=$channelId")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            val doc = Jsoup.parse(body, "", Parser.xmlParser())
            return doc.select("entry").mapNotNull { e ->
                val vid = e.getElementsByTag("yt:videoId").firstOrNull()?.text()
                    ?: return@mapNotNull null
                val title = e.getElementsByTag("title").firstOrNull()?.text().orEmpty()
                val thumb = e.getElementsByTag("media:thumbnail").firstOrNull()?.attr("url")
                RssEntry(vid, title, thumb)
            }
        }
    }

    private suspend fun loadBitmap(url: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val raw = BitmapFactory.decodeStream(resp.body?.byteStream()) ?: return@runCatching null
                if (raw.width <= 512) raw
                else Bitmap.createScaledBitmap(raw, 512, raw.height * 512 / raw.width, true)
            }
        }.getOrNull()
    }

    private suspend fun notify(context: Context, ch: ChannelRef, e: RssEntry, level: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.areNotificationsEnabled()) return
        val bitmap = e.thumb?.let { loadBitmap(it) }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://www.youtube.com/watch?v=${e.videoId}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pi = PendingIntent.getActivity(
            context, e.videoId.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(
            context,
            if (level == SILENT) CH_UPLOADS_SILENT else CH_UPLOADS,
        )
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(ch.name)
            .setContentText(e.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(e.title))
            .setContentIntent(pi)
            .setAutoCancel(true)
        bitmap?.let { builder.setLargeIcon(it) }
        runCatching { nm.notify(e.videoId.hashCode() and 0x7FFFFFFF, builder.build()) }
    }
}

class UploadCheckWorker(private val appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!Notifs.enabled) return Result.success()
        runCatching { Notifs.check(appContext) }
        return Result.success()
    }
}
