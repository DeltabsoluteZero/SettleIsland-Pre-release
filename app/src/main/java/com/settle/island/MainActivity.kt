package com.settle.island

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var sp: SharedPreferences
    private var tick by mutableStateOf(0)
    private var resetTick by mutableStateOf(0)
    private var preview by mutableStateOf(false)
    private var dragMode by mutableStateOf(false)
    private var showAppFilterDialog by mutableStateOf(false)
    private var showContactRulesDialog by mutableStateOf(false)
    private var showImportBackupDialog by mutableStateOf(false)

    // Update scanner state
    private var scanningUpdate by mutableStateOf(false)
    private var downloadingUpdate by mutableStateOf(false)
    private var downloadPct by mutableStateOf(0)
    private var updateResult by mutableStateOf<UpdateChecker.UpdateResult?>(null)
    private var updateError by mutableStateOf<String?>(null)

    private val spSyncListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "x" || key == "y" || key == "size") {
            resetTick++
        }
    }

    private companion object {
        const val REQ_FONT_FILE = 401
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        sp = Prefs.sp(this)
        sp.edit().putBoolean("preview", false).putBoolean("dragMode", false).apply()
        if (sp.getBoolean("autoScanUpdates", true)) {
            scanUpdates(silent = true)
        }
        setContent { App() }
    }

    override fun onStart() {
        super.onStart()
        sp.registerOnSharedPreferenceChangeListener(spSyncListener)
        sp.edit().putBoolean("preview", preview).putBoolean("dragMode", dragMode).apply()
    }

    override fun onStop() {
        super.onStop()
        sp.unregisterOnSharedPreferenceChangeListener(spSyncListener)
        dragMode = false
        sp.edit().putBoolean("preview", false).putBoolean("dragMode", false).apply()
    }

    override fun onResume() { super.onResume(); tick++ }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FONT_FILE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            importFontFile(uri)
        }
    }

    private fun importFontFile(uri: Uri) {
        try {
            var fileName = "custom_font.ttf"
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    fileName = cursor.getString(idx) ?: fileName
                }
            }
            val dest = File(filesDir, "custom_font.ttf")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            sp.edit()
                .putString("font", "custom")
                .putString("customFontName", fileName)
                .putLong("customFontRev", System.currentTimeMillis())
                .apply()
            resetTick++
            Toast.makeText(this, "Imported font: $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to load font: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun scanUpdates(silent: Boolean = false) {
        if (scanningUpdate) return
        scanningUpdate = true
        updateError = null
        Thread {
            try {
                val res = UpdateChecker.scan(this)
                runOnUiThread {
                    scanningUpdate = false
                    updateResult = res
                    if (!silent && !res.hasUpdate) {
                        Toast.makeText(this, "You're up to date (${res.latestVersion})", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    scanningUpdate = false
                    updateError = e.message ?: "Network error"
                    if (!silent) Toast.makeText(this, "Update scan failed", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun installApkUpdate(url: String, sha: String) {
        if (downloadingUpdate) return
        downloadingUpdate = true
        downloadPct = 0
        Thread {
            try {
                UpdateChecker.downloadAndInstallApk(this, url) { pct ->
                    runOnUiThread { downloadPct = pct }
                }
                UpdateChecker.markInstalled(this, sha)
                runOnUiThread {
                    downloadingUpdate = false
                    Toast.makeText(this, "Installer opened", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    downloadingUpdate = false
                    Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun sendTestNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        val chId = "settle_island_test"
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(chId, "Test Alerts", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val firstRule = Prefs.readContactRules(sp).firstOrNull()
        val senderTitle = firstRule?.senderMatch ?: "Alex"
        val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(this, chId) else android.app.Notification.Builder(this)
        val notif = b
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(senderTitle)
            .setContentText("Yo! SettleIsland particle burst + custom sender tag working smoothly!")
            .build()
        nm.notify(9091, notif)
    }

    // ---- preference-backed Compose state -------------------------------------------------
    @Composable private fun bool(k: String, d: Boolean): Pair<Boolean, (Boolean) -> Unit> {
        var v by remember(k, resetTick) { mutableStateOf(sp.getBoolean(k, d)) }
        return v to { x: Boolean -> v = x; sp.edit().putBoolean(k, x).apply() }
    }
    @Composable private fun str(k: String, d: String): Pair<String, (String) -> Unit> {
        var v by remember(k, resetTick) { mutableStateOf(sp.getString(k, d) ?: d) }
        return v to { x: String -> v = x; sp.edit().putString(k, x).apply() }
    }
    @Composable private fun flt(k: String, d: Float): Pair<Float, (Float) -> Unit> {
        var v by remember(k, resetTick) { mutableStateOf(sp.getFloat(k, d)) }
        return v to { x: Float -> v = x; sp.edit().putFloat(k, x).apply() }
    }

    // ---- screen --------------------------------------------------------------------------
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun App() {
        val dark = isSystemInDarkTheme()
        val scheme = when {
            Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            dark -> darkColorScheme()
            else -> lightColorScheme()
        }
        MaterialTheme(colorScheme = scheme) {
            val sb = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
            Scaffold(
                modifier = Modifier.nestedScroll(sb.nestedScrollConnection),
                topBar = { LargeTopAppBar(title = { Text("SettleIsland") }, scrollBehavior = sb) }
            ) { pad ->
                Column(
                    Modifier
                        .padding(pad)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HeroCard()
                    UpdateCard()
                    SetupCard()
                    PresetsAndBackupCard()
                    LookCard()
                    FontCard()
                    TelemetryAndNotifCard()
                    StyleCard()
                    BehaviorCard()
                    GestureCard()
                    OutlinedButton(
                        onClick = {
                            Prefs.reset(this@MainActivity)
                            resetTick++
                            Toast.makeText(this@MainActivity, "Settings reset to defaults", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Reset all settings to defaults", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
            if (showAppFilterDialog) {
                AppFilterDialog(onDismiss = { showAppFilterDialog = false })
            }
            if (showContactRulesDialog) {
                ContactRulesDialog(onDismiss = { showContactRulesDialog = false })
            }
            if (showImportBackupDialog) {
                ImportBackupDialog(onDismiss = { showImportBackupDialog = false })
            }
        }
    }

    @Composable private fun ContactRulesDialog(onDismiss: () -> Unit) {
        var rules by remember(resetTick) { mutableStateOf(Prefs.readContactRules(sp)) }
        var senderInput by remember { mutableStateOf("") }
        var tagInput by remember { mutableStateOf("") }
        var colorInput by remember { mutableStateOf("gold") }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Custom Contact Alerts") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "When someone texts you, SettleIsland checks the sender name and adds your custom text badge & color.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = senderInput,
                        onValueChange = { senderInput = it },
                        singleLine = true,
                        label = { Text("Person's name (e.g. Alex, Mom)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tagInput,
                        onValueChange = { tagInput = it },
                        singleLine = true,
                        label = { Text("Custom text tag (e.g. VIP TEXT!)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    AccentChips(colorInput) { colorInput = it }
                    FilledTonalButton(
                        onClick = {
                            if (senderInput.isNotBlank()) {
                                val updated = rules + Prefs.ContactRule(senderInput.trim(), tagInput.trim().ifEmpty { "VIP" }, colorInput)
                                rules = updated
                                Prefs.saveContactRules(this@MainActivity, updated)
                                senderInput = ""
                                tagInput = ""
                                resetTick++
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Add Contact Rule")
                    }
                    if (rules.isNotEmpty()) {
                        HorizontalDivider()
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(rules) { rule ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(rule.senderMatch, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "Tag: \"${rule.customTag}\" • ${rule.colorKey}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    TextButton(onClick = {
                                        val updated = rules.filterNot { it == rule }
                                        rules = updated
                                        Prefs.saveContactRules(this@MainActivity, updated)
                                        resetTick++
                                    }) {
                                        Text("Remove")
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        )
    }

    @Composable private fun ImportBackupDialog(onDismiss: () -> Unit) {
        var jsonText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Import Settings JSON") },
            text = {
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = { jsonText = it },
                    placeholder = { Text("Paste exported JSON here...") },
                    modifier = Modifier.fillMaxWidth().height(160.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (Prefs.importJson(this@MainActivity, jsonText)) {
                        resetTick++
                        Toast.makeText(this@MainActivity, "Settings restored!", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    } else {
                        Toast.makeText(this@MainActivity, "Invalid JSON format", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        )
    }

    @Composable private fun AppFilterDialog(onDismiss: () -> Unit) {
        var query by remember { mutableStateOf("") }
        var installed by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
        var blocked by remember(resetTick) {
            mutableStateOf((sp.getStringSet("blockedApps", emptySet()) ?: emptySet()).toSet())
        }

        LaunchedEffect(Unit) {
            Thread {
                val pm = packageManager
                val list = pm.getInstalledApplications(0)
                    .filter { it.packageName != packageName && ((it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 || pm.getLaunchIntentForPackage(it.packageName) != null) }
                    .map { pm.getApplicationLabel(it).toString() to it.packageName }
                    .sortedBy { it.first.lowercase() }
                runOnUiThread { installed = list }
            }.start()
        }

        val filtered = remember(installed, query) {
            val all = installed ?: emptyList()
            val q = query.trim().lowercase()
            if (q.isEmpty()) all else all.filter { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Muted Apps (${blocked.size})") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text("Search apps...") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (installed == null) {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(filtered, key = { it.second }) { (label, pkg) ->
                                val isMuted = blocked.contains(pkg)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val next = if (isMuted) blocked - pkg else blocked + pkg
                                            blocked = next
                                            sp.edit().putStringSet("blockedApps", next).apply()
                                            resetTick++
                                        }
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Checkbox(checked = isMuted, onCheckedChange = null)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("Done") }
            },
            dismissButton = {
                if (blocked.isNotEmpty()) {
                    TextButton(onClick = {
                        blocked = emptySet()
                        sp.edit().putStringSet("blockedApps", emptySet()).apply()
                        resetTick++
                    }) {
                        Text("Unmute all")
                    }
                }
            }
        )
    }

    @Composable private fun HeroCard() {
        val (enabled, setEnabled) = bool("enabled", true)
        val t = tick
        val route = remember(t) { DeviceTelemetry.currentRoute(this) }
        val bat = remember(t) { DeviceTelemetry.batteryInfo(this) }
        val codecTag = if (route.kind == "bt" && route.codec.isNotEmpty()) " [${route.codec}]" else ""
        val btBatTag = if (route.kind == "bt" && route.btBatteryPct in 0..100) " • 🎧${route.btBatteryPct}%" else ""

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            if (enabled) "Dynamic Island Active" else "Dynamic Island Paused",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            "Output: ${route.name}$codecTag$btBatTag (${route.volumePct}%) • Phone ${bat.first}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    Switch(checked = enabled, onCheckedChange = {
                        setEnabled(it)
                        SettleTileService.requestSync(this@MainActivity)
                    })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            preview = !preview
                            sp.edit().putBoolean("preview", preview).apply()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (preview) "Hide preview" else "Live preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { sendTestNotification() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Test alert + particles", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    @Composable private fun PresetsAndBackupCard() {
        Section("Theme Presets & Backup") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val presets = listOf(
                    "glass" to "Liquid Glass",
                    "cyber" to "Cyber Neon",
                    "apple" to "Apple Stock",
                    "oled" to "Minimal OLED"
                )
                presets.forEach { (key, label) ->
                    FilledTonalButton(onClick = {
                        Prefs.applyPreset(this@MainActivity, key)
                        resetTick++
                        Toast.makeText(this@MainActivity, "Applied $label preset", Toast.LENGTH_SHORT).show()
                    }) {
                        Text(label, maxLines = 1, softWrap = false)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val json = Prefs.exportJson(this@MainActivity)
                        val cm = getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("SettleIsland Backup", json))
                        Toast.makeText(this@MainActivity, "Settings JSON copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Export JSON", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = { showImportBackupDialog = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Import JSON", maxLines = 1, softWrap = false)
                }
            }
        }
    }

    @Composable private fun UpdateCard() {
        val (autoScan, setAutoScan) = bool("autoScanUpdates", true)
        val res = updateResult
        Section("App Updates") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        when {
                            res?.hasUpdate == true -> "Update available: ${res.latestVersion}"
                            res != null -> "Up to date (${res.latestVersion})"
                            else -> "GitHub OTA Scanner"
                        },
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        updateError ?: res?.notes ?: "Scans DeltabsoluteZero/SettleIsland-Pre-release for new builds",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 6
                    )
                }
                FilledTonalButton(
                    onClick = { scanUpdates(silent = false) },
                    enabled = !scanningUpdate && !downloadingUpdate
                ) {
                    Text(if (scanningUpdate) "Scanning..." else "Scan update", maxLines = 1, softWrap = false)
                }
            }
            if (downloadingUpdate) {
                LinearProgressIndicator(
                    progress = { downloadPct / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Downloading APK... $downloadPct%", style = MaterialTheme.typography.bodySmall)
            }
            if (res != null && res.hasUpdate) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (res.apkDownloadUrl != null) {
                        Button(
                            onClick = { installApkUpdate(res.apkDownloadUrl, res.latestSha) },
                            enabled = !downloadingUpdate
                        ) {
                            Text("Download & Install APK", maxLines = 1, softWrap = false)
                        }
                    }
                    OutlinedButton(onClick = {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(res.htmlUrl)))
                        UpdateChecker.markInstalled(this@MainActivity, res.latestSha)
                    }) {
                        Text(if (res.apkDownloadUrl != null) "View release" else "Open GitHub build", maxLines = 1, softWrap = false)
                    }
                }
            }
            SwitchRow("Auto-scan on startup", "Check for new updates when opening SettleIsland", autoScan, setAutoScan)
        }
    }

    @Composable private fun SetupCard() {
        val t = tick
        val ov = remember(t) { Settings.canDrawOverlays(this) }
        val nl = remember(t) { Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true }
        val au = remember(t) { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        val bt = remember(t) {
            if (Build.VERSION.SDK_INT >= 31) checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            else true
        }
        Section("Permissions") {
            StatusRow("Display over other apps", ov, "Allow") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            StatusRow("Notification access (media & alerts)", nl, "Allow") {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            StatusRow("Microphone beat sync (real-time FFT)", au, "Allow") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }
            StatusRow("Bluetooth device, battery & codec info (optional)", bt, "Allow") {
                if (Build.VERSION.SDK_INT >= 31) {
                    requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2)
                }
            }
        }
    }

    @Composable private fun LookCard() {
        val t = tick
        val au = remember(t) { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        val (viz, setViz) = str("viz", "bars")
        val (vizGain, setVizGain) = flt("vizGain", 100f)
        val (accent, setAccent) = str("accent", "art")
        val (bg, setBg) = str("bg", "transparent")
        val (notifParticles, setNotifParticles) = str("notifParticles", "sparks")
        val (glow, setGlow) = flt("glow", 100f)
        val (movingGradient, setMovingGradient) = bool("movingGradient", true)
        val (borderBeam, setBorderBeam) = bool("borderBeam", false)
        val (showAlbumArt, setShowAlbumArt) = bool("showAlbumArt", true)
        val (spinArt, setSpinArt) = bool("spinArt", false)
        val (showVizCompact, setShowVizCompact) = bool("showVizCompact", true)
        val (perAppProfiles, setPerAppProfiles) = bool("perAppProfiles", true)
        val (autoDimNight, setAutoDimNight) = bool("autoDimNight", true)
        val (burnInShift, setBurnInShift) = bool("burnInShift", true)

        Section("Look & Transparency") {
            Text("Surface style", style = MaterialTheme.typography.labelLarge)
            Chips(
                listOf(
                    "transparent" to "Transparent",
                    "glass" to "Liquid Glass",
                    "black" to "Pure black",
                    "tint" to "Tinted",
                    "neon" to "Neon"
                ),
                bg, setBg
            )
            Text("Notification particle burst", style = MaterialTheme.typography.labelLarge)
            Chips(
                listOf("sparks" to "Sparks", "stars" to "Stars", "confetti" to "Confetti", "off" to "Off",
        "pixel_boom" to "Pixelated Boom"
    ),
                notifParticles, setNotifParticles
            )
            Text("Visualizer", style = MaterialTheme.typography.labelLarge)
            Chips(
                listOf("bars" to "Bars", "wave" to "Wave", "dots" to "Dots", "ring" to "Pulse Ring"),
                viz, setViz
            )
            if (!au) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Grant Microphone permission to sync visualizer to live audio",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    FilledTonalButton(onClick = {
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                    }) {
                        Text("Sync now", maxLines = 1, softWrap = false)
                    }
                }
            } else {
                Text(
                    "Audio sync: Active (real-time FFT + AGC)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            SliderRow("Visualizer sensitivity", vizGain, 50f..200f, "%", setVizGain)
            Text("Accent color", style = MaterialTheme.typography.labelLarge)
            AccentChips(accent, setAccent)
            SwitchRow("Moving gradient color", "Diagonal Left to Bottom-Right flowing gradient", movingGradient, setMovingGradient)
            SwitchRow("Orbiting border beam", "Animated comet light trail orbiting around the pill border", borderBeam, setBorderBeam)
            SliderRow("Border glow intensity", glow, 0f..150f, "%", setGlow)
            SwitchRow("Show album art cover", "Display album artwork thumbnail inside the island", showAlbumArt, setShowAlbumArt)
            if (showAlbumArt) {
                SwitchRow("Spinning vinyl art", "Rotates album cover like a disc while playing", spinArt, setSpinArt)
            }
            SwitchRow("Compact visualizer", "Show mini equalizer when island is collapsed", showVizCompact, setShowVizCompact)
            SwitchRow("Per-app color profiles", "Auto-adapt accent colors for Spotify, YouTube & SoundCloud", perAppProfiles, setPerAppProfiles)
            SwitchRow("Night & battery auto-dim", "Softens glow brightness in dark mode or battery saver", autoDimNight, setAutoDimNight)
            SwitchRow("AMOLED burn-in shift", "Subtle 1px periodic shift to protect OLED displays", burnInShift, setBurnInShift)
        }
    }

    @Composable private fun FontCard() {
        val (font, setFont) = str("font", "default")
        val customName = remember(resetTick) { sp.getString("customFontName", "") ?: "" }
        Section("Typography & Custom Font") {
            Text("Built-in fonts", style = MaterialTheme.typography.labelLarge)
            Chips(
                listOf(
                    "default" to "System",
                    "mono" to "Monospace",
                    "serif" to "Serif",
                    "light" to "Light",
                    "condensed" to "Condensed",
                    "custom" to "Custom File"
                ),
                font
            ) { chosen ->
                if (chosen == "custom" && !File(filesDir, "custom_font.ttf").exists()) {
                    openFontPicker()
                } else {
                    setFont(chosen)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { openFontPicker() }) {
                    Text("Import .ttf / .otf", maxLines = 1, softWrap = false)
                }
                Text(
                    if (customName.isNotEmpty()) customName else "No custom file loaded",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun openFontPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQ_FONT_FILE)
    }

    @Composable private fun TelemetryAndNotifCard() {
        val (showDeviceBadge, setShowDeviceBadge) = bool("showDeviceBadge", true)
        val (showFpsPill, setShowFpsPill) = bool("showFpsPill", false)
        val (showNetSpeed, setShowNetSpeed) = bool("showNetSpeed", false)
        val (showBattery, setShowBattery) = bool("showBattery", true)
        val (privacyDots, setPrivacyDots) = bool("privacyDots", true)
        val (flashlightPill, setFlashlightPill) = bool("flashlightPill", true)
        val (builtInTimer, setBuiltInTimer) = bool("builtInTimer", true)
        val (systemPills, setSystemPills) = bool("systemPills", true)
        val (chronometerPill, setChronometerPill) = bool("chronometerPill", true)
        val (navAndCallPills, setNavAndCallPills) = bool("navAndCallPills", true)
        val (notifEnabled, setNotifEnabled) = bool("notifEnabled", true)
        val (notifDuration, setNotifDuration) = flt("notifDuration", 4f)
        val mutedCount = remember(resetTick) { (sp.getStringSet("blockedApps", emptySet()) ?: emptySet()).size }
        val contactRuleCount = remember(resetTick) { Prefs.readContactRules(sp).size }

        Section("Live Activities, Telemetry & Alerts") {
            SwitchRow("Listening device, codec & earbud %", "Show Bluetooth/Headphones, codec, headset battery & volume", showDeviceBadge, setShowDeviceBadge)
            SwitchRow("Live FPS tracker", "Show real-time screen FPS in island (even when idle)", showFpsPill, setShowFpsPill)
            SwitchRow("Live network speed", "Show real-time download/upload speed (↓KB/s or MB/s)", showNetSpeed, setShowNetSpeed)
            SwitchRow("Phone battery percentage", "Display phone battery % next to audio output", showBattery, setShowBattery)
            SwitchRow("Mic & camera privacy dots", "Show green/orange indicator dot when camera or mic is active", privacyDots, setPrivacyDots)
            SwitchRow("Flashlight toggle pill", "Pop a quick Turn-Off pill whenever the torch is turned on", flashlightPill, setFlashlightPill)
            SwitchRow("Built-in focus stopwatch", "Tap the idle island to start/pause a focus timer", builtInTimer, setBuiltInTimer)
            SwitchRow("Turn-by-turn navigation & calls", "Show Google Maps/Waze directions and active call timers", navAndCallPills, setNavAndCallPills)
            SwitchRow("Charging & ringer alerts", "Pop open a pill on charger plug-in or silent/vibrate switch", systemPills, setSystemPills)
            SwitchRow("Timers, download ring & split pill", "Show Clock timers, download progress & liquid split bubble", chronometerPill, setChronometerPill)
            SwitchRow("Incoming notifications", "Pop open a banner with particle burst, actions & inline reply", notifEnabled, setNotifEnabled)
            if (notifEnabled) {
                SliderRow("Notification duration", notifDuration, 2f..10f, "s", setNotifDuration)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Custom contact alerts")
                        Text(
                            if (contactRuleCount == 0) "Add custom tag & color when specific people text you" else "$contactRuleCount person rule(s) active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(onClick = { showContactRulesDialog = true }) {
                        Text("Customize", maxLines = 1, softWrap = false)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Per-app notification filter")
                        Text(
                            if (mutedCount == 0) "All apps allowed" else "$mutedCount app(s) muted",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(onClick = { showAppFilterDialog = true }) {
                        Text("Manage apps", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }

    @Composable private fun StyleCard() {
        val (shape, setShape) = str("shape", "float")
        val (x, setX) = flt("x", 0f)
        val (y, setY) = flt("y", 8f)
        val (size, setSize) = flt("size", 100f)
        val (gap, setGap) = flt("gap", 30f)
        val sh = Prefs.Shape.of(shape)
        Section("Cutout & Position") {
            Chips(Prefs.Shape.values().map { it.key to it.label }, shape) { setShape(it); setGap(Prefs.Shape.of(it).gap) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { detect(setShape, setX, setY, setGap, size) }) {
                    Text("Auto-detect cutout", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = { setX(0f); setY(8f); setSize(100f); setGap(sh.gap) }) {
                    Text("Center", maxLines = 1, softWrap = false)
                }
            }
            SwitchRow("Drag & pinch on screen", "Physically drag the island with your finger and pinch to scale", dragMode) {
                dragMode = it
                sp.edit().putBoolean("dragMode", it).apply()
            }
            SwitchRow("Preview island", "Keep demo card open while adjusting sliders", preview) {
                preview = it; sp.edit().putBoolean("preview", it).apply()
            }
            SliderRow("Horizontal offset", x, -200f..200f, "dp", setX)
            if (!sh.attached) SliderRow("Top margin", y, 0f..80f, "dp", setY)
            if (sh.gap > 0f) SliderRow("Camera gap width", gap, 10f..140f, "dp", setGap)
            SliderRow("Island scale", size, 70f..140f, "%", setSize)
        }
    }

    @Composable private fun BehaviorCard() {
        val (peek, setPeek) = bool("peek", true)
        val (haptics, setHaptics) = bool("haptics", true)
        val (paused, setPaused) = bool("paused", true)
        val (hideLandscape, setHideLandscape) = bool("hideLandscape", true)
        val (hideLockscreen, setHideLockscreen) = bool("hideLockscreen", false)
        val (outsideCollapse, setOutsideCollapse) = bool("outsideCollapse", true)
        val (remainingTime, setRemainingTime) = bool("remainingTime", false)
        val (collapse, setCollapse) = flt("collapse", 4f)
        val (hideAfter, setHideAfter) = flt("hideAfter", 0f)
        Section("Behavior") {
            SwitchRow("Peek on song change", "Expands briefly whenever a new track starts", peek, setPeek)
            SwitchRow("Haptic feedback", "Crisp vibration on taps, swipes, and scrubbing", haptics, setHaptics)
            SwitchRow("Hide in landscape", "Auto-hide during fullscreen videos or games", hideLandscape, setHideLandscape)
            SwitchRow("Hide on lockscreen", "Automatically hide the island while locked", hideLockscreen, setHideLockscreen)
            SwitchRow("Tap outside to collapse", "Close expanded player when tapping elsewhere", outsideCollapse, setOutsideCollapse)
            SwitchRow("Show remaining time", "Display countdown (-2:14) instead of total length", remainingTime, setRemainingTime)
            SwitchRow("Stay while paused", "Keep the pill visible when playback is paused", paused, setPaused)
            SliderRow("Auto-collapse timer", collapse, 2f..10f, "s", setCollapse)
            if (paused) SliderRow("Hide after pause (0 = never)", hideAfter, 0f..120f, "s", setHideAfter)
        }
    }

    @Composable private fun GestureCard() {
        Section("Gestures & Shortcuts") {
            Text(
                "• Tap pill: expand/collapse (or start/pause focus stopwatch when idle)\n" +
                "• Drag progress bar: scrub to any part of the song\n" +
                "• Double-tap left / right in card: seek -10s / +10s\n" +
                "• Drag vertically on right edge: adjust media volume\n" +
                "• Tap ≡ button in expanded player: toggle lyrics / track info drawer\n" +
                "• Tap top-right app icon badge: switch active media player\n" +
                "• Swipe left / right: next/previous track (or reset focus stopwatch)\n" +
                "• Tap Reply chip on message: inline quick-reply without leaving app\n" +
                "• Quick Settings tile: toggle SettleIsland from status bar",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    // ---- cutout auto-detect (Android 11+) ------------------------------------------------
    private fun detect(setShape: (String) -> Unit, setX: (Float) -> Unit, setY: (Float) -> Unit, setGap: (Float) -> Unit, size: Float) {
        val d = resources.displayMetrics.density
        val r = if (Build.VERSION.SDK_INT >= 30) {
            val m = windowManager.currentWindowMetrics
            m.windowInsets.displayCutout?.boundingRectTop?.takeIf { !it.isEmpty }
                ?.let { Triple(it.exactCenterX() - m.bounds.width() / 2f, it.exactCenterY(), it.width().toFloat()) }
        } else null
        if (r == null) {
            setShape("float"); setX(0f); setY(8f); setGap(0f)
            Toast.makeText(this, "No camera cutout found. Using floating pill.", Toast.LENGTH_LONG).show()
            return
        }
        val wd = r.third / d
        val k = if (wd < 44f) "punch" else if (wd < 110f) "drop" else "notch"
        val s = Prefs.Shape.of(k)
        setShape(k); setX(r.first / d); setGap((wd + 8f).coerceIn(10f, 140f))
        setY((r.second / d - s.ch * size / 100f / 2f).coerceIn(0f, 80f))
        Toast.makeText(this, "Detected: ${s.label}", Toast.LENGTH_SHORT).show()
    }
}

// ---- reusable Material 3 pieces ----------------------------------------------------------
@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(label)
            Text(
                if (ok) "Granted" else "Needed", style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
        if (!ok) FilledTonalButton(onClick = onClick) { Text(action, maxLines = 1, softWrap = false) }
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, value: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { set(!value) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = value, onCheckedChange = set)
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, unit: String, set: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f))
            Text("${value.roundToInt()}$unit", color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = set, valueRange = range)
    }
}

@Composable
private fun Chips(options: List<Pair<String, String>>, selected: String, set: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (k, l) -> FilterChip(selected = selected == k, onClick = { set(k) }, label = { Text(l, maxLines = 1, softWrap = false) }) }
    }
}

@Composable
private fun AccentChips(selected: String, set: (String) -> Unit) {
    val options = listOf(
        Triple("art", "Album art", null),
        Triple("violet", "Violet", Color(0xFF7C5CFF)),
        Triple("mint", "Mint", Color(0xFF3DDC97)),
        Triple("coral", "Coral", Color(0xFFFF6B6B)),
        Triple("sky", "Sky", Color(0xFF4DABF7)),
        Triple("gold", "Gold", Color(0xFFFFD43B)),
        Triple("crimson", "Crimson", Color(0xFFFF4D6D)),
        Triple("white", "White", Color.White)
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (k, label, swatch) ->
            FilterChip(
                selected = selected == k,
                onClick = { set(k) },
                label = { Text(label, maxLines = 1, softWrap = false) },
                leadingIcon = if (swatch != null) {
                    {
                        Box(
                            Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(swatch)
                        )
                    }
                } else null
            )
        }
    }
}
