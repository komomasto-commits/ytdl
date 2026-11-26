package com.me.ytdl

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlin.concurrent.thread

class DownloadService : Service() {

    companion object {
        const val CHANNEL = "dl"
        const val NOTIF_ID = 1
        const val DONE_ID = 2

        @Volatile var status = "idle"   // idle | running | done | error
        @Volatile var percent = 0
        @Volatile var text = ""
    }

    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        startForeground(
            NOTIF_ID,
            build("جاري التحضير...", 0, true, true),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )

        val url = intent?.getStringExtra("url")
        val kind = intent?.getStringExtra("kind") ?: "video"
        val q = intent?.getIntExtra("q", 0) ?: 0
        if (url == null || worker?.isAlive == true) {
            if (worker?.isAlive != true) stopSelf()
            return START_NOT_STICKY
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytdl:download").apply {
            acquire(3 * 60 * 60 * 1000L)
        }

        worker = thread { work(url, kind, q) }
        return START_NOT_STICKY
    }

    private fun work(url: String, kind: String, q: Int) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val tmp = File(getExternalFilesDir(null) ?: cacheDir, "tmp")
        try {
            // لو العملية اتفتحت من الصفر والمحرك لسه ما اتجهزش
            YoutubeDL.getInstance().init(application)
            FFmpeg.getInstance().init(application)

            tmp.deleteRecursively()
            tmp.mkdirs()

            val req = YoutubeDLRequest(url)
            req.addOption("--no-playlist")
            req.addOption("-o", tmp.absolutePath + "/%(title).150B.%(ext)s")
            if (kind == "audio") {
                req.addOption("-x")
                req.addOption("--audio-format", "mp3")
                req.addOption("--audio-quality", "${q}K")
            } else {
                req.addOption(
                    "-f",
                    "bestvideo[height<=$q][ext=mp4]+bestaudio[ext=m4a]/" +
                        "bestvideo[height<=$q]+bestaudio/best[height<=$q]/best"
                )
                req.addOption("--merge-output-format", "mp4")
            }

            var last = -1
            YoutubeDL.getInstance().execute(req, null) { progress, eta, _ ->
                val p = progress.toInt().coerceIn(0, 100)
                percent = p
                text = "$p%  •  باقي ${eta}ث"
                if (p != last) {
                    last = p
                    nm.notify(NOTIF_ID, build("جاري التحميل $p%", p, false, true))
                }
            }

            text = "جاري الحفظ..."
            nm.notify(NOTIF_ID, build("جاري الحفظ...", 100, true, true))

            val out = tmp.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.lastModified() }
                ?: throw Exception("مفيش ملف ناتج")
            val name = saveToDownloads(out)
            tmp.deleteRecursively()

            percent = 100
            text = "✅ اتحفظ في مجلد Download:\n$name"
            status = "done"
            stopForeground(STOP_FOREGROUND_REMOVE)
            nm.notify(DONE_ID, build("✅ تم التحميل", 100, false, false, name))
        } catch (e: Throwable) {
            text = "فشل التحميل:\n${e.message}"
            status = "error"
            stopForeground(STOP_FOREGROUND_REMOVE)
            nm.notify(DONE_ID, build("❌ فشل التحميل", 0, false, false, e.message ?: ""))
        } finally {
            try { wakeLock?.release() } catch (_: Throwable) {}
            stopSelf()
        }
    }

    private fun saveToDownloads(f: File): String {
        val mime = when (f.extension.lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            else -> "application/octet-stream"
        }
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw Exception("مقدرتش أنشئ الملف في Download")
        contentResolver.openOutputStream(uri)!!.use { out ->
            f.inputStream().use { it.copyTo(out) }
        }
        return f.name
    }

    private fun createChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "التحميل", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun build(
        title: String, p: Int, indeterminate: Boolean, ongoing: Boolean, body: String? = null
    ): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(
                if (ongoing) android.R.drawable.stat_sys_download
                else android.R.drawable.stat_sys_download_done
            )
            .setContentTitle(title)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setAutoCancel(!ongoing)
        if (body != null) b.setContentText(body)
        if (ongoing) b.setProgress(100, p, indeterminate)
        return b.build()
    }
}
