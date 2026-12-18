package com.dilee.gamebooster

import android.app.ActivityManager
import android.app.GameManager
import android.app.GameState
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToInt

private val PureBlack = Color(0xFF000000)
private val CardCharcoal = Color(0xFF14181D)
private val BorderSilver = Color(0xFF26303A)
private val AccentCyan = Color(0xFF22D3EE)
private val AccentLime = Color(0xFFA3E635)
private val MutedText = Color(0xFF9FB3C8)

private val freeFirePackages = listOf("com.dts.freefireth", "com.dts.freefiremax")

data class DeviceStats(
    val ramUsedPct: Int = 0,
    val ramFreeGb: Double = 0.0,
    val ramTotalGb: Double = 0.0,
    val storageFreeGb: Double = 0.0,
    val batteryPct: Int = 0,
    val batteryTempC: Double = 0.0,
    val refreshHz: Float = 0f,
    val maxRefreshHz: Float = 0f
)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = PureBlack,
                    surface = CardCharcoal,
                    primary = AccentCyan,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                BoosterScreen()
            }
        }
    }

    private fun readStats(): DeviceStats {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val stat = StatFs(Environment.getDataDirectory().path)
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val tempTenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        val modes = display?.supportedModes
        return DeviceStats(
            ramUsedPct = if (mem.totalMem > 0) {
                ((mem.totalMem - mem.availMem) * 100 / mem.totalMem).toInt()
            } else 0,
            ramFreeGb = mem.availMem / 1_073_741_824.0,
            ramTotalGb = mem.totalMem / 1_073_741_824.0,
            storageFreeGb = stat.availableBytes / 1_073_741_824.0,
            batteryPct = if (level >= 0 && scale > 0) level * 100 / scale else 0,
            batteryTempC = tempTenths / 10.0,
            refreshHz = display?.refreshRate ?: 0f,
            maxRefreshHz = modes?.maxOfOrNull { it.refreshRate } ?: 0f
        )
    }

    /**
     * What a normal (non-root) booster can really do: ask Android to kill
     * other apps' background processes, clear this app's cache, request the
     * display's highest refresh rate and sustained-performance mode, and tell
     * Android a game is running (GameState hint). It cannot change hardware,
     * raise GPU clocks, or force-close apps like a system app can.
     */
    private fun runBoost(): String {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val before = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem

        val pm = packageManager
        var killed = 0
        val apps = runCatching {
            pm.getInstalledApplications(0)
        }.getOrDefault(emptyList())
        for (app in apps) {
            if (app.packageName == packageName) continue
            if (app.packageName in freeFirePackages) continue
            if ((app.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
            if (pm.getLaunchIntentForPackage(app.packageName) == null) continue
            runCatching { am.killBackgroundProcesses(app.packageName) }
            killed++
        }

        runCatching { cacheDir.deleteRecursively() }
        runCatching { externalCacheDir?.deleteRecursively() }

        // Highest refresh rate this display supports (120Hz on Redmi Note 13).
        runCatching {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val maxHz = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f
            if (maxHz > 0f) {
                val attrs = window.attributes
                attrs.preferredRefreshRate = maxHz
                window.attributes = attrs
            }
        }
        runCatching { window.setSustainedPerformanceMode(true) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val gm = getSystemService(Context.GAME_SERVICE) as GameManager
                gm.setGameState(GameState(false, GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE))
            }
        }

        val after = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
        val freedMb = ((after - before) / 1_048_576.0).roundToInt()
        return if (freedMb > 0) {
            "BOOST හරි! Background app $killed කට kill request එක යැව්වා, RAM ${freedMb}MB විතර free වුණා."
        } else {
            "BOOST හරි! Background app $killed කට kill request එක යැව්වා. RAM එක Android එක manage කරනවා."
        }
    }

    private fun launchFreeFire() {
        for (pkg in freeFirePackages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                startActivity(intent)
                return
            }
        }
        Toast.makeText(this, "Free Fire install කරලා නෑ වගේ", Toast.LENGTH_SHORT).show()
        runCatching {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=com.dts.freefireth")
                )
            )
        }
    }

    private fun openSettings(action: String, data: Uri? = null) {
        val intent = Intent(action).apply {
            if (data != null) this.data = data
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { startActivity(intent) }.isFailure) {
            Toast.makeText(this, "ඒ settings page එක open කරන්න බැරි වුණා", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGameTurbo() {
        // HyperOS/MIUI Game Turbo lives inside the Security app. Try its known
        // entry points, then fall back to opening Security itself.
        val candidates = listOf(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.gamebooster.ui.GameBoosterMainActivity"
            ),
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.gamebooster.GameBoosterActivity"
            )
        )
        for (cn in candidates) {
            val intent = Intent().apply {
                component = cn
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        val security = packageManager.getLaunchIntentForPackage("com.miui.securitycenter")
        if (security != null) {
            startActivity(security)
            Toast.makeText(
                this,
                "Security app එකේ Game Turbo එක හොයාගන්න",
                Toast.LENGTH_LONG
            ).show()
        } else {
            openSettings(Settings.ACTION_SETTINGS)
        }
    }

    private fun toggleDnd(): String {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            openSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            return "මුලින් Game Booster එකට Do Not Disturb permission එක දෙන්න"
        }
        return if (nm.currentInterruptionFilter ==
            NotificationManager.INTERRUPTION_FILTER_ALL
        ) {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            "Do Not Disturb ON කළා — game එකේදී notification බාධා අඩුයි"
        } else {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            "Do Not Disturb OFF කළා"
        }
    }

    private suspend fun pingTest(): String = withContext(Dispatchers.IO) {
        val times = mutableListOf<Long>()
        repeat(4) {
            val start = System.nanoTime()
            val ok = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("8.8.8.8", 53), 2000)
                }
            }.isSuccess
            if (ok) times.add((System.nanoTime() - start) / 1_000_000)
        }
        if (times.isEmpty()) {
            "Ping: connection එකක් නෑ වගේ"
        } else {
            "Ping: ${times.average().roundToInt()}ms (අඩුම ${times.min()}ms)"
        }
    }

    @Composable
    private fun BoosterScreen() {
        var stats by remember { mutableStateOf(readStats()) }
        var status by remember {
            mutableStateOf("BOOST ඔබලා, ඊට පස්සේ Free Fire open කරන්න.")
        }
        var pingResult by remember { mutableStateOf("") }
        var fpsResult by remember { mutableStateOf("") }
        var fpsTesting by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val prefs = remember {
            getSharedPreferences("game_booster_prefs", Context.MODE_PRIVATE)
        }
        val checklistItems = listOf(
            "Battery Saver OFF කරලා",
            "Phone එක රත් වෙලා නෑ",
            "Storage එකේ ඉඩ තියෙනවා",
            "Free Fire: Graphics Smooth, Frame Rate High",
            "Free Fire: Shadows OFF, Auto-adjust OFF",
            "Game Turbo එකේ Free Fire add කරලා, Performance mode"
        )
        var checks by remember {
            mutableStateOf(
                checklistItems.indices.map { prefs.getBoolean("check_$it", false) }
            )
        }

        LaunchedEffect(Unit) {
            while (true) {
                stats = readStats()
                delay(2000)
            }
        }

        LaunchedEffect(fpsTesting) {
            if (!fpsTesting) return@LaunchedEffect
            var frames = 0
            val start = withFrameNanos { it }
            var now = start
            while (now - start < 3_000_000_000L) {
                now = withFrameNanos { it }
                frames++
            }
            val fps = (frames * 1_000_000_000.0 / (now - start)).roundToInt()
            fpsResult = "Display FPS: $fps (screen refresh එක, game FPS එක නෙවෙයි)"
            fpsTesting = false
        }

        Scaffold(containerColor = PureBlack) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "GAME BOOSTER",
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 24.sp
                )
                Text(
                    "Redmi Note 13 • Free Fire වලට හදපු එකක්. ඇත්තම කියනවා නම් " +
                        "app එකකට hardware වෙනස් කරන්න බෑ — මේකෙන් කරන්නේ " +
                        "background app අඩු කරලා, refresh rate එකයි settings ටිකයි " +
                        "game එකට ගැලපෙන විදියට හදන එකයි.",
                    color = MutedText,
                    fontSize = 12.sp
                )

                CardBox {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatText("RAM", "${stats.ramUsedPct}% used")
                        StatText(
                            "Free RAM",
                            "${"%.1f".format(stats.ramFreeGb)}GB"
                        )
                        StatText(
                            "Storage",
                            "${"%.1f".format(stats.storageFreeGb)}GB free"
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatText("Battery", "${stats.batteryPct}%")
                        StatText(
                            "Temp",
                            "${"%.1f".format(stats.batteryTempC)}°C"
                        )
                        StatText(
                            "Refresh",
                            "${stats.refreshHz.roundToInt()}Hz / " +
                                "${stats.maxRefreshHz.roundToInt()}Hz"
                        )
                    }
                    if (stats.batteryTempC >= 42.0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "⚠ Phone එක රත් වෙලා (${"%.1f".format(stats.batteryTempC)}°C) — " +
                                "ටිකක් නිවෙන්න තියලා play කරන්න, නැත්නම් lag වෙනවා.",
                            color = Color(0xFFFBBF24),
                            fontSize = 12.sp
                        )
                    }
                }

                Button(
                    onClick = {
                        status = runBoost()
                        stats = readStats()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentCyan,
                        contentColor = PureBlack
                    )
                ) {
                    Text(
                        "⚡ BOOST",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 22.sp
                    )
                }
                Text(status, color = AccentLime, fontSize = 13.sp)

                Button(
                    onClick = { launchFreeFire() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentLime,
                        contentColor = PureBlack
                    )
                ) {
                    Text(
                        "🎮 FREE FIRE OPEN කරන්න",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp
                    )
                }

                CardBox {
                    Text(
                        "Quick tools",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { status = toggleDnd() },
                            modifier = Modifier.weight(1f)
                        ) { Text("DND on/off") }
                        OutlinedButton(
                            onClick = { openGameTurbo() },
                            modifier = Modifier.weight(1f)
                        ) { Text("Game Turbo") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                openSettings(Settings.ACTION_DISPLAY_SETTINGS)
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Display 120Hz") }
                        OutlinedButton(
                            onClick = {
                                openSettings(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:com.dts.freefireth")
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("FF app info") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                pingResult = "Ping බලනවා..."
                                scope.launch { pingResult = pingTest() }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Ping test") }
                        OutlinedButton(
                            onClick = {
                                fpsResult = "FPS බලනවා..."
                                fpsTesting = true
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("FPS test") }
                    }
                    if (pingResult.isNotEmpty()) {
                        Text(pingResult, color = AccentCyan, fontSize = 13.sp)
                    }
                    if (fpsResult.isNotEmpty()) {
                        Text(fpsResult, color = AccentCyan, fontSize = 13.sp)
                    }
                }

                CardBox {
                    Text(
                        "Game එකට කලින් checklist එක",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    checklistItems.forEachIndexed { index, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val next = checks.toMutableList()
                                    next[index] = !next[index]
                                    checks = next
                                    prefs.edit()
                                        .putBoolean("check_$index", next[index])
                                        .apply()
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checks[index],
                                onCheckedChange = { value ->
                                    val next = checks.toMutableList()
                                    next[index] = value
                                    checks = next
                                    prefs.edit()
                                        .putBoolean("check_$index", value)
                                        .apply()
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = AccentCyan,
                                    checkmarkColor = PureBlack,
                                    uncheckedColor = MutedText
                                )
                            )
                            Text(item, color = Color.White, fontSize = 13.sp)
                        }
                    }
                }

                CardBox {
                    Text(
                        "Free Fire settings (Redmi Note 13)",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Graphics: Smooth\n" +
                            "Frame Rate: High\n" +
                            "Shadows: OFF\n" +
                            "Auto-adjust graphics: OFF\n\n" +
                            "Sensitivity (starting point එකක් විතරයි):\n" +
                            "General 95 • Red Dot 90 • 2X 82\n" +
                            "4X 72 • Sniper 55 • Free Look 75\n\n" +
                            "⚠ GFX tool / game එක modify කරන app පාවිච්චි කරන්න එපා — " +
                            "Garena account එක permanent ban වෙන්න පුළුවන්.",
                        color = MutedText,
                        fontSize = 13.sp
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    @Composable
    private fun CardBox(content: @Composable () -> Unit) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardCharcoal)
                .border(1.dp, BorderSilver, RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            content()
        }
    }

    @Composable
    private fun StatText(label: String, value: String) {
        Column {
            Text(label, color = MutedText, fontSize = 11.sp)
            Text(
                value,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }
    }
}
