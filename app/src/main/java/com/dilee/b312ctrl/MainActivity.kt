package com.dilee.b312ctrl

import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

class SignalGraph(context: Context) : View(context) {
    val rsrp = mutableListOf<Float>()
    val sinr = mutableListOf<Float>()
    private val p1 = Paint().apply { color = Color.parseColor("#00E5FF"); strokeWidth = 4f; style = Paint.Style.STROKE }
    private val p2 = Paint().apply { color = Color.parseColor("#FF334B"); strokeWidth = 4f; style = Paint.Style.STROKE }
    private val grid = Paint().apply { color = Color.parseColor("#333333"); strokeWidth = 1f }
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        for (i in 1..3) c.drawLine(0f, h * i / 4, w, h * i / 4, grid)
        fun draw(data: List<Float>, min: Float, max: Float, paint: Paint) {
            if (data.size < 2) return
            val step = w / 59f
            for (i in 1 until data.size) {
                fun y(v: Float) = h - ((v.coerceIn(min, max) - min) / (max - min)) * h
                c.drawLine((i - 1) * step, y(data[i - 1]), i * step, y(data[i]), paint)
            }
        }
        draw(rsrp, -130f, -50f, p1)
        draw(sinr, -10f, 30f, p2)
    }
}

class MainActivity : Activity() {
    private lateinit var prefs: SharedPreferences
    private var client: RouterClient? = null
    private val handler = Handler(Looper.getMainLooper())
    private var refreshing = false
    private var failCount = 0
    private val signalLog = mutableListOf<String>()

    private lateinit var statusTv: TextView
    private lateinit var ipEt: EditText
    private lateinit var userEt: EditText
    private lateinit var passEt: EditText
    private lateinit var signalTv: TextView
    private lateinit var cellTv: TextView
    private lateinit var graph: SignalGraph
    private lateinit var bandInfoTv: TextView
    private lateinit var scanTv: TextView
    private lateinit var dataTv: TextView
    private lateinit var devicesTv: TextView
    private lateinit var smsTv: TextView
    private lateinit var wifiTv: TextView
    private val bandChecks = mutableMapOf<Int, CheckBox>()
    private var modeSpinner: Spinner? = null
    private var currentMode = "03"
    private var currentNetworkBand = "3fffffff"
    private var scanning = false

    private val bands = listOf(1, 3, 5, 7, 8, 20, 28, 38, 40, 41)
    private val modes = listOf("03" to "4G Only", "02" to "3G Only", "00" to "Auto (4G/3G/2G)", "0302" to "4G/3G Auto", "01" to "2G Only")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun tv(text: String, size: Float = 15f, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), dp(3), dp(4), dp(3))
        }
    private fun btn(text: String, bg: String = "#12303A", onClick: () -> Unit) =
        Button(this).apply {
            this.text = text; setTextColor(Color.WHITE); textSize = 14f
            setBackgroundColor(Color.parseColor(bg))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            setOnClickListener { onClick() }
        }
    private fun et(hint: String, value: String = "", password: Boolean = false, number: Boolean = false) =
        EditText(this).apply {
            this.hint = hint; setText(value); setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#888888")); textSize = 15f
            setBackgroundColor(Color.parseColor("#1A1A1A")); setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                number -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                else -> InputType.TYPE_CLASS_TEXT
            }
        }
    private fun card(title: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101418")); setPadding(dp(10), dp(8), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(dp(8), dp(6), dp(8), dp(6)) }
        }
        box.addView(tv(title, 17f, Color.parseColor("#00E5FF"), true))
        return box
    }
    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        views.forEach { v ->
            v.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            r.addView(v)
        }
        return r
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun status(s: String) { runOnUiThread { statusTv.text = s } }

    /** Run router work off the UI thread; honest Sinhala errors, never false success. */
    private fun work(label: String, block: (RouterClient) -> String) {
        val c = client
        if (c == null || !c.loggedIn) { toast("මුලින්ම Connect ඔබලා login වෙන්න මචං"); return }
        status("$label ...")
        thread {
            try {
                val msg = block(c)
                status(msg)
            } catch (e: RouterException) {
                status("❌ $label බැරි වුණා: ${e.message}")
            } catch (e: Exception) {
                status("❌ $label බැරි වුණා: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("b312", MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK)
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        root.addView(tv("📡 D Router Ctrl — Huawei B312", 22f, Color.parseColor("#00E5FF"), true).apply { gravity = Gravity.CENTER })
        statusTv = tv("Phone එක router Wi-Fi එකට connect කරලා, Connect ඔබන්න.", 14f, Color.parseColor("#FFD54F"))
        root.addView(statusTv)

        // ---- Connect ----
        val connectCard = card("🔌 Connect / සම්බන්ධ වෙන්න")
        ipEt = et("Router IP (192.168.8.1)", prefs.getString("ip", "192.168.8.1")!!)
        userEt = et("Username (admin)", prefs.getString("user", "admin")!!)
        passEt = et("Router password එක (app එකේ විතරයි save වෙන්නේ)", prefs.getString("pass", "")!!, password = true)
        connectCard.addView(ipEt); connectCard.addView(userEt); connectCard.addView(passEt)
        connectCard.addView(btn("Connect / Login", "#0D5C2E") { connect() })
        root.addView(connectCard)

        // ---- Signal ----
        val sigCard = card("📶 Signal (live)  —  නිල්: RSRP, රතු: SINR")
        signalTv = tv("Connect වුණාම signal එක මෙතන පේනවා")
        graph = SignalGraph(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(130))
            setBackgroundColor(Color.parseColor("#0A0A0A"))
        }
        cellTv = tv("")
        sigCard.addView(signalTv); sigCard.addView(graph); sigCard.addView(cellTv)
        sigCard.addView(row(
            btn("Signal log export") { exportLog() },
            btn("Ping test") { pingTest() }
        ))
        root.addView(sigCard)

        // ---- Band ----
        val bandCard = card("🎚️ Band Lock / බෑන්ඩ් එක තෝරන්න")
        bandInfoTv = tv("දැන් තියෙන band එක: —")
        bandCard.addView(bandInfoTv)
        val grid1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val grid2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bands.forEachIndexed { i, b ->
            val cb = CheckBox(this).apply {
                text = "B$b"; setTextColor(Color.WHITE); textSize = 15f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            bandChecks[b] = cb
            if (i < 5) grid1.addView(cb) else grid2.addView(cb)
        }
        bandCard.addView(grid1); bandCard.addView(grid2)
        modeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, modes.map { it.second })
            setBackgroundColor(Color.parseColor("#1A1A1A"))
        }
        bandCard.addView(modeSpinner)
        bandCard.addView(btn("Band එක Apply කරන්න", "#7A1020") { applyBand(selectedBands(), selectedMode()) })
        bandCard.addView(row(
            btn("සියලුම Band (Auto)") { applyBand(bands, selectedMode()) },
            btn("දැන් තියෙන එක බලන්න") { refreshBand() }
        ))
        root.addView(bandCard)

        // ---- Scanner ----
        val scanCard = card("🔍 Auto Band Scanner (Huactrl එකේ නැති එක)")
        scanCard.addView(tv("Band එකින් එකට මාරු වෙලා signal + ping මැනලා හොඳම එක හොයනවා. Scan එක අතරේ internet කැඩෙනවා, විනාඩි කීපයක් යයි.", 13f, Color.parseColor("#AAAAAA")))
        scanTv = tv("")
        scanCard.addView(scanTv)
        scanCard.addView(btn("Scan එක පටන් ගන්න", "#5E35B1") { startScan() })
        root.addView(scanCard)

        // ---- Profiles ----
        val profCard = card("💾 Band Profiles")
        val profName = et("Profile නම (උදා: රෑට B3)")
        profCard.addView(profName)
        profCard.addView(btn("දැන් තෝරලා තියෙන band ටික profile එකක් විදියට save කරන්න") {
            val name = profName.text.toString().trim()
            if (name.isEmpty()) { toast("Profile නමක් දාන්න"); return@btn }
            val sel = selectedBands()
            if (sel.isEmpty()) { toast("Band එකක්වත් තෝරන්න"); return@btn }
            prefs.edit().putString("profile_$name", sel.joinToString(",") + "|" + selectedMode()).apply()
            toast("✅ Profile එක save වුණා: $name (${sel.joinToString { "B$it" }})")
            rebuildProfiles(profCard)
        })
        root.addView(profCard)
        rebuildProfiles(profCard)

        // ---- Data ----
        val dataCard = card("📊 Data Usage")
        dataTv = tv("—")
        dataCard.addView(dataTv)
        val limitEt = et("මාසෙට data limit එක GB වලින් (alert එකට)", prefs.getString("limitGb", "")!!, number = true)
        dataCard.addView(limitEt)
        dataCard.addView(row(
            btn("Data බලන්න") { refreshData(limitEt.text.toString()) },
            btn("Limit එක save කරන්න") {
                prefs.edit().putString("limitGb", limitEt.text.toString().trim()).apply()
                toast("✅ Limit එක save වුණා")
            }
        ))
        root.addView(dataCard)

        // ---- Devices ----
        val devCard = card("📱 Connected Devices")
        devicesTv = tv("—")
        devCard.addView(devicesTv)
        devCard.addView(btn("Devices බලන්න") { refreshDevices() })
        root.addView(devCard)

        // ---- SMS ----
        val smsCard = card("✉️ SMS")
        smsTv = tv("—")
        smsCard.addView(smsTv)
        val smsNum = et("යවන number එක")
        val smsMsg = et("Message එක")
        smsCard.addView(smsNum); smsCard.addView(smsMsg)
        smsCard.addView(row(
            btn("Inbox එක බලන්න") { refreshSms() },
            btn("SMS යවන්න") { sendSms(smsNum.text.toString().trim(), smsMsg.text.toString()) }
        ))
        root.addView(smsCard)

        // ---- Wi-Fi / DNS / Antenna ----
        val wifiCard = card("📶 Wi-Fi / DNS / Antenna")
        wifiTv = tv("—")
        wifiCard.addView(wifiTv)
        val ssidEt = et("අලුත් Wi-Fi නම (SSID)")
        val wifiPassEt = et("අලුත් Wi-Fi password එක (අකුරු 8+)", password = true)
        wifiCard.addView(ssidEt); wifiCard.addView(wifiPassEt)
        wifiCard.addView(btn("දැන් තියෙන Wi-Fi / DNS බලන්න") { refreshWifi() })
        wifiCard.addView(btn("Wi-Fi නම / password මාරු කරන්න", "#7A1020") {
            confirm("Wi-Fi මාරු කළාම phone එක disconnect වෙලා අලුත් නමට ආයෙත් connect වෙන්න ඕනේ. කරනවද?") {
                changeWifi(ssidEt.text.toString().trim(), wifiPassEt.text.toString())
            }
        })
        val dns1 = et("Primary DNS (උදා: 8.8.8.8)")
        val dns2 = et("Secondary DNS (උදා: 8.8.4.4)")
        wifiCard.addView(dns1); wifiCard.addView(dns2)
        wifiCard.addView(btn("DNS මාරු කරන්න") { changeDns(dns1.text.toString().trim(), dns2.text.toString().trim()) })
        val antSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Antenna: Auto", "Antenna: Internal (ඇතුළේ එක)", "Antenna: External 1+2", "Antenna: External 1"))
            setBackgroundColor(Color.parseColor("#1A1A1A"))
        }
        wifiCard.addView(antSpinner)
        wifiCard.addView(btn("Antenna mode එක apply කරන්න") {
            val v = listOf(3, 0, 1, 2)[antSpinner.selectedItemPosition]
            work("Antenna mode") { c ->
                c.post("device/antenna_settings", "<antenna_type>$v</antenna_type>")
                "✅ Antenna mode එක apply වුණා"
            }
        })
        root.addView(wifiCard)

        // ---- Router control ----
        val ctlCard = card("🛠️ Router Control")
        ctlCard.addView(row(
            btn("Mobile Data ON") { work("Mobile data ON") { c -> c.post("dialup/mobile-dataswitch", "<dataswitch>1</dataswitch>"); "✅ Mobile data ON කළා" } },
            btn("Mobile Data OFF") { work("Mobile data OFF") { c -> c.post("dialup/mobile-dataswitch", "<dataswitch>0</dataswitch>"); "✅ Mobile data OFF කළා" } }
        ))
        ctlCard.addView(btn("Reconnect (අලුත් cell එකක් අල්ලන්න)") {
            work("Reconnect") { c -> c.post("net/reconnect", "<ReconnectAction>1</ReconnectAction>"); "✅ Reconnect එක යැව්වා, තත්පර කීපයකින් signal බලන්න" }
        })
        val autoRec = CheckBox(this).apply {
            text = "Auto-reconnect: internet නැති වුණොත් auto reconnect කරන්න (app එක open එකේ තියෙද්දී විතරයි)"
            setTextColor(Color.WHITE); isChecked = prefs.getBoolean("autoReconnect", false)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("autoReconnect", v).apply() }
        }
        ctlCard.addView(autoRec)
        val rebootTime = et("දිනපතා auto reboot වෙලාව (HH:MM, උදා: 04:30)", prefs.getString("rebootTime", "")!!)
        ctlCard.addView(rebootTime)
        ctlCard.addView(row(
            btn("Auto reboot schedule කරන්න") { scheduleReboot(rebootTime.text.toString().trim()) },
            btn("Schedule එක අයින් කරන්න") { cancelReboot() }
        ))
        ctlCard.addView(btn("Router එක Reboot කරන්න", "#7A1020") {
            confirm("Router එක reboot වෙනවා, විනාඩියක් විතර internet නෑ. කරනවද?") {
                work("Reboot") { c -> c.post("device/control", "<Control>1</Control>"); "✅ Reboot command එක යැව්වා" }
            }
        })
        root.addView(ctlCard)
        root.addView(tv("D Router Ctrl • B312 • firmware එක අනුව සමහර features support නැති වෙන්න පුළුවන්, එතකොට app එක ඒක කෙලින්ම කියනවා.", 12f, Color.parseColor("#777777")))
    }

    private fun confirm(msg: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setMessage(msg)
            .setPositiveButton("ඔව්, කරන්න") { _, _ -> yes() }
            .setNegativeButton("එපා", null).show()
    }

    private fun selectedBands() = bands.filter { bandChecks[it]?.isChecked == true }
    private fun selectedMode() = modes[modeSpinner?.selectedItemPosition ?: 0].first

    private fun connect() {
        val ip = ipEt.text.toString().trim().ifEmpty { "192.168.8.1" }
        val user = userEt.text.toString().trim().ifEmpty { "admin" }
        val pass = passEt.text.toString()
        prefs.edit().putString("ip", ip).putString("user", user).putString("pass", pass).apply()
        status("Router එකට connect වෙනවා ($ip) ...")
        thread {
            try {
                val c = RouterClient(ip)
                c.login(user, pass)
                client = c
                val info = try { c.get("device/information") } catch (e: Exception) { "" }
                val name = RouterClient.tag(info, "DeviceName") ?: "Router"
                val sw = RouterClient.tag(info, "SoftwareVersion") ?: ""
                status("✅ Connect වුණා: $name $sw — දැන් signal එකයි band එකයි බලන්න")
                runOnUiThread { startRefresh(); refreshBand() }
            } catch (e: RouterException) {
                status("❌ Connect වෙන්න බෑ: ${e.message}")
            } catch (e: Exception) {
                status("❌ Connect වෙන්න බෑ: ${e.message ?: e.javaClass.simpleName}. Phone එක router Wi-Fi එකේද බලන්න.")
            }
        }
    }

    // ---------- Signal refresh ----------
    private fun startRefresh() {
        if (refreshing) return
        refreshing = true
        val loop = object : Runnable {
            override fun run() {
                refreshSignal()
                handler.postDelayed(this, 3000)
            }
        }
        handler.post(loop)
    }

    private fun num(s: String?): Float? = s?.replace(Regex("[^0-9.\\-]"), "")?.toFloatOrNull()

    private fun refreshSignal() {
        val c = client ?: return
        if (!c.loggedIn || scanning) return
        thread {
            try {
                val sig = c.get("device/signal")
                val plmn = try { c.get("net/current-plmn") } catch (e: Exception) { "" }
                val mon = try { c.get("monitoring/status") } catch (e: Exception) { "" }
                val rsrp = num(RouterClient.tag(sig, "rsrp"))
                val rsrq = num(RouterClient.tag(sig, "rsrq"))
                val sinr = num(RouterClient.tag(sig, "sinr"))
                val rssi = num(RouterClient.tag(sig, "rssi"))
                val band = RouterClient.tag(sig, "band") ?: RouterClient.tag(sig, "lteband") ?: "?"
                val earfcn = RouterClient.tag(sig, "dlfrequency") ?: RouterClient.tag(sig, "earfcn") ?: "?"
                val cellId = RouterClient.tag(sig, "cell_id") ?: "?"
                val pci = RouterClient.tag(sig, "pci") ?: "?"
                val operator = RouterClient.tag(plmn, "FullName") ?: RouterClient.tag(plmn, "ShortName") ?: "?"
                val wanIp = RouterClient.tag(mon, "WanIPAddress") ?: "?"
                val enb = cellId.toLongOrNull()?.let { (it shr 8).toString() } ?: "?"
                fun quality(v: Float?) = when {
                    v == null -> ""; v >= -80 -> "🟢 නියමයි"; v >= -90 -> "🟢 හොඳයි"
                    v >= -100 -> "🟡 සාමාන්‍යයි"; v >= -110 -> "🟠 දුර්වලයි"; else -> "🔴 ගොඩක් දුර්වලයි"
                }
                val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                synchronized(signalLog) {
                    signalLog.add("$time,RSRP=${rsrp ?: ""},RSRQ=${rsrq ?: ""},SINR=${sinr ?: ""},RSSI=${rssi ?: ""},Band=$band,Cell=$cellId")
                    if (signalLog.size > 2000) signalLog.removeAt(0)
                }
                runOnUiThread {
                    signalTv.text = "RSRP: ${rsrp?.toInt() ?: "—"} dBm ${quality(rsrp)}\n" +
                        "SINR: ${sinr?.toInt() ?: "—"} dB   RSRQ: ${rsrq?.toInt() ?: "—"} dB   RSSI: ${rssi?.toInt() ?: "—"} dBm"
                    cellTv.text = "Operator: $operator • Band: $band • EARFCN: $earfcn\n" +
                        "Cell ID: $cellId • eNB: $enb • PCI: $pci\nWAN IP: $wanIp"
                    if (rsrp != null) { graph.rsrp.add(rsrp); if (graph.rsrp.size > 60) graph.rsrp.removeAt(0) }
                    if (sinr != null) { graph.sinr.add(sinr); if (graph.sinr.size > 60) graph.sinr.removeAt(0) }
                    graph.invalidate()
                }
                failCount = 0
            } catch (e: Exception) {
                failCount++
                if (prefs.getBoolean("autoReconnect", false) && failCount >= 3) {
                    failCount = 0
                    try {
                        c.post("net/reconnect", "<ReconnectAction>1</ReconnectAction>")
                        status("⚠️ Signal එක නැති වුණා, auto-reconnect එකක් යැව්වා")
                    } catch (e2: Exception) {
                        status("⚠️ Router එකට යන්න බෑ: ${e2.message}")
                    }
                }
            }
        }
    }

    private fun exportLog() {
        if (signalLog.isEmpty()) { toast("තවම log එකක් නෑ, Connect වෙලා ටිකක් ඉන්න"); return }
        thread {
            try {
                val f = File(getExternalFilesDir(null), "signal-log.csv")
                f.writeText("time,rsrp,rsrq,sinr,rssi,band,cell\n" + synchronized(signalLog) { signalLog.joinToString("\n") })
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, android.net.Uri.fromFile(f))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread { startActivity(Intent.createChooser(intent, "Signal log එක share කරන්න")) }
            } catch (e: Exception) {
                status("❌ Log export බෑ: ${e.message}")
            }
        }
    }

    private fun pingMs(host: String = "8.8.8.8"): Long? {
        return try {
            val start = System.currentTimeMillis()
            Socket().use { it.connect(InetSocketAddress(host, 53), 3000) }
            System.currentTimeMillis() - start
        } catch (e: Exception) { null }
    }

    private fun pingTest() {
        status("Ping test එක යනවා...")
        thread {
            val results = (1..4).map { pingMs() }
            val ok = results.filterNotNull()
            status(if (ok.isEmpty()) "❌ Ping එකට reply නෑ — internet එක නැති වෙන්න පුළුවන්"
                   else "🏓 Ping: ${ok.joinToString(", ")} ms (සාමාන්‍ය ${ok.average().toInt()} ms)")
        }
    }

    // ---------- Band ----------
    private fun refreshBand() {
        work("Band එක බලනවා") { c ->
            val nm = c.get("net/net-mode")
            currentMode = RouterClient.tag(nm, "NetworkMode") ?: currentMode
            currentNetworkBand = RouterClient.tag(nm, "NetworkBand") ?: currentNetworkBand
            val mask = RouterClient.parseHex(RouterClient.tag(nm, "LTEBand"))
            val list = RouterClient.maskToBands(mask).filter { it in bands }
            val supported = try {
                val l = c.get("net/net-mode-list")
                RouterClient.tags(l, "LTEBand").joinToString(",")
            } catch (e: Exception) { "" }
            runOnUiThread {
                bandChecks.forEach { (b, cb) -> cb.isChecked = b in list }
                bandInfoTv.text = "දැන් තියෙන band: ${if (list.isEmpty()) "සියල්ලම/Auto" else list.joinToString { "B$it" }} • Mode: $currentMode" +
                    if (supported.isNotBlank()) "\nRouter එක support කරන band list එක ලැබුණා" else ""
            }
            "✅ දැන් තියෙන band එක උඩ පෙන්නනවා"
        }
    }

    private fun applyBand(sel: List<Int>, mode: String, done: ((Boolean) -> Unit)? = null) {
        if (sel.isEmpty()) { toast("Band එකක්වත් තෝරන්න මචං"); done?.invoke(false); return }
        val mask = RouterClient.bandMask(sel)
        work("Band ${sel.joinToString { "B$it" }} apply කරනවා") { c ->
            c.post("net/net-mode",
                "<NetworkMode>$mode</NetworkMode><NetworkBand>$currentNetworkBand</NetworkBand><LTEBand>${mask.toString(16)}</LTEBand>")
            Thread.sleep(1500)
            val nm = c.get("net/net-mode")
            val nowMask = RouterClient.parseHex(RouterClient.tag(nm, "LTEBand"))
            val ok = nowMask == mask
            runOnUiThread { refreshBand() }
            done?.invoke(ok)
            if (ok) "✅ Band එක ${sel.joinToString { "B$it" }} වුණා කියලා router එකෙන්ම confirm වුණා. Signal එක අල්ලන්න තත්පර කීපයක් යයි."
            else "⚠️ Command එක ගියා, හැබැයි router එකේ band එක ${RouterClient.maskToBands(nowMask).joinToString { "B$it" }} කියලා පෙන්නනවා — firmware එක ඒ combo එක reject කරන්න ඇති."
        }
    }

    // ---------- Auto Band Scanner ----------
    private fun startScan() {
        val c = client
        if (c == null || !c.loggedIn) { toast("මුලින්ම Connect වෙන්න"); return }
        if (scanning) { toast("Scan එකක් දැනටමත් යනවා"); return }
        confirm("Scan එකේදී band එකින් එකට මාරු වෙනවා, internet කැඩෙනවා, විනාඩි 3-5ක් යයි. කරනවද?") {
            scanning = true
            thread {
                val results = mutableListOf<Triple<Int, Float, Long?>>()
                var originalMask = 0L
                try {
                    val nm = c.get("net/net-mode")
                    originalMask = RouterClient.parseHex(RouterClient.tag(nm, "LTEBand"))
                    for (b in bands) {
                        runOnUiThread { scanTv.text = "🔍 B$b test කරනවා..." }
                        try {
                            c.post("net/net-mode",
                                "<NetworkMode>03</NetworkMode><NetworkBand>$currentNetworkBand</NetworkBand><LTEBand>${RouterClient.bandMask(listOf(b)).toString(16)}</LTEBand>")
                        } catch (e: Exception) {
                            runOnUiThread { scanTv.append("\nB$b: apply බෑ (${e.message})") }
                            continue
                        }
                        var bestRsrp: Float? = null; var bestSinr: Float? = null
                        val deadline = System.currentTimeMillis() + 25000
                        while (System.currentTimeMillis() < deadline) {
                            Thread.sleep(3000)
                            try {
                                val sig = c.get("device/signal")
                                val r = num(RouterClient.tag(sig, "rsrp"))
                                val s = num(RouterClient.tag(sig, "sinr"))
                                if (r != null && r > -140) { bestRsrp = r; bestSinr = s; break }
                            } catch (e: Exception) { /* still registering */ }
                        }
                        val ping = if (bestRsrp != null) pingMs() else null
                        if (bestRsrp != null) {
                            val score = (bestRsrp + 130) + (bestSinr ?: 0f) * 1.5f - (ping?.let { minOf(it, 300) / 10f } ?: 30f)
                            results.add(Triple(b, score, ping))
                            runOnUiThread { scanTv.append("\nB$b: RSRP ${bestRsrp.toInt()} dBm, SINR ${bestSinr?.toInt() ?: "—"} dB, ping ${ping?.toString() ?: "නෑ"} ms, score ${score.toInt()}") }
                        } else {
                            runOnUiThread { scanTv.append("\nB$b: signal එකක් අහු වුණේ නෑ") }
                        }
                    }
                    val best = results.maxByOrNull { it.second }
                    if (best != null) {
                        runOnUiThread {
                            scanTv.append("\n\n🏆 හොඳම band එක: B${best.first} (score ${best.second.toInt()})")
                            AlertDialog.Builder(this@MainActivity)
                                .setMessage("හොඳම band එක B${best.first}. ඒකටම lock කරන්නද, නැත්නම් කලින් තිබුණු එකට යන්නද?")
                                .setPositiveButton("B${best.first} ට lock කරන්න") { _, _ -> applyBand(listOf(best.first), "03") }
                                .setNegativeButton("කලින් එකට යන්න") { _, _ ->
                                    val orig = RouterClient.maskToBands(originalMask).filter { it in bands }
                                    applyBand(if (orig.isEmpty()) bands else orig, currentMode)
                                }
                                .setCancelable(false).show()
                        }
                    } else {
                        runOnUiThread { scanTv.append("\n\n❌ එක band එකකවත් signal අහු වුණේ නෑ. කලින් band එකටම ආපහු දානවා.") }
                        val orig = RouterClient.maskToBands(originalMask).filter { it in bands }
                        applyBand(if (orig.isEmpty()) bands else orig, currentMode)
                    }
                } catch (e: Exception) {
                    runOnUiThread { scanTv.append("\n❌ Scan එක නැවතුණා: ${e.message}") }
                } finally {
                    scanning = false
                }
            }
        }
    }

    // ---------- Profiles ----------
    private fun rebuildProfiles(card: LinearLayout) {
        // remove old profile buttons (tagged)
        val toRemove = mutableListOf<View>()
        for (i in 0 until card.childCount) {
            val v = card.getChildAt(i)
            if (v.tag == "profile") toRemove.add(v)
        }
        toRemove.forEach { card.removeView(it) }
        prefs.all.keys.filter { it.startsWith("profile_") }.sorted().forEach { key ->
            val name = key.removePrefix("profile_")
            val value = prefs.getString(key, "") ?: ""
            val sel = value.substringBefore("|").split(",").mapNotNull { it.toIntOrNull() }
            val mode = value.substringAfter("|", "03")
            val b = btn("▶ $name (${sel.joinToString { "B$it" }}) — tap: apply, long-press: delete", "#263238") {
                applyBand(sel, mode)
            }
            b.tag = "profile"
            b.setOnLongClickListener {
                prefs.edit().remove(key).apply()
                toast("Profile එක delete වුණා: $name")
                rebuildProfiles(card)
                true
            }
            card.addView(b)
        }
    }

    // ---------- Data / Devices / SMS / Wi-Fi ----------
    private fun fmtBytes(s: String?): String {
        val v = s?.toLongOrNull() ?: return "—"
        return when {
            v >= 1_000_000_000 -> "%.2f GB".format(v / 1e9)
            v >= 1_000_000 -> "%.1f MB".format(v / 1e6)
            v >= 1_000 -> "%.1f KB".format(v / 1e3)
            else -> "$v B"
        }
    }

    private fun refreshData(limitText: String) {
        work("Data usage බලනවා") { c ->
            val t = c.get("monitoring/traffic-statistics")
            val m = try { c.get("monitoring/month_statistics") } catch (e: Exception) { "" }
            val curDown = RouterClient.tag(t, "CurrentDownload")
            val curUp = RouterClient.tag(t, "CurrentUpload")
            val monthDown = RouterClient.tag(m, "CurrentMonthDownload")
            val monthUp = RouterClient.tag(m, "CurrentMonthUpload")
            val totalDown = RouterClient.tag(t, "TotalDownload")
            val totalUp = RouterClient.tag(t, "TotalUpload")
            val monthTotalGb = ((monthDown?.toLongOrNull() ?: 0) + (monthUp?.toLongOrNull() ?: 0)) / 1e9
            val limit = limitText.toDoubleOrNull() ?: prefs.getString("limitGb", "")?.toDoubleOrNull()
            val alert = if (limit != null && limit > 0 && monthTotalGb >= limit)
                "\n🔴 මාසේ limit එක (${limit} GB) පැනලා!" else if (limit != null && limit > 0)
                "\nLimit එකෙන් ඉතුරු: ${"%.2f".format(limit - monthTotalGb)} GB" else ""
            runOnUiThread {
                dataTv.text = "දැන් session එක: ⬇ ${fmtBytes(curDown)}  ⬆ ${fmtBytes(curUp)}\n" +
                    "මේ මාසේ: ⬇ ${fmtBytes(monthDown)}  ⬆ ${fmtBytes(monthUp)}  (එකතුව ${"%.2f".format(monthTotalGb)} GB)\n" +
                    "මුළු එකතුව: ⬇ ${fmtBytes(totalDown)}  ⬆ ${fmtBytes(totalUp)}$alert"
            }
            "✅ Data usage එක උඩ පෙන්නනවා"
        }
    }

    private fun refreshDevices() {
        work("Devices බලනවා") { c ->
            val xml = c.get("wlan/host-list")
            val hosts = RouterClient.tags(xml, "Host")
            val lines = hosts.map { h ->
                val name = RouterClient.tag(h, "HostName") ?: RouterClient.tag(h, "ActualName") ?: "නමක් නෑ"
                val ip = RouterClient.tag(h, "IpAddress") ?: "?"
                val mac = RouterClient.tag(h, "MacAddress") ?: "?"
                "• $name — $ip ($mac)"
            }
            runOnUiThread {
                devicesTv.text = if (lines.isEmpty()) "Device එකක්වත් පේන්නේ නෑ" else lines.joinToString("\n")
            }
            "✅ Device ${lines.size}ක් connect වෙලා ඉන්නවා"
        }
    }

    private fun refreshSms() {
        work("SMS බලනවා") { c ->
            val xml = c.post("sms/sms-list",
                "<PageIndex>1</PageIndex><ReadCount>20</ReadCount><BoxType>1</BoxType><SortType>0</SortType><Ascending>0</Ascending><UnreadPreferred>0</UnreadPreferred>")
            val msgs = RouterClient.tags(xml, "Message")
            val lines = msgs.map { m ->
                val phone = RouterClient.tag(m, "Phone") ?: "?"
                val date = RouterClient.tag(m, "Date") ?: ""
                val content = RouterClient.tag(m, "Content") ?: ""
                "📩 $phone ($date)\n$content"
            }
            runOnUiThread {
                smsTv.text = if (lines.isEmpty()) "Inbox එකේ SMS නෑ" else lines.joinToString("\n\n")
            }
            "✅ SMS ${lines.size}ක් පෙන්නනවා"
        }
    }

    private fun sendSms(number: String, message: String) {
        if (number.isEmpty() || message.isEmpty()) { toast("Number එකයි message එකයි දෙකම දාන්න"); return }
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        work("SMS යවනවා") { c ->
            c.post("sms/send-sms",
                "<Index>-1</Index><Phones><Phone>${RouterClient.esc(number)}</Phone></Phones><Sca></Sca>" +
                "<Content>${RouterClient.esc(message)}</Content><Length>${message.length}</Length><Reserved>1</Reserved><Date>$date</Date>")
            "✅ SMS එක යැව්වා කියලා router එක කිව්වා"
        }
    }

    private fun refreshWifi() {
        work("Wi-Fi / DNS බලනවා") { c ->
            val basic = try { c.get("wlan/basic-settings") } catch (e: Exception) { "" }
            val dhcp = try { c.get("dhcp/settings") } catch (e: Exception) { "" }
            val ssid = RouterClient.tag(basic, "WifiSsid") ?: "?"
            val dns1 = RouterClient.tag(dhcp, "PrimaryDns") ?: "auto"
            val dns2 = RouterClient.tag(dhcp, "SecondaryDns") ?: "auto"
            val ant = try {
                val a = c.get("device/antenna_settings")
                RouterClient.tag(a, "antenna_type") ?: "?"
            } catch (e: Exception) { "support නෑ" }
            runOnUiThread {
                wifiTv.text = "Wi-Fi නම: $ssid\nDNS: $dns1 / $dns2\nAntenna type: $ant (0=Internal, 1=Ext 1+2, 2=Ext 1, 3=Auto)"
            }
            "✅ Wi-Fi / DNS විස්තර උඩ පෙන්නනවා"
        }
    }

    private fun changeWifi(ssid: String, password: String) {
        if (ssid.isEmpty() && password.isEmpty()) { toast("අලුත් නම හරි password එක හරි දාන්න"); return }
        if (password.isNotEmpty() && password.length < 8) { toast("Wi-Fi password එක අකුරු 8ක්වත් වෙන්න ඕනේ"); return }
        work("Wi-Fi මාරු කරනවා") { c ->
            val notes = mutableListOf<String>()
            if (ssid.isNotEmpty()) {
                c.post("wlan/basic-settings",
                    "<WifiSsid>${RouterClient.esc(ssid)}</WifiSsid><WifiHide>0</WifiHide><WifiRestart>1</WifiRestart>")
                notes.add("නම $ssid වුණා")
            }
            if (password.isNotEmpty()) {
                c.post("wlan/security-settings",
                    "<WifiAuthmode>AUTO</WifiAuthmode><WifiWepKey1></WifiWepKey1>" +
                    "<WifiWpaencryptionmodes>MIX</WifiWpaencryptionmodes><WifiBasicencryptionmodes>WEP128</WifiBasicencryptionmodes>" +
                    "<WifiWpapsk>${RouterClient.esc(password)}</WifiWpapsk><WifiRestart>1</WifiRestart>")
                notes.add("password එක මාරු වුණා")
            }
            "✅ Wi-Fi ${notes.joinToString(", ")}. දැන් අලුත් Wi-Fi එකට phone එක connect කරන්න."
        }
    }

    private fun changeDns(d1: String, d2: String) {
        if (d1.isEmpty()) { toast("Primary DNS එක දාන්න (උදා: 8.8.8.8)"); return }
        work("DNS මාරු කරනවා") { c ->
            val cur = c.get("dhcp/settings")
            fun f(name: String, def: String) = RouterClient.tag(cur, name) ?: def
            c.post("dhcp/settings",
                "<DhcpIPAddress>${f("DhcpIPAddress", "192.168.8.1")}</DhcpIPAddress>" +
                "<DhcpLanNetmask>${f("DhcpLanNetmask", "255.255.255.0")}</DhcpLanNetmask>" +
                "<DhcpStatus>${f("DhcpStatus", "1")}</DhcpStatus>" +
                "<DhcpStartIPAddress>${f("DhcpStartIPAddress", "192.168.8.100")}</DhcpStartIPAddress>" +
                "<DhcpEndIPAddress>${f("DhcpEndIPAddress", "192.168.8.200")}</DhcpEndIPAddress>" +
                "<DhcpLeaseTime>${f("DhcpLeaseTime", "86400")}</DhcpLeaseTime>" +
                "<DnsStatus>1</DnsStatus><PrimaryDns>${RouterClient.esc(d1)}</PrimaryDns>" +
                "<SecondaryDns>${RouterClient.esc(d2)}</SecondaryDns><ShowDnsSetting>1</ShowDnsSetting>")
            "✅ DNS එක $d1 / $d2 වුණා. වැඩ කරන්න device ටික reconnect කරන්න වෙයි."
        }
    }

    // ---------- Scheduled reboot ----------
    private fun rebootPendingIntent(): PendingIntent {
        val intent = Intent(this, RebootReceiver::class.java)
        return PendingIntent.getBroadcast(this, 312, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun scheduleReboot(time: String) {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(time)
        if (m == null) { toast("වෙලාව HH:MM විදියට දාන්න (උදා: 04:30)"); return }
        val hour = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        if (hour > 23 || min > 59) { toast("වෙලාව වැරදියි"); return }
        prefs.edit().putString("rebootTime", time).apply()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, min); set(Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, rebootPendingIntent())
        toast("✅ දිනපතා $time ට router එක reboot වෙන්න schedule කළා (phone එක on එකේ තියෙන්න ඕනේ)")
    }

    private fun cancelReboot() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(rebootPendingIntent())
        prefs.edit().remove("rebootTime").apply()
        toast("✅ Auto reboot schedule එක අයින් කළා")
    }
}

class RebootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("b312", Context.MODE_PRIVATE)
        val ip = prefs.getString("ip", "192.168.8.1")!!
        val user = prefs.getString("user", "admin")!!
        val pass = prefs.getString("pass", "")!!
        val time = prefs.getString("rebootTime", null)
        val pending = goAsync()
        thread {
            try {
                val c = RouterClient(ip)
                c.login(user, pass)
                c.post("device/control", "<Control>1</Control>")
            } catch (e: Exception) { /* router unreachable; try again tomorrow */ }
            // reschedule for tomorrow
            if (time != null) {
                val m = Regex("^(\\d{1,2}):(\\d{2})$").find(time)
                if (m != null) {
                    val cal = Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, m.groupValues[1].toInt())
                        set(Calendar.MINUTE, m.groupValues[2].toInt())
                        set(Calendar.SECOND, 0)
                        add(Calendar.DAY_OF_YEAR, 1)
                    }
                    val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                    val pi = PendingIntent.getBroadcast(context, 312,
                        Intent(context, RebootReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                }
            }
            pending.finish()
        }
    }
}
