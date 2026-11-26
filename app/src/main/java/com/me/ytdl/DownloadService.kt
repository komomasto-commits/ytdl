package com.me.ytdl

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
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
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class DownloadService : Service() {

    companion object {
        const val CHANNEL = "dl"
        const val SUMMARY_ID = 1
        const val EXTRA_ID = "job"
        private val slots = Semaphore(3)   // 3 تحميلات في نفس الوقت، والباقي بيستنى دوره

        fun start(ctx: Context, job: Job) {
            ctx.startForegroundService(
                Intent(ctx, DownloadService::class.java).putExtra(EXTRA_ID, job.id)
            )
        }
    }

    private val active = AtomicInteger(0)
    @Volatile private var lastStartId = 0
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var lastSummaryKey = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        createChannel()
        startForeground(
            SUMMARY_ID, summary(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )

        val job = Downloads.find(intent?.getIntExtra(EXTRA_ID, -1) ?: -1)
        if (job == null) {
            maybeStop()
            return START_NOT_STICKY
        }

        if (wakeLock == null) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "abdo:download").apply {
                acquire(4 * 60 * 60 * 1000L)
            }
        }

        active.incrementAndGet()
        val gen = ++job.gen
        thread {
            try {
                run(job, gen)
            } finally {
                updateSummary(force = true)
                if (active.decrementAndGet() == 0) {
                    try { wakeLock?.release() } catch (_: Throwable) {}
                    wakeLock = null
                    maybeStop()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun maybeStop() {
        val id = lastStartId
        if (active.get() == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(id)
        }
    }

    // ------------------------------------------------------------ تشغيل مهمة
    private fun run(job: Job, gen: Int) {
        slots.acquire()
        try {
            if (job.gen != gen) return                       // اتبدأت مهمة أحدث لنفس الملف
            if (job.cancelled) {
                Downloads.tmpDir(this, job).deleteRecursively()
                job.status = "cancelled"
                return
            }
            if (job.status == "paused") return               // اتوقفت وهي في الانتظار
            job.status = "running"
            job.pausedByUser = false
            job.text = "بدأ التحميل..."
            updateSummary(force = true)
            download(job)
        } finally {
            slots.release()
        }
    }

    private fun download(job: Job) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val tmp = Downloads.tmpDir(this, job)
        try {
            YoutubeDL.getInstance().init(application)
            FFmpeg.getInstance().init(application)
            tmp.mkdirs()

            val q = job.q
            val req = YoutubeDLRequest(job.url)
            req.addOption("--no-playlist")
            req.addOption("--continue")
            // أقصى سرعة
            req.addOption("--concurrent-fragments", "8")
            req.addOption("--http-chunk-size", "10M")
            // لو النت فصل: يحاول شوية وبعدين يقف ويحتفظ بالجزء اللي اتحمّل
            req.addOption("--socket-timeout", "15")
            req.addOption("--retries", "5")
            req.addOption("--fragment-retries", "5")
            req.addOption("--retry-sleep", "3")
            req.addOption("--retry-sleep", "fragment:3")
            req.addOption("-o", tmp.absolutePath + "/%(title).150B.%(ext)s")
            if (job.kind == "audio") {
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

            YoutubeDL.getInstance().execute(req, job.procId) { progress, eta, _ ->
                val p = progress.toInt().coerceIn(0, 100)
                job.percent = p
                job.text = "$p%  •  باقي ${eta}ث"
                updateSummary()
            }

            job.text = "جاري الحفظ..."
            val out = tmp.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.lastModified() }
                ?: throw Exception("مفيش ملف ناتج")
            val name = saveToDownloads(out)
            tmp.deleteRecursively()

            job.percent = 100
            job.text = "✅ اتحفظ في مجلد Download:\n$name"
            job.status = "done"
            nm.notify(1000 + job.id, build("✅ تم التحميل", 100, false, false, name))
        } catch (e: Throwable) {
            when {
                job.cancelled -> {
                    tmp.deleteRecursively()
                    job.status = "cancelled"
                    nm.cancel(1000 + job.id)
                }
                job.pausedByUser -> {
                    job.text = "⏸ متوقف مؤقتًا عند ${job.percent}%"
                    job.status = "paused"
                }
                tmp.listFiles()?.isNotEmpty() == true -> {
                    job.text = "⚠️ التحميل اتقطع عند ${job.percent}% (غالبًا النت فصل).\nلما النت يرجع اضغط استكمال."
                    job.status = "paused"
                    nm.notify(1000 + job.id, build("⚠️ اتقطع: ${job.title}", job.percent, false, false, "افتح التطبيق واضغط استكمال"))
                }
                else -> {
                    job.text = "فشل التحميل:\n${e.message}"
                    job.status = "error"
                    nm.notify(1000 + job.id, build("❌ فشل: ${job.title}", 0, false, false, e.message ?: ""))
                }
            }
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

    // ------------------------------------------------------------ الإشعارات
    private fun updateSummary(force: Boolean = false) {
        val act = Downloads.jobs.filter { it.status == "running" || it.status == "queued" }
        val running = act.filter { it.status == "running" }
        val avg = if (running.isEmpty()) 0 else running.sumOf { it.percent } / running.size
        val key = "${act.size}:$avg"
        if (!force && key == lastSummaryKey) return
        lastSummaryKey = key
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(SUMMARY_ID, summary())
    }

    private fun summary(): Notification {
        val act = Downloads.jobs.filter { it.status == "running" || it.status == "queued" }
        val running = act.filter { it.status == "running" }
        val avg = if (running.isEmpty()) 0 else running.sumOf { it.percent } / running.size
        val title = if (act.isEmpty()) "Abdo" else "جاري تحميل ${act.size} ملف"
        val body = if (act.size > running.size) "${act.size - running.size} في الانتظار" else null
        return build(title, avg, running.isEmpty(), true, body)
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

    override fun onDestroy() {
        try { wakeLock?.release() } catch (_: Throwable) {}
        super.onDestroy()
    }
}
