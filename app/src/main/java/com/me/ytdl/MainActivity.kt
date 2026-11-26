package com.me.ytdl

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val BG = Color.parseColor("#0F1115")
    private val CARD = Color.parseColor("#181B22")
    private val ACCENT = Color.parseColor("#FF3B4E")
    private val MUTED = Color.parseColor("#8B91A1")
    private val CHIP = Color.parseColor("#232733")
    private val OK = Color.parseColor("#2ECC71")
    private val WARN = Color.parseColor("#F5A623")
    private val BAD = Color.parseColor("#FF7B86")

    private lateinit var urlInput: EditText
    private lateinit var fetchBtn: Button
    private lateinit var errView: TextView
    private lateinit var verView: TextView
    private lateinit var infoBox: LinearLayout
    private lateinit var thumb: ImageView
    private lateinit var titleView: TextView
    private lateinit var metaView: TextView
    private lateinit var tabVideo: Button
    private lateinit var tabAudio: Button
    private lateinit var chipsBox: LinearLayout
    private lateinit var dlBtn: Button
    private lateinit var jobsHeader: TextView
    private lateinit var jobsBox: LinearLayout

    @Volatile private var ready = false
    private var heights: List<Int> = emptyList()
    private val audioRates = listOf(320, 256, 192, 128)
    private var kind = "video"
    private var quality: Int? = null
    private var currentTitle = ""

    private class Card(
        val root: LinearLayout,
        val title: TextView,
        val bar: ProgressBar,
        val status: TextView,
        val pauseBtn: Button,
        val removeBtn: Button
    )

    private val cards = HashMap<Int, Card>()
    private val handler = Handler(Looper.getMainLooper())
    private val poller = object : Runnable {
        override fun run() {
            sync()
            handler.postDelayed(this, 700)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: Int, radius: Int = 12) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun btn(text: String, color: Int) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        background = bg(color)
        stateListAnimator = null
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50))
        lp.topMargin = dp(10)
        layoutParams = lp
    }

    private fun label(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        initEngine()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(poller)
        handler.post(poller)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(poller)
    }

    private fun handleShare(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) {
            val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val m = Regex("https?://\\S+").find(t)
            urlInput.setText(m?.value ?: t)
            fetchInfo()
        }
    }

    // ------------------------------------------------------------ واجهة
    private fun buildUi() {
        val scroll = ScrollView(this).apply { setBackgroundColor(BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(24))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(root)

        root.addView(label(26f, Color.WHITE, true).apply { text = "Abdo" })

        // بطاقة اللينك
        val card1 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(CARD, 14)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(14)
            layoutParams = lp
        }
        urlInput = EditText(this).apply {
            hint = "الصق لينك يوتيوب هنا"
            setHintTextColor(MUTED)
            setTextColor(Color.WHITE)
            textSize = 15f
            setSingleLine(true)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = bg(BG, 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        fetchBtn = btn("جلب الخيارات", ACCENT).apply { setOnClickListener { fetchInfo() } }
        val pasteBtn = btn("لصق من الحافظة", CHIP).apply { setOnClickListener { pasteClip() } }
        errView = label(14f, BAD)
        card1.addView(urlInput)
        card1.addView(fetchBtn)
        card1.addView(pasteBtn)
        card1.addView(errView)
        root.addView(card1)

        // بطاقة المعلومات والخيارات
        infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(CARD, 14)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            visibility = View.GONE
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(14)
            layoutParams = lp
        }
        thumb = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        titleView = label(16f, Color.WHITE, true)
        metaView = label(13f, MUTED)
        infoBox.addView(thumb)
        infoBox.addView(titleView)
        infoBox.addView(metaView)

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        tabVideo = btn("🎬 فيديو", ACCENT).apply { setOnClickListener { setKind("video") } }
        tabAudio = btn("🎵 MP3", CHIP).apply { setOnClickListener { setKind("audio") } }
        tabVideo.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { topMargin = dp(14); marginEnd = dp(6) }
        tabAudio.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { topMargin = dp(14); marginStart = dp(6) }
        tabs.addView(tabVideo)
        tabs.addView(tabAudio)
        infoBox.addView(tabs)

        infoBox.addView(label(13f, MUTED).apply { text = "الجودة"; setPadding(0, dp(14), 0, dp(4)) })
        chipsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        infoBox.addView(chipsBox)

        dlBtn = btn("➕ إضافة للتحميل", ACCENT).apply { setOnClickListener { startDownload() } }
        infoBox.addView(dlBtn)
        root.addView(infoBox)

        // قايمة التحميلات
        jobsHeader = label(18f, Color.WHITE, true).apply {
            text = "التحميلات"
            visibility = View.GONE
            setPadding(0, dp(20), 0, dp(4))
        }
        root.addView(jobsHeader)
        jobsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(jobsBox)

        // المحرك + التحديث
        val engine = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(24)
            layoutParams = lp
        }
        verView = label(12f, MUTED)
        val updBtn = btn("🔄 تحديث المحرك (yt-dlp)", CHIP).apply { setOnClickListener { doUpdate(false) } }
        engine.addView(verView)
        engine.addView(updBtn)
        root.addView(engine)

        setContentView(scroll)
    }

    private fun setKind(k: String) {
        kind = k
        tabVideo.background = bg(if (k == "video") ACCENT else CHIP)
        tabAudio.background = bg(if (k == "audio") ACCENT else CHIP)
        val list = if (k == "video") heights.map { it to "${it}p" } else audioRates.map { it to "$it kbps" }
        quality = list.firstOrNull()?.first
        chipsBox.removeAllViews()

        val chips = mutableListOf<TextView>()
        var row: LinearLayout? = null
        list.forEachIndexed { idx, (value, text) ->
            if (idx % 3 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                }
                chipsBox.addView(row)
            }
            val chip = TextView(this).apply {
                this.text = text
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                val lp = LinearLayout.LayoutParams(0, -2, 1f)
                lp.setMargins(dp(4), dp(4), dp(4), dp(4))
                layoutParams = lp
            }
            chips.add(chip)
            chip.setOnClickListener {
                quality = value
                chips.forEach { c -> c.background = bg(CHIP, 99) }
                chip.background = bg(ACCENT, 99)
            }
            chip.background = bg(if (idx == 0) ACCENT else CHIP, 99)
            row!!.addView(chip)
        }
    }

    // ------------------------------------------------------------ المحرك والتحديث
    private fun engineVersion(): String? = try {
        YoutubeDL.getInstance().version(application)
    } catch (_: Throwable) { null }

    private fun initEngine() {
        verView.text = "جاري تجهيز المحرك (أول مرة بياخد شوية)..."
        fetchBtn.isEnabled = false
        thread {
            try {
                YoutubeDL.getInstance().init(application)
                FFmpeg.getInstance().init(application)
                ready = true
                val v = engineVersion()
                runOnUiThread {
                    fetchBtn.isEnabled = true
                    verView.text = "المحرك جاهز • yt-dlp ${v ?: ""}"
                }
                // تحديث تلقائي مرة كل 24 ساعة
                val last = getSharedPreferences("abdo", MODE_PRIVATE).getLong("last_update", 0L)
                if (System.currentTimeMillis() - last > 24L * 60 * 60 * 1000) doUpdate(true)
            } catch (e: Throwable) {
                runOnUiThread { showError("فشل تجهيز المحرك:\n${e.message}") }
            }
        }
    }

    private fun doUpdate(silent: Boolean) {
        if (!ready) return
        if (Downloads.activeCount() > 0) {
            if (!silent) Toast.makeText(this, "استنى التحميلات تخلص الأول", Toast.LENGTH_SHORT).show()
            return
        }
        if (!silent) verView.text = "جاري تحديث yt-dlp..."
        thread {
            try {
                val st = YoutubeDL.getInstance().updateYoutubeDL(application, YoutubeDL.UpdateChannel.STABLE)
                getSharedPreferences("abdo", MODE_PRIVATE).edit()
                    .putLong("last_update", System.currentTimeMillis()).apply()
                val v = engineVersion() ?: ""
                val msg = if (st.toString().contains("ALREADY")) "✅ yt-dlp على أحدث نسخة $v"
                else "✅ yt-dlp اتحدّث لـ $v"
                runOnUiThread { verView.text = msg }
            } catch (e: Throwable) {
                if (!silent) runOnUiThread { verView.text = "فشل التحديث (تأكد من النت): ${e.message}" }
            }
        }
    }

    private fun pasteClip() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = cm.primaryClip?.getItemAt(0)?.text?.toString()
        if (t.isNullOrBlank()) Toast.makeText(this, "الحافظة فاضية", Toast.LENGTH_SHORT).show()
        else urlInput.setText(t.trim())
    }

    private fun showError(msg: String) {
        errView.setTextColor(BAD)
        errView.text = msg
    }

    // ------------------------------------------------------------ جلب البيانات
    private fun fetchInfo() {
        val url = urlInput.text.toString().trim()
        if (url.isEmpty()) { showError("حط اللينك الأول"); return }
        if (!ready) { showError("المحرك لسه بيجهز، استنى ثواني"); return }
        errView.text = ""
        infoBox.visibility = View.GONE
        fetchBtn.isEnabled = false
        fetchBtn.text = "جاري الجلب..."
        thread {
            try {
                val req = YoutubeDLRequest(url)
                req.addOption("--no-playlist")
                val info = YoutubeDL.getInstance().getInfo(req)

                val hs = (info.formats ?: emptyList())
                    .filter {
                        val vc = it.vcodec ?: ""
                        val h = it.height.toString().toIntOrNull() ?: 0
                        h > 0 && vc != "none" && vc.isNotEmpty()
                    }
                    .map { it.height.toString().toInt() }
                    .distinct()
                    .sortedDescending()

                val title = info.title ?: ""
                val dur = info.duration.toString().toIntOrNull() ?: 0
                val bmp = try {
                    info.thumbnail?.let { BitmapFactory.decodeStream(URL(it).openStream()) }
                } catch (_: Throwable) { null }

                runOnUiThread {
                    heights = if (hs.isEmpty()) listOf(1080, 720, 480, 360) else hs
                    currentTitle = title
                    titleView.text = title
                    metaView.text = if (dur > 0) fmtDur(dur) else ""
                    if (bmp != null) { thumb.setImageBitmap(bmp); thumb.visibility = View.VISIBLE }
                    else thumb.visibility = View.GONE
                    infoBox.visibility = View.VISIBLE
                    setKind("video")
                }
            } catch (e: Throwable) {
                runOnUiThread { showError("مقدرتش أجيب البيانات:\n${e.message}") }
            }
            runOnUiThread { fetchBtn.isEnabled = true; fetchBtn.text = "جلب الخيارات" }
        }
    }

    private fun fmtDur(s: Int): String {
        val h = s / 3600
        val m = s % 3600 / 60
        val x = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, x) else "%d:%02d".format(m, x)
    }

    // ------------------------------------------------------------ التحميلات المتعددة
    private fun startDownload() {
        val url = urlInput.text.toString().trim()
        val q = quality ?: return
        val dup = Downloads.jobs.any {
            it.url == url && it.kind == kind && it.q == q &&
                it.status != "done" && it.status != "cancelled"
        }
        if (dup) {
            Toast.makeText(this, "الملف ده بيتحمّل بالفعل", Toast.LENGTH_SHORT).show()
            return
        }
        val job = Downloads.add(url, kind, q, currentTitle.ifBlank { url })
        DownloadService.start(this, job)
        Toast.makeText(this, "اتضاف للتحميل ✅ تقدر تضيف غيره", Toast.LENGTH_SHORT).show()
        sync()
    }

    private fun resumeJob(job: Job) {
        job.pausedByUser = false
        job.status = "queued"
        job.text = "في الانتظار..."
        DownloadService.start(this, job)
    }

    private fun makeCard(job: Job): Card {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(CARD, 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        val title = label(14f, Color.WHITE, true).apply { maxLines = 2 }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val status = label(13f, MUTED)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val pauseBtn = btn("", CHIP)
        pauseBtn.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { topMargin = dp(8); marginEnd = dp(6) }
        val removeBtn = btn("✖ إلغاء", CHIP)
        removeBtn.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { topMargin = dp(8); marginStart = dp(6) }
        row.addView(pauseBtn)
        row.addView(removeBtn)

        pauseBtn.setOnClickListener {
            when (job.status) {
                "running", "queued" -> {
                    pauseBtn.isEnabled = false
                    Downloads.pause(job)
                }
                "paused", "error" -> resumeJob(job)
            }
        }
        removeBtn.setOnClickListener {
            Downloads.cancel(this, job)
            sync()
        }

        root.addView(title)
        root.addView(bar)
        root.addView(status)
        root.addView(row)
        return Card(root, title, bar, status, pauseBtn, removeBtn)
    }

    private fun sync() {
        val jobs = Downloads.jobs
        for (j in jobs) {
            if (j.status == "cancelled") {
                cards.remove(j.id)?.let { jobsBox.removeView(it.root) }
                jobs.remove(j)
                continue
            }
            val c = cards.getOrPut(j.id) {
                makeCard(j).also { jobsBox.addView(it.root, 0) }
            }
            c.title.text = "${j.title}  •  ${j.label}"
            c.bar.progress = j.percent
            c.status.text = j.text
            c.status.setTextColor(
                when (j.status) {
                    "done" -> OK
                    "paused" -> WARN
                    "error" -> BAD
                    else -> MUTED
                }
            )
            when (j.status) {
                "running", "queued" -> {
                    c.pauseBtn.visibility = View.VISIBLE
                    c.pauseBtn.text = "⏸ إيقاف مؤقت"
                    c.pauseBtn.isEnabled = true
                }
                "paused" -> {
                    c.pauseBtn.visibility = View.VISIBLE
                    c.pauseBtn.text = "▶ استكمال"
                    c.pauseBtn.isEnabled = true
                }
                "error" -> {
                    c.pauseBtn.visibility = View.VISIBLE
                    c.pauseBtn.text = "↻ إعادة"
                    c.pauseBtn.isEnabled = true
                }
                else -> c.pauseBtn.visibility = View.GONE
            }
            c.removeBtn.text = if (j.status == "done") "إزالة" else "✖ إلغاء"
        }
        cards.keys.filter { id -> jobs.none { it.id == id } }.forEach { id ->
            cards.remove(id)?.let { jobsBox.removeView(it.root) }
        }
        jobsHeader.visibility = if (jobs.isEmpty()) View.GONE else View.VISIBLE
    }
}
