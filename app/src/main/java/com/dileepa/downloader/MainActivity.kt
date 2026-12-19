package com.dileepa.downloader

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.widget.*
import android.graphics.Color
import android.graphics.Typeface
import android.content.Intent

class MainActivity : Activity() {
    private val bg = Color.rgb(17, 17, 17)
    private val panel = Color.rgb(31, 31, 31)
    private val red = Color.rgb(255, 51, 75)
    private lateinit var urlInput: EditText
    private lateinit var typeGroup: RadioGroup
    private lateinit var status: TextView
    private lateinit var downloads: DownloadManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        downloads = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        buildHome()
    }

    private fun buildHome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(20), dp(22), dp(20), dp(16))
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val brand = TextView(this).apply {
            text = "DILEEPA  DOWNLOADER"
            textSize = 23f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        }
        content.addView(brand)
        content.addView(label("Download videos & music", 14f, Color.LTGRAY).also { it.setPadding(0, dp(5), 0, dp(24)) })

        val hero = TextView(this).apply {
            text = "DOWNLOAD\nYOUR MEDIA"
            textSize = 28f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; setBackgroundColor(red); setPadding(dp(12), dp(24), dp(12), dp(24))
        }
        content.addView(hero, LinearLayout.LayoutParams(-1, dp(132)))
        content.addView(label("Direct media link", 18f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(24), 0, dp(10)) })
        urlInput = EditText(this).apply {
            hint = "Paste video or audio URL here"
            textSize = 14f; setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            setPadding(dp(14), dp(13), dp(14), dp(13)); setBackgroundColor(panel)
        }
        content.addView(urlInput, LinearLayout.LayoutParams(-1, dp(52)))
        val paste = button("PASTE LINK", panel, Color.WHITE) {
            val clip = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            urlInput.setText(clip.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: "")
        }
        content.addView(paste, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(9) })

        content.addView(label("Choose format", 16f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(20), 0, dp(8)) })
        typeGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val video = RadioButton(this).apply { text = "Video"; setTextColor(Color.WHITE); id = View.generateViewId(); isChecked = true; buttonTintList = android.content.res.ColorStateList.valueOf(red) }
        val audio = RadioButton(this).apply { text = "Audio"; setTextColor(Color.WHITE); id = View.generateViewId(); buttonTintList = android.content.res.ColorStateList.valueOf(red) }
        typeGroup.addView(video); typeGroup.addView(audio)
        content.addView(typeGroup)

        content.addView(button("⬇  DOWNLOAD NOW", red, Color.WHITE) { startDownload() }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(18) })
        status = label("Ready to download", 13f, Color.LTGRAY).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(12)) }
        content.addView(status)
        content.addView(label("MY DOWNLOADS", 17f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(18), 0, dp(8)) })
        content.addView(button("OPEN DOWNLOADS FOLDER", panel, Color.WHITE) {
            val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
            try { startActivity(intent) } catch (_: Exception) { status.text = "Open the Downloads app to view saved files." }
        })
        content.addView(label("Note: Use direct links to media you own or are authorized to download. This app does not extract media from streaming pages.", 12f, Color.GRAY).apply { setPadding(0, dp(22), 0, dp(12)) })
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun startDownload() {
        val raw = urlInput.text.toString().trim()
        val uri = try { Uri.parse(raw) } catch (_: Exception) { null }
        if (raw.isBlank() || uri == null || (uri.scheme != "https" && uri.scheme != "http") || uri.host.isNullOrBlank()) {
            status.text = "Please enter a valid direct http(s) media URL."
            return
        }
        val host = uri.host!!.lowercase()
        if (host.contains("youtube.com") || host.contains("youtu.be") || host.contains("music.youtube")) {
            status.text = "YouTube links cannot be downloaded here. Paste a direct MP4/MP3 file link."
            return
        }
        val path = (uri.path ?: "").lowercase()
        val mediaExt = listOf(".mp4", ".mp3", ".m4a", ".webm", ".mkv", ".wav", ".ogg", ".mov", ".aac", ".flac")
        if (mediaExt.none { path.endsWith(it) }) {
            status.text = "This is not a direct media file link. The link must end with .mp4, .mp3 or similar."
            return
        }
        try {
            val isAudio = typeGroup.checkedRadioButtonId != typeGroup.getChildAt(0).id
            val fileName = Uri.decode(uri.lastPathSegment ?: if (isAudio) "audio-file" else "video-file")
                .replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { if (isAudio) "audio-file" else "video-file" }
            val request = DownloadManager.Request(uri)
                .setTitle(fileName)
                .setDescription("Downloading with Dileepa Downloader")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            downloads.enqueue(request)
            status.text = "Download started: $fileName"
        } catch (e: Exception) {
            status.text = "Could not start download. Check the URL and try again."
        }
    }

    private fun label(text: String, size: Float, color: Int) = TextView(this).apply { this.text = text; textSize = size; setTextColor(color) }
    private fun button(text: String, color: Int, textColor: Int, action: () -> Unit) = Button(this).apply {
        this.text = text; setTextColor(textColor); setBackgroundColor(color); isAllCaps = false
        setOnClickListener { action() }
    }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
