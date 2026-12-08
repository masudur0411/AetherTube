package com.aethertube.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.io.File

/**
 * Launch-crash capture. v0.0.12 could crash at first frame on some devices;
 * when an app dies that early there is no UI left to report it with, so the
 * uncaught handler writes the full trace to app-private storage and posts a
 * notification whose Share button sends the report from a fresh process.
 * Deliberately tiny and self-guarding: this must never be able to crash.
 */
object CrashReport {
    const val NOTIF_ID = 7712
    private const val CHANNEL = "aethertube_crash"
    const val ACTION_SHARE = "com.aethertube.app.crash.SHARE"
    const val ACTION_DISMISS = "com.aethertube.app.crash.DISMISS"

    fun file(context: Context) = File(context.filesDir, "crash-last.txt")

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { record(context, thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun record(context: Context, thread: Thread, throwable: Throwable) {
        val text = buildString {
            append("AetherTube ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
            append("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
            append("thread: ${thread.name}\n\n")
            append(Log.getStackTraceString(throwable))
            var cause: Throwable? = throwable.cause
            while (cause != null) {
                append("\nCaused by:\n")
                append(Log.getStackTraceString(cause))
                cause = cause.cause
            }
        }
        file(context).writeText(text.take(60000))
        postNotification(
            context,
            "AetherTube crashed",
            "Tap Share to send the error report so it can be fixed",
        )
    }

    /** Also used after the fact: MainActivity can re-offer a saved report. */
    fun postNotification(context: Context, title: String, text: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Crash reports", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val share = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, CrashShareReceiver::class.java).setAction(ACTION_SHARE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val dismiss = PendingIntent.getBroadcast(
            context, 1,
            Intent(context, CrashShareReceiver::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
            .addAction(0, "Share report", share)
            .addAction(0, "Dismiss", dismiss)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID, n)
    }
}

/** Runs in a fresh process, so the Share still works when every launch crashed. */
class CrashShareReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching {
            when (intent.action) {
                CrashReport.ACTION_SHARE -> {
                    val text = runCatching { CrashReport.file(context).readText() }.getOrNull()
                    if (text != null) {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "AetherTube crash report")
                            .putExtra(Intent.EXTRA_TEXT, text)
                        context.startActivity(
                            Intent.createChooser(send, "Share crash report")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                    cancel(context)
                }
                CrashReport.ACTION_DISMISS -> {
                    CrashReport.file(context).delete()
                    cancel(context)
                }
            }
        }
    }

    private fun cancel(context: Context) {
        runCatching {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(CrashReport.NOTIF_ID)
        }
    }
}
