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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var sp: SharedPreferences
    private var tick by mutableStateOf(0)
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
        var v by remember { mutableStateOf(sp.getBoolean(k, d)) }
        return v to { x: Boolean -> v = x; sp.edit().putBoolean(k, x).apply() }
    }
    @Composable private fun str(k: String, d: String): Pair<String, (String) -> Unit> {
        var v by remember { mutableStateOf(sp.getString(k, d) ?: d) }
        return v to { x: String -> v = x; sp.edit().putString(k, x).apply() }
    }
    @Composable private fun flt(k: String, d: Float): Pair<Float, (Float) -> Unit> {
        var v by remember { mutableStateOf(sp.getFloat(k, d)) }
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
                    Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SetupCard(); StyleCard(); LookCard(); BehaviorCard(); GestureCard()
                }
            }
        }
    }

    @Composable private fun SetupCard() {
        val t = tick
        val ov = remember(t) { Settings.canDrawOverlays(this) }
        val nl = remember(t) { Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true }
        val au = remember(t) { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        Section("Setup") {
            if (ov && nl) Text("All set. Play music in any app and the island appears.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            StatusRow("Display over other apps", ov, "Allow") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            StatusRow("Notification access (reads the current song)", nl, "Allow") {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            StatusRow("Audio visualizer (optional, real beat sync)", au, "Allow") {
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
        Section("Screen style") {
            Text("Pick the shape that matches your screen, then line it up with the camera.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Chips(Prefs.Shape.values().map { it.key to it.label }, shape) { setShape(it); setGap(Prefs.Shape.of(it).gap) }
            FilledTonalButton(onClick = { detect(setShape, setX, setY, setGap, size) }) { Text("Auto-detect my cutout") }
            SwitchRow("Preview island", "Shows a demo island so you can line it up", preview) {
                preview = it; sp.edit().putBoolean("preview", it).apply()
            }
            SliderRow("Horizontal position", x, -200f..200f, "dp", setX)
            if (!sh.attached) SliderRow("Vertical position", y, 0f..80f, "dp", setY)
            if (sh.gap > 0f) SliderRow("Camera gap", gap, 10f..140f, "dp", setGap)
            SliderRow("Size", size, 70f..140f, "%", setSize)
        }
    }

    @Composable private fun LookCard() {
        val (viz, setViz) = str("viz", "bars")
        val (accent, setAccent) = str("accent", "art")
        val (bg, setBg) = str("bg", "black")
        Section("Look") {
            Text("Visualizer", style = MaterialTheme.typography.labelLarge)
            Chips(listOf("bars" to "Bars", "wave" to "Wave", "dots" to "Dots"), viz, setViz)
            Text("Accent color", style = MaterialTheme.typography.labelLarge)
            Chips(listOf("art" to "Album art", "violet" to "Violet", "mint" to "Mint", "coral" to "Coral", "sky" to "Sky", "white" to "White"), accent, setAccent)
            Text("Background", style = MaterialTheme.typography.labelLarge)
            Chips(listOf("black" to "Pure black", "tint" to "Tinted"), bg, setBg)
        }
    }

    @Composable private fun BehaviorCard() {
        val (enabled, setEnabled) = bool("enabled", true)
        val (peek, setPeek) = bool("peek", true)
        val (haptics, setHaptics) = bool("haptics", true)
        val (paused, setPaused) = bool("paused", true)
        val (collapse, setCollapse) = flt("collapse", 4f)
        val (hideAfter, setHideAfter) = flt("hideAfter", 0f)
        Section("Behavior") {
            SwitchRow("Island enabled", "Master switch", enabled, setEnabled)
            SwitchRow("Peek on song change", "Pops open for a moment on every new track", peek, setPeek)
            SwitchRow("Haptics", "Small vibration on swipes and long-press", haptics, setHaptics)
            SwitchRow("Stay while paused", "Keep the island visible when music is paused", paused, setPaused)
            SliderRow("Auto-collapse after", collapse, 2f..10f, "s", setCollapse)
            if (paused) SliderRow("Hide after pause (0 = never)", hideAfter, 0f..120f, "s", setHideAfter)
        }
    }

    @Composable private fun GestureCard() {
        Section("Gestures") {
            Text(
                "Tap: expand or collapse\nSwipe left / right: next or previous track\nSwipe down / up: expand or collapse\nLong-press: open the music app",
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
            Toast.makeText(this, "No camera cutout found. Using the floating pill; fine-tune with the sliders.", Toast.LENGTH_LONG).show()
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
    Row(Modifier.fillMaxWidth().clickable { set(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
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
