package com.dilee.bassplayer

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.media.MediaPlayer
import android.view.KeyEvent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    data class Song(val id: Long, val title: String, val artist: String, val durationMs: Long, val uri: Uri)

    private val songs = ArrayList<Song>()
    private var shown = ArrayList<Song>()
    private var player: MediaPlayer? = null
    private var bassBoost: BassBoost? = null
    private var equalizer: Equalizer? = null
    private var virtualizer: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var currentIndex = -1
    private var shuffle = false
    private var repeatOne = false

    private lateinit var listView: ListView
    private lateinit var nowTitle: TextView
    private lateinit var nowArtist: TextView
    private lateinit var playBtn: Button
    private lateinit var seek: SeekBar
    private lateinit var timeLabel: TextView
    private lateinit var bassLabel: TextView
    private lateinit var statusLabel: TextView
    private val eqSliders = ArrayList<SeekBar>()
    private val eqLabels = ArrayList<TextView>()
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val p = player
            if (p != null) {
                runCatching {
                    if (p.duration > 0) {
                        seek.max = p.duration
                        seek.progress = p.currentPosition
                        timeLabel.text = "${fmt(p.currentPosition.toLong())} / ${fmt(p.duration.toLong())}"
                    }
                }
            }
            handler.postDelayed(this, 500)
        }
    }

    private val bg = Color.BLACK
    private val panel = Color.rgb(24, 24, 28)
    private val red = Color.rgb(255, 51, 75)
    private val cyan = Color.rgb(56, 189, 248)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        buildUi()
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            loadSongs()
        } else {
            statusLabel.text = "සින්දු බලන්න permission එක දෙන්න"
            requestPermissions(arrayOf(perm), 7)
        }
        handler.post(tick)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) loadSongs()
        else statusLabel.text = "Permission නැතුව phone එකේ සින්දු පෙන්නන්න බෑ"
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI
            )
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        releaseEffects()
        player?.release()
        super.onDestroy()
    }

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).toInt()
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun label(text: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun btn(text: String, bgColor: Int, action: () -> Unit) = Button(this).apply {
        this.text = text; setTextColor(Color.WHITE); setBackgroundColor(bgColor); isAllCaps = false
        setOnClickListener { action() }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        root.addView(label("D  BASS  PLAYER", 24f, Color.WHITE, true))
        root.addView(label("සුපිරි bass එකක් එක්ක සින්දු අහන්න 🎧", 13f, Color.LTGRAY).apply { setPadding(0, dp(2), 0, dp(10)) })

        val search = EditText(this).apply {
            hint = "සින්දුව හොයන්න..."; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            setBackgroundColor(panel); setPadding(dp(12), dp(10), dp(12), dp(10)); setSingleLine(true)
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { filterSongs(s?.toString().orEmpty()) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)))

        statusLabel = label("", 12f, cyan).apply { setPadding(0, dp(6), 0, dp(4)) }
        root.addView(statusLabel)

        listView = ListView(this).apply { setBackgroundColor(bg); dividerHeight = 1 }
        listView.setOnItemClickListener { _, _, pos, _ ->
            val song = shown.getOrNull(pos) ?: return@setOnItemClickListener
            playSong(songs.indexOf(song))
        }
        root.addView(listView, LinearLayout.LayoutParams(-1, 0, 1f))

        nowTitle = label("සින්දුවක් තෝරන්න", 17f, Color.WHITE, true).apply { maxLines = 1 }
        nowArtist = label("", 12f, Color.LTGRAY).apply { maxLines = 1 }
        root.addView(nowTitle); root.addView(nowArtist)

        seek = SeekBar(this)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) runCatching { player?.seekTo(progress) }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        root.addView(seek)
        timeLabel = label("0:00 / 0:00", 11f, Color.GRAY).apply { gravity = Gravity.END }
        root.addView(timeLabel)

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val shuffleBtn = btn("🔀", panel) { shuffle = !shuffle; statusLabel.text = if (shuffle) "Shuffle ON" else "Shuffle OFF" }
        val prevBtn = btn("⏮", panel) { step(-1) }
        playBtn = btn("▶  PLAY", red) { togglePlay() }
        val nextBtn = btn("⏭", panel) { step(1) }
        val repeatBtn = btn("🔁", panel) { repeatOne = !repeatOne; statusLabel.text = if (repeatOne) "Repeat එකම සින්දුව ON" else "Repeat OFF" }
        controls.addView(shuffleBtn, LinearLayout.LayoutParams(dp(52), dp(52)).apply { setMargins(dp(3), 0, dp(3), 0) })
        controls.addView(prevBtn, LinearLayout.LayoutParams(dp(58), dp(52)).apply { setMargins(dp(3), 0, dp(3), 0) })
        controls.addView(playBtn, LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        controls.addView(nextBtn, LinearLayout.LayoutParams(dp(58), dp(52)).apply { setMargins(dp(3), 0, dp(3), 0) })
        controls.addView(repeatBtn, LinearLayout.LayoutParams(dp(52), dp(52)).apply { setMargins(dp(3), 0, dp(3), 0) })
        root.addView(controls)

        val scroll = ScrollView(this)
        val fx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, dp(6)) }
        bassLabel = label("🔊 BASS BOOST", 16f, red, true)
        fx.addView(bassLabel)
        val prefs = getSharedPreferences("bass_quality_v2", MODE_PRIVATE)
        val bassSeek = SeekBar(this).apply { max = 1000; progress = prefs.getInt("bass", 450) }
        bassLabel.text = "🔊 BASS BOOST  ${bassSeek.progress / 10}%"
        bassSeek.setOnSeekBarChangeListener(simpleSeek { v ->
            bassLabel.text = "🔊 BASS BOOST  ${v / 10}%"
            prefs.edit().putInt("bass", v).apply()
            applyBass(v)
        })
        fx.addView(bassSeek)

        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf(
            "QUALITY BASS" to intArrayOf(600, 400, 0, 200, 300),
            "DEEP BASS" to intArrayOf(900, 700, 100, 0, 200),
            "BALANCED" to intArrayOf(400, 300, 100, 200, 300),
            "VOCAL" to intArrayOf(0, 200, 800, 600, 200),
            "TREBLE" to intArrayOf(-200, 0, 200, 800, 1200)
        )
        for ((name, levels) in presets) {
            presetRow.addView(btn(name, panel) { applyPreset(levels, bassSeek) },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), dp(4), dp(2), dp(4)) })
        }
        fx.addView(presetRow)

        fx.addView(label("Equalizer", 14f, cyan, true).apply { setPadding(0, dp(8), 0, dp(2)) })
        val bandNames = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
        for (i in 0 until 5) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val nameTv = label(bandNames[i], 11f, Color.LTGRAY)
            row.addView(nameTv, LinearLayout.LayoutParams(dp(52), -2))
            val eqDefaults = intArrayOf(2100, 1900, 1500, 1700, 1800)
            val sb = SeekBar(this).apply { max = 3000; progress = prefs.getInt("eq$i", eqDefaults[i]) }
            val valTv = label("${(sb.progress - 1500) / 100}dB", 11f, Color.WHITE)
            sb.setOnSeekBarChangeListener(simpleSeek { v ->
                valTv.text = "${(v - 1500) / 100}dB"
                prefs.edit().putInt("eq$i", v).apply()
                applyEqBand(i, (v - 1500).toShort())
            })
            eqSliders.add(sb); eqLabels.add(valTv)
            row.addView(sb, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(valTv, LinearLayout.LayoutParams(dp(44), -2))
            fx.addView(row)
        }

        fx.addView(label("Virtualizer (වටේ සද්දේ)", 13f, Color.LTGRAY).apply { setPadding(0, dp(8), 0, 0) })
        val virtSeek = SeekBar(this).apply { max = 1000; progress = prefs.getInt("virt", 250) }
        virtSeek.setOnSeekBarChangeListener(simpleSeek { v ->
            prefs.edit().putInt("virt", v).apply()
            runCatching { virtualizer?.setStrength(v.toShort()) }
        })
        fx.addView(virtSeek)

        fx.addView(label("Loudness (සද්දේ වැඩි කරන්න)", 13f, Color.LTGRAY))
        val loudSeek = SeekBar(this).apply { max = 1000; progress = prefs.getInt("loud", 100) }
        loudSeek.setOnSeekBarChangeListener(simpleSeek { v ->
            prefs.edit().putInt("loud", v).apply()
            runCatching { loudness?.setTargetGain(v) }
        })
        fx.addView(loudSeek)
        fx.addView(label("Headset එකෙන් bass එක හොඳටම ඇහෙනවා 🎧  Bass වැඩි කළාම සද්දේ බොඳ වෙනවා නම් ටිකක් අඩු කරන්න.", 11f, Color.GRAY).apply { setPadding(0, dp(8), 0, dp(4)) })
        scroll.addView(fx)
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(300)))
        setContentView(root)
    }

    private fun simpleSeek(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) { if (fromUser) onChange(progress) }
        override fun onStartTrackingTouch(sb: SeekBar?) {}
        override fun onStopTrackingTouch(sb: SeekBar?) {}
    }

    private fun loadSongs() {
        songs.clear()
        val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION
        )
        runCatching {
            contentResolver.query(
                collection, projection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
                "${MediaStore.Audio.Media.TITLE} ASC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val dur = c.getLong(durCol)
                    if (dur < 10000) continue
                    songs.add(Song(id, c.getString(titleCol) ?: "Unknown", c.getString(artistCol) ?: "", dur,
                        ContentUris.withAppendedId(collection, id)))
                }
            }
        }
        filterSongs("")
        statusLabel.text = if (songs.isEmpty()) "Phone එකේ සින්දු හම්බුණේ නෑ — සින්දු ටිකක් download කරලා ආයෙත් එන්න"
            else "සින්දු ${songs.size}ක් තියෙනවා. එකක් tap කරන්න 🎵"
    }

    private fun filterSongs(query: String) {
        shown = if (query.isBlank()) ArrayList(songs)
            else ArrayList(songs.filter { it.title.contains(query, true) || it.artist.contains(query, true) })
        val names = shown.map { "🎵  ${it.title}\n      ${it.artist}  •  ${fmt(it.durationMs)}" }
        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, names).apply {
            setDropDownViewResource(android.R.layout.simple_list_item_1)
        }
        listView.setBackgroundColor(bg)
    }

    private fun releaseEffects() {
        runCatching { bassBoost?.release() }; bassBoost = null
        runCatching { equalizer?.release() }; equalizer = null
        runCatching { virtualizer?.release() }; virtualizer = null
        runCatching { loudness?.release() }; loudness = null
    }

    private fun setupEffects(sessionId: Int) {
        releaseEffects()
        val prefs = getSharedPreferences("bass_quality_v2", MODE_PRIVATE)
        runCatching {
            bassBoost = BassBoost(0, sessionId).apply {
                enabled = true
                setStrength(prefs.getInt("bass", 450).toShort())
            }
        }
        runCatching {
            equalizer = Equalizer(0, sessionId).apply {
                enabled = true
                val bands = minOf(numberOfBands.toInt(), 5)
                for (i in 0 until bands) {
                    val eqDefaults = intArrayOf(2100, 1900, 1500, 1700, 1800)
                    val level = (prefs.getInt("eq$i", eqDefaults[i]) - 1500).toShort()
                    val range = bandLevelRange
                    setBandLevel(i.toShort(), level.coerceIn(range[0], range[1]))
                }
            }
        }
        runCatching {
            virtualizer = Virtualizer(0, sessionId).apply {
                enabled = true
                setStrength(prefs.getInt("virt", 250).toShort())
            }
        }
        runCatching {
            loudness = LoudnessEnhancer(sessionId).apply {
                enabled = true
                setTargetGain(prefs.getInt("loud", 100))
            }
        }
    }

    private fun applyBass(v: Int) { runCatching { bassBoost?.setStrength(v.toShort()) } }

    private fun applyEqBand(band: Int, level: Short) {
        runCatching {
            val eq = equalizer ?: return
            if (band < eq.numberOfBands) {
                val range = eq.bandLevelRange
                eq.setBandLevel(band.toShort(), level.coerceIn(range[0], range[1]))
            }
        }
    }

    private fun applyPreset(levels: IntArray, bassSeek: SeekBar) {
        val prefs = getSharedPreferences("bass_quality_v2", MODE_PRIVATE)
        for (i in levels.indices) {
            val progress = (levels[i] + 1500).coerceIn(0, 3000)
            eqSliders.getOrNull(i)?.progress = progress
            eqLabels.getOrNull(i)?.text = "${levels[i] / 100}dB"
            prefs.edit().putInt("eq$i", progress).apply()
            applyEqBand(i, levels[i].toShort())
        }
        val bass = when {
            levels[0] >= 900 -> 650
            levels[0] >= 500 -> 450
            levels[0] >= 0 -> 300
            else -> 150
        }
        bassSeek.progress = bass
        bassLabel.text = "🔊 BASS BOOST  ${bass / 10}%"
        prefs.edit().putInt("bass", bass).apply()
        applyBass(bass)
        statusLabel.text = "Preset එක දැම්මා 🔊"
    }

    private fun playSong(index: Int) {
        if (index < 0 || index >= songs.size) return
        currentIndex = index
        val song = songs[index]
        runCatching { player?.release() }
        player = MediaPlayer().apply {
            setDataSource(this@MainActivity, song.uri)
            setOnPreparedListener { it.start(); playBtn.text = "⏸  PAUSE" }
            setOnCompletionListener {
                if (repeatOne) playSong(currentIndex)
                else step(1)
            }
            setOnErrorListener { _, _, _ ->
                statusLabel.text = "මේ සින්දුව play කරන්න බෑ, ඊළඟ එකට යනවා"
                step(1); true
            }
            prepareAsync()
        }
        setupEffects(player!!.audioSessionId)
        nowTitle.text = "🎵 ${song.title}"
        nowArtist.text = song.artist
        statusLabel.text = "Play වෙනවා 🔊"
    }

    private fun togglePlay() {
        val p = player
        if (p == null) {
            if (songs.isNotEmpty()) playSong(0)
            else statusLabel.text = "මුලින් සින්දුවක් තෝරන්න"
            return
        }
        runCatching {
            if (p.isPlaying) { p.pause(); playBtn.text = "▶  PLAY" }
            else { p.start(); playBtn.text = "⏸  PAUSE" }
        }
    }

    private fun step(dir: Int) {
        if (songs.isEmpty()) return
        val next = when {
            shuffle && songs.size > 1 -> {
                var r = (0 until songs.size).random()
                if (r == currentIndex) r = (r + 1) % songs.size
                r
            }
            currentIndex < 0 -> 0
            else -> (currentIndex + dir + songs.size) % songs.size
        }
        playSong(next)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
