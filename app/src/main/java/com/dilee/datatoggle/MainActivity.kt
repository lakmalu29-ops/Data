package com.dilee.datatoggle

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PureBlack = Color(0xFF000000)
private val CardCharcoal = Color(0xFF18181B)
private val BorderSilver = Color(0xFF27272A)
private val AccentSilver = Color(0xFFE4E4E7)
private val MutedText = Color(0xFFA1A1AA)
private val StarYellow = Color(0xFFFACC15)

data class AppItem(
    val packageName: String,
    val label: String,
    val icon: Drawable?
)

class MainActivity : ComponentActivity() {

    private val prefsName = "quick_data_toggle_prefs"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = PureBlack,
                    surface = CardCharcoal,
                    primary = AccentSilver,
                    onBackground = AccentSilver,
                    onSurface = AccentSilver
                )
            ) {
                QuickDataToggleScreen()
            }
        }
    }

    /**
     * Every app the user can open from the launcher, including pre-installed
     * system apps (Facebook, YouTube, etc. on Redmi/HyperOS phones). The
     * original version skipped system apps, so those never showed up.
     */
    private fun loadLaunchableApps(context: Context): List<AppItem> {
        val pm = context.packageManager
        val out = mutableListOf<AppItem>()
        val list = runCatching {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())
        for (app in list) {
            if (app.packageName == context.packageName) continue
            if (pm.getLaunchIntentForPackage(app.packageName) == null) continue
            out.add(
                AppItem(
                    packageName = app.packageName,
                    label = pm.getApplicationLabel(app).toString(),
                    icon = runCatching { pm.getApplicationIcon(app) }.getOrNull()
                )
            )
        }
        return out.sortedBy { it.label.lowercase() }
    }

    private fun getPinnedPkgs(context: Context): Set<String> =
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .getStringSet("pinned_pkgs", emptySet()) ?: emptySet()

    private fun togglePinnedPkg(context: Context, pkg: String): Set<String> {
        val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val next = HashSet(getPinnedPkgs(context))
        if (!next.add(pkg)) next.remove(pkg)
        sp.edit().putStringSet("pinned_pkgs", next).apply()
        return next
    }

    /**
     * A normal app cannot switch another app's mobile data on/off by itself
     * (Android blocks that without root/system rights). The fastest legal
     * route is opening that app's own settings page, where the Mobile Data /
     * Wi-Fi / Background Data toggles live. On Xiaomi/HyperOS the MIUI app
     * manager page shows those toggles directly; elsewhere the standard
     * app-info page is the fallback.
     */
    private fun openAppNetworkDetails(context: Context, pkg: String) {
        val miuiCandidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.appmanager.AppManageActivity"),
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.permissions.AppPermissionsEditorActivity"
            )
        )
        for (cn in miuiCandidates) {
            val intent = Intent().apply {
                component = cn
                putExtra("package_name", pkg)
                putExtra("extra_pkgname", pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }

        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$pkg")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(fallback) }.isSuccess) return

        Toast.makeText(context, "Could not open app settings", Toast.LENGTH_SHORT).show()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun QuickDataToggleScreen() {
        var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
        var pinnedPkgs by remember { mutableStateOf(getPinnedPkgs(this)) }
        var searchQuery by remember { mutableStateOf("") }
        var pinnedOnly by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }

        LaunchedEffect(Unit) {
            allApps = withContext(Dispatchers.IO) { loadLaunchableApps(this@MainActivity) }
            loading = false
        }

        val filtered = remember(allApps, searchQuery, pinnedPkgs, pinnedOnly) {
            val q = searchQuery.trim().lowercase()
            var base = allApps
            if (pinnedOnly) base = base.filter { it.packageName in pinnedPkgs }
            if (q.isNotEmpty()) {
                base = base.filter {
                    it.label.lowercase().contains(q) ||
                        it.packageName.lowercase().contains(q)
                }
            }
            base.sortedWith(
                compareByDescending<AppItem> { it.packageName in pinnedPkgs }
                    .thenBy { it.label.lowercase() }
            )
        }

        Scaffold(
            containerColor = PureBlack,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PureBlack)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "QUICK DATA TOGGLE",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                    Text(
                        "App එකක් tap කරන්න — Mobile Data / Wi-Fi settings එකට කෙලින්ම යනවා. " +
                            "නිතර පාවිච්චි කරන app එක star එකෙන් pin කරන්න.",
                        color = MutedText,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                "Search WhatsApp, YouTube, Facebook...",
                                color = MutedText,
                                fontSize = 14.sp
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, tint = AccentSilver)
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Clear",
                                        tint = AccentSilver
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentSilver,
                            unfocusedBorderColor = BorderSilver,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = Color.White
                        )
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = !pinnedOnly,
                            onClick = { pinnedOnly = false },
                            label = { Text("All apps") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AccentSilver,
                                selectedLabelColor = PureBlack,
                                containerColor = CardCharcoal,
                                labelColor = AccentSilver
                            )
                        )
                        FilterChip(
                            selected = pinnedOnly,
                            onClick = { pinnedOnly = true },
                            label = { Text("Pinned (${pinnedPkgs.size})") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AccentSilver,
                                selectedLabelColor = PureBlack,
                                containerColor = CardCharcoal,
                                labelColor = AccentSilver
                            )
                        )
                        Spacer(Modifier.weight(1f))
                        if (!loading) {
                            Text(
                                "${filtered.size} apps",
                                color = MutedText,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            when {
                loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = AccentSilver)
                    }
                }

                filtered.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (pinnedOnly && searchQuery.isBlank()) {
                                "තවම pin කරපු app එකක් නෑ.\nApp එකක් ළඟ තියෙන star එක tap කරන්න."
                            } else {
                                "ඒ නමට ගැලපෙන app එකක් හම්බවුණේ නෑ."
                            },
                            color = MutedText,
                            fontSize = 14.sp
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 20.dp)
                    ) {
                        items(filtered, key = { it.packageName }) { item ->
                            val isPinned = item.packageName in pinnedPkgs
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(CardCharcoal)
                                    .border(1.dp, BorderSilver, RoundedCornerShape(12.dp))
                                    .clickable {
                                        openAppNetworkDetails(
                                            this@MainActivity,
                                            item.packageName
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (item.icon != null) {
                                    AndroidView(
                                        factory = { ctx ->
                                            ImageView(ctx).apply {
                                                setImageDrawable(item.icon)
                                            }
                                        },
                                        update = { it.setImageDrawable(item.icon) },
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(BorderSilver)
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 12.dp)
                                ) {
                                    Text(
                                        item.label,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        item.packageName,
                                        color = MutedText,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        pinnedPkgs = togglePinnedPkg(
                                            this@MainActivity,
                                            item.packageName
                                        )
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (isPinned) {
                                            Icons.Default.Star
                                        } else {
                                            Icons.Default.StarBorder
                                        },
                                        contentDescription = if (isPinned) "Unpin" else "Pin",
                                        tint = if (isPinned) StarYellow else MutedText
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = "Open",
                                    tint = AccentSilver
                                )
                            }
                        }
                        item {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Note: Android එකෙන් normal app එකකට වෙන app එකක data " +
                                    "කෙලින්ම on/off කරන්න දෙන්නේ නෑ. මේකෙන් කරන්නේ ඒ " +
                                    "app එකේ data settings page එකට ඉක්මනට යන එකයි.",
                                color = MutedText,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
