package com.me.ytdl

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.Manifest
import android.content.pm.PackageManager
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

    private lateinit var urlInput: EditText
    private lateinit var fetchBtn: Button
    private lateinit var errView: TextView
    private lateinit var infoBox: LinearLayout
    private lateinit var thumb: ImageView
    private lateinit var titleView: TextView
    private lateinit var metaView: TextView
    private lateinit var tabVideo: Button
    private lateinit var tabAudio: Button
    private lateinit var chipsBox: LinearLayout
    private lateinit var dlBtn: Button
    private lateinit var progressBox: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusView: TextView

    @Volatile private var ready = false
    private var heights: List<Int> = emptyList()
    private val audioRates = listOf(320, 256, 192, 128)
    private var kind = "video"
    private var quality: Int? = null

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

        root.addView(label(22f, Color.WHITE, true).apply { text = "⬇️ محمّل يوتيوب" })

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
        val updBtn = btn("تحديث yt-dlp", CHIP).apply { setOnClickListener { updateEngine() } }
        errView = label(14f, Color.parseColor("#FF7B86"))
        card1.addView(urlInput)
        card1.addView(fetchBtn)
        card1.addView(pasteBtn)
        card1.addView(updBtn)
        card1.addView(errView)
        root.addView(card1)

        // بطاقة المعلومات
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

        dlBtn = btn("تحميل", ACCENT).apply { setOnClickListener { startDownload() } }
        infoBox.addView(dlBtn)

        progressBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(12), 0, 0)
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        statusView = label(13f, MUTED)
        progressBox.addView(progressBar)
        progressBox.addView(statusView)
        infoBox.addView(progressBox)

        root.addView(infoBox)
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

    // ------------------------------------------------------------ المحرك
    private fun initEngine() {
        setStatus("جاري تجهيز المحرك (أول مرة بياخد شوية)...", showBox = false)
        fetchBtn.isEnabled = false
        thread {
            try {
                YoutubeDL.getInstance().init(application)
                FFmpeg.getInstance().init(application)
                ready = true
                runOnUiThread { fetchBtn.isEnabled = true; errView.text = "" }
            } catch (e: Throwable) {
                runOnUiThread { errView.text = "فشل تجهيز المحرك:\n${e.message}" }
            }
        }
    }

    private fun updateEngine() {
        if (!ready) return
        errView.setTextColor(MUTED)
        errView.text = "جاري تحديث yt-dlp..."
        thread {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(application, YoutubeDL.UpdateChannel.STABLE)
                runOnUiThread { errView.text = "✅ تم التحديث" }
            } catch (e: Throwable) {
                runOnUiThread {
                    errView.setTextColor(Color.parseColor("#FF7B86"))
                    errView.text = "فشل التحديث:\n${e.message}"
                }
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
        errView.setTextColor(Color.parseColor("#FF7B86"))
        errView.text = msg
    }

    private fun setStatus(msg: String, showBox: Boolean = true) {
        errView.setTextColor(MUTED)
        errView.text = if (showBox) errView.text else msg
    }

    // ------------------------------------------------------------ جلب البيانات
    private fun fetchInfo() {
        val url = urlInput.text.toString().trim()
        if (url.isEmpty()) { showError("حط اللينك الأول"); return }
        if (!ready) { showError("المحرك لسه بيجهز، استنى ثواني"); return }
        errView.text = ""
        infoBox.visibility = View.GONE
        progressBox.visibility = View.GONE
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

    // ------------------------------------------------------------ التحميل (بيشتغل في خدمة بالخلفية)
    private val handler = Handler(Looper.getMainLooper())
    private val poller = object : Runnable {
        override fun run() {
            when (DownloadService.status) {
                "running" -> {
                    progressBox.visibility = View.VISIBLE
                    infoBox.visibility = View.VISIBLE
                    dlBtn.isEnabled = false
                    progressBar.progress = DownloadService.percent
                    statusView.setTextColor(MUTED)
                    statusView.text = DownloadService.text
                    handler.postDelayed(this, 700)
                }
                "done", "error" -> {
                    val ok = DownloadService.status == "done"
                    progressBox.visibility = View.VISIBLE
                    infoBox.visibility = View.VISIBLE
                    progressBar.progress = DownloadService.percent
                    statusView.setTextColor(Color.parseColor(if (ok) "#2ECC71" else "#FF7B86"))
                    statusView.text = DownloadService.text
                    dlBtn.isEnabled = true
                    DownloadService.status = "idle"
                }
                else -> {}
            }
        }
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

    private fun startDownload() {
        val url = urlInput.text.toString().trim()
        val q = quality ?: return
        if (DownloadService.status == "running") return

        DownloadService.status = "running"
        DownloadService.percent = 0
        DownloadService.text = "بدأ التحميل..."
        errView.text = ""

        val i = Intent(this, DownloadService::class.java)
            .putExtra("url", url)
            .putExtra("kind", kind)
            .putExtra("q", q)
        startForegroundService(i)

        handler.removeCallbacks(poller)
        handler.post(poller)
    }
}
