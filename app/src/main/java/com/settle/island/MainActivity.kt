package com.settle.island

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var sp: SharedPreferences
    private var tick by mutableStateOf(0)
    private var resetTick by mutableStateOf(0)
    private var preview by mutableStateOf(false)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        sp = Prefs.sp(this)
        sp.edit().putBoolean("preview", false).apply()
        setContent { App() }
    }

    override fun onStart() { super.onStart(); sp.edit().putBoolean("preview", preview).apply() }
    override fun onStop() { super.onStop(); sp.edit().putBoolean("preview", false).apply() }
    override fun onResume() { super.onResume(); tick++ }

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
                    SetupCard()
                    StyleCard()
                    LookCard()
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
                        Text("Reset all settings to defaults")
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    @Composable private fun HeroCard() {
        val (enabled, setEnabled) = bool("enabled", true)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (enabled) "Dynamic Island Active" else "Dynamic Island Paused",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            "Live media pill with spring physics & gestures",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                    Switch(checked = enabled, onCheckedChange = setEnabled)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            preview = !preview
                            sp.edit().putBoolean("preview", preview).apply()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (preview) "Hide preview" else "Live preview")
                    }
                }
            }
        }
    }

    @Composable private fun SetupCard() {
        val t = tick
        val ov = remember(t) { Settings.canDrawOverlays(this) }
        val nl = remember(t) { Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true }
        val au = remember(t) { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        Section("Permissions") {
            if (ov && nl) Text("All required permissions granted. Play music in any app to see the island.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            StatusRow("Display over other apps", ov, "Allow") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            StatusRow("Notification access (reads current song)", nl, "Allow") {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            StatusRow("Microphone beat sync (optional)", au, "Allow") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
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
            Text("Match your front camera cutout, then fine-tune with the sliders.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Chips(Prefs.Shape.values().map { it.key to it.label }, shape) { setShape(it); setGap(Prefs.Shape.of(it).gap) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { detect(setShape, setX, setY, setGap, size) }) { Text("Auto-detect cutout") }
                OutlinedButton(onClick = { setX(0f); setY(8f); setSize(100f); setGap(sh.gap) }) { Text("Center") }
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

    @Composable private fun LookCard() {
        val (viz, setViz) = str("viz", "bars")
        val (accent, setAccent) = str("accent", "art")
        val (bg, setBg) = str("bg", "glass")
        val (glow, setGlow) = flt("glow", 100f)
        val (spinArt, setSpinArt) = bool("spinArt", false)
        val (showVizCompact, setShowVizCompact) = bool("showVizCompact", true)
        Section("Look & Style") {
            Text("Surface style", style = MaterialTheme.typography.labelLarge)
            Chips(
                listOf("glass" to "Liquid Glass", "black" to "Pure black", "tint" to "Tinted", "neon" to "Neon"),
                bg, setBg
            )
            Text("Visualizer", style = MaterialTheme.typography.labelLarge)
            Chips(
                listOf("bars" to "Bars", "wave" to "Wave", "dots" to "Dots", "ring" to "Pulse Ring"),
                viz, setViz
            )
            Text("Accent color", style = MaterialTheme.typography.labelLarge)
            AccentChips(accent, setAccent)
            SliderRow("Border glow intensity", glow, 0f..150f, "%", setGlow)
            SwitchRow("Spinning vinyl art", "Rotates album cover like a disc while playing", spinArt, setSpinArt)
            SwitchRow("Compact visualizer", "Show mini equalizer when island is collapsed", showVizCompact, setShowVizCompact)
        }
    }

    @Composable private fun BehaviorCard() {
        val (peek, setPeek) = bool("peek", true)
        val (haptics, setHaptics) = bool("haptics", true)
        val (paused, setPaused) = bool("paused", true)
        val (hideLandscape, setHideLandscape) = bool("hideLandscape", true)
        val (outsideCollapse, setOutsideCollapse) = bool("outsideCollapse", true)
        val (remainingTime, setRemainingTime) = bool("remainingTime", false)
        val (collapse, setCollapse) = flt("collapse", 4f)
        val (hideAfter, setHideAfter) = flt("hideAfter", 0f)
        Section("Behavior") {
            SwitchRow("Peek on song change", "Expands briefly whenever a new track starts", peek, setPeek)
            SwitchRow("Haptic feedback", "Crisp vibration on taps, swipes, and scrubbing", haptics, setHaptics)
            SwitchRow("Hide in landscape", "Auto-hide during fullscreen videos or games", hideLandscape, setHideLandscape)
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
                "• Tap pill: expand or collapse\n" +
                "• Swipe left / right: next or previous track\n" +
                "• Swipe down / up: expand or collapse\n" +
                "• Tap album art or long-press: open music app\n" +
                "• Tap right timestamp: toggle remaining / total time",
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
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(
                if (ok) "Granted" else "Needed", style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
        if (!ok) FilledTonalButton(onClick = onClick) { Text(action) }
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
        options.forEach { (k, l) -> FilterChip(selected = selected == k, onClick = { set(k) }, label = { Text(l) }) }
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
                label = { Text(label) },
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
