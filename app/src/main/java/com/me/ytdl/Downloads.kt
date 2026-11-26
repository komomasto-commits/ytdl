package com.me.ytdl

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs

class Job(
    val id: Int,
    val url: String,
    val kind: String,   // video | audio
    val q: Int,         // الارتفاع (فيديو) أو kbps (صوت)
    val title: String
) {
    @Volatile var status = "queued"   // queued | running | paused | done | error | cancelled
    @Volatile var percent = 0
    @Volatile var text = "في الانتظار..."
    @Volatile var pausedByUser = false
    @Volatile var cancelled = false
    @Volatile var gen = 0

    val procId: String get() = "job_$id"
    val label: String get() = if (kind == "audio") "MP3 ${q}kbps" else "${q}p"
}

object Downloads {
    val jobs = CopyOnWriteArrayList<Job>()
    private val seq = AtomicInteger(0)

    fun add(url: String, kind: String, q: Int, title: String): Job {
        val j = Job(seq.incrementAndGet(), url, kind, q, title)
        jobs.add(j)
        return j
    }

    fun find(id: Int): Job? = jobs.firstOrNull { it.id == id }

    fun activeCount(): Int = jobs.count { it.status == "queued" || it.status == "running" }

    // نفس المجلد لنفس (لينك + نوع + جودة) عشان الاستكمال يكمل من مكانه
    fun tmpDir(ctx: Context, j: Job): File {
        val key = abs("${j.url}|${j.kind}|${j.q}".hashCode())
        return File(ctx.getExternalFilesDir(null) ?: ctx.cacheDir, "tmp_$key")
    }

    private fun kill(j: Job) {
        thread { try { YoutubeDL.getInstance().destroyProcessById(j.procId) } catch (_: Throwable) {} }
    }

    fun pause(j: Job) {
        j.pausedByUser = true
        if (j.status == "queued") {
            j.status = "paused"
            j.text = "⏸ متوقف مؤقتًا"
        } else if (j.status == "running") {
            kill(j)
        }
    }

    fun cancel(ctx: Context, j: Job) {
        j.cancelled = true
        if (j.status == "running") {
            kill(j)          // الخدمة هتنضّف وتحط الحالة cancelled
        } else {
            if (j.status != "done") tmpDir(ctx, j).deleteRecursively()
            j.status = "cancelled"
        }
    }
}
