package io.github.dpfmonitor

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// ---------------------------------------------------------------------------------------------
// Design tokens
// ---------------------------------------------------------------------------------------------

private object C {
    val Bg = Color(0xFF0B0D10)
    val Card = Color(0xFF13171D)
    val Raised = Color(0xFF1B2028)
    val Border = Color(0x12FFFFFF)          // rgba(255,255,255,0.07)
    val Track = Color(0xFF222831)
    val Accent = Color(0xFFFF7A1A)
    val OnAccent = Color(0xFF1C0E03)
    val Text = Color(0xFFECEFF3)
    val Muted = Color(0xFF8A94A2)
    val Dim = Color(0xFF4B535F)
    val Green = Color(0xFF34C77B)
    val Yellow = Color(0xFFF5B83D)
    val Red = Color(0xFFFF5A52)
    val Blue = Color(0xFF5EA0FF)
}

private val CardShape = RoundedCornerShape(16.dp)
private val Pill = RoundedCornerShape(50)

/** Tabular figures: digits keep their width, so live values don't jump. */
private val Num = TextStyle(fontFeatureSettings = "tnum")

private enum class Level { NONE, OK, COLD, WARN, CRIT }

private fun Level.color() = when (this) {
    Level.NONE -> C.Muted
    Level.OK -> C.Green
    Level.COLD -> C.Blue
    Level.WARN -> C.Yellow
    Level.CRIT -> C.Red
}

private fun f0(v: Double?) = v?.let { "%.0f".format(it) }
private fun f1(v: Double?) = v?.let { "%.1f".format(it) }
private fun f2(v: Double?) = v?.let { "%.2f".format(it) }

// Thresholds for the sensor tiles.
private fun oilLevel(c: Double?) = when {
    c == null -> Level.NONE; c < 60 -> Level.COLD; c >= 125 -> Level.CRIT; c >= 115 -> Level.WARN; else -> Level.OK
}
private fun coolantLevel(c: Double?) = when {
    c == null -> Level.NONE; c < 60 -> Level.COLD; c >= 112 -> Level.CRIT; c >= 105 -> Level.WARN; else -> Level.OK
}
private fun batteryLevel(v: Double?) = when {
    v == null -> Level.NONE; v < 11.8 -> Level.CRIT; v < 12.2 -> Level.WARN; v > 15.3 -> Level.WARN; else -> Level.OK
}
private fun boostLevel(b: Double?) = if (b != null && b > 2.2) Level.WARN else Level.NONE
private fun ambientLevel(c: Int?) = if (c != null && c <= 3) Level.COLD else Level.NONE
private fun rpmLevel(r: Int?) = if (r != null && r >= 4500) Level.WARN else Level.NONE
private fun dpfTempLevel(c: Double?) = when {
    c == null -> Level.NONE; c >= 700 -> Level.CRIT; c >= DpfState.REGEN_TEMP_C -> Level.WARN; else -> Level.NONE
}
private fun sootLevel(pct: Int?) = when {
    pct == null -> Level.NONE; pct >= 90 -> Level.CRIT; pct >= 70 -> Level.WARN; else -> Level.OK
}

// ---------------------------------------------------------------------------------------------

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = C.Accent, onPrimary = C.OnAccent,
                    background = C.Bg, surface = C.Card, onSurface = C.Text,
                    surfaceContainerHigh = C.Raised, surfaceContainer = C.Raised,
                    outline = C.Dim,
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = C.Bg) { MainScreen() }
            }
        }
    }
}

private data class Paired(val name: String, val address: String)

@SuppressLint("MissingPermission")
@Composable
private fun MainScreen() {
    val ctx = LocalContext.current
    val s by DpfRepo.state.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }

    val perms = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    LaunchedEffect(Unit) { if (perms.isNotEmpty()) launcher.launch(perms) }

    val paired = remember(refresh) {
        runCatching {
            ctx.getSystemService(BluetoothManager::class.java).adapter.bondedDevices
                .map { Paired(it.name ?: it.address, it.address) }.sortedBy { it.name }
        }.getOrDefault(emptyList())
    }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TopBar(s.conn)
        HeroCard(s)
        SensorGrid(s)
        DtcCard()
        AdvancedSections(paired)
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// Top bar
// ---------------------------------------------------------------------------------------------

@Composable
private fun TopBar(conn: Conn) {
    val ctx = LocalContext.current
    val running = conn != Conn.STOPPED
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("DPF Monitor", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            Spacer(Modifier.height(6.dp))
            StatusBadge(conn)
        }
        Button(
            onClick = { if (running) DpfService.stop(ctx) else DpfService.start(ctx) },
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
            border = if (running) BorderStroke(1.dp, C.Border) else null,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (running) C.Raised else C.Accent,
                contentColor = if (running) C.Text else C.OnAccent,
            )
        ) { Text(if (running) "Oprește" else "Pornește", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun StatusBadge(conn: Conn) {
    val (label, color, live) = when (conn) {
        Conn.CONNECTED -> Triple("Live", C.Green, true)
        Conn.CONNECTING -> Triple("Conectare…", C.Yellow, true)
        Conn.ENGINE_OFF -> Triple("Motor oprit", C.Yellow, false)
        Conn.NO_ADAPTER -> Triple("Deconectat", C.Red, false)
        Conn.STOPPED -> Triple("Oprit", C.Muted, false)
    }
    Row(
        Modifier
            .clip(Pill)
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.25f), Pill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Dot(color, pulse = live)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = color)
    }
}

@Composable
private fun Dot(color: Color, pulse: Boolean, size: Int = 7) {
    val t = rememberInfiniteTransition(label = "dot")
    val a by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(size.dp).clip(CircleShape).background(color.copy(alpha = if (pulse) a else 1f)))
}

// ---------------------------------------------------------------------------------------------
// Hero card
// ---------------------------------------------------------------------------------------------

@Composable
private fun HeroCard(s: DpfState) {
    val pct = s.sootPct
    val level = if (s.regen) Level.CRIT else sootLevel(pct)
    val barColor = when (level) {
        Level.WARN -> C.Yellow
        Level.CRIT -> C.Red
        else -> C.Accent
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTint(R.drawable.ic_dpf, C.Accent, 22)
            Spacer(Modifier.width(10.dp))
            Text("Filtru de particule", fontSize = 15.sp, color = C.Muted, modifier = Modifier.weight(1f))
            if (s.regen) {
                Row(
                    Modifier.clip(Pill).background(C.Red.copy(alpha = 0.15f))
                        .border(1.dp, C.Red.copy(alpha = 0.4f), Pill)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Dot(C.Red, pulse = true)
                    Spacer(Modifier.width(6.dp))
                    Text("REGENERARE", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = C.Red)
                }
            } else if (pct != null) {
                Text("$pct%", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = barColor, style = Num)
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.Bottom) {
            if (s.sootCalc == null) {
                Text("—", fontSize = 52.sp, fontWeight = FontWeight.Bold, color = C.Dim)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.padding(bottom = 10.dp)) {
                    Text("g funingine", fontSize = 15.sp, color = C.Muted)
                    Text("se așteaptă date", fontSize = 12.sp, color = C.Dim)
                }
            } else {
                Text(f1(s.sootCalc)!!, fontSize = 56.sp, fontWeight = FontWeight.Bold, color = C.Text, style = Num)
                Text(" g funingine", fontSize = 15.sp, color = C.Muted, modifier = Modifier.padding(bottom = 11.dp))
            }
        }

        Spacer(Modifier.height(10.dp))
        SootBar(pct, barColor)
        Spacer(Modifier.height(6.dp))
        Row {
            Text("0 g", fontSize = 11.sp, color = C.Dim, style = Num)
            Spacer(Modifier.weight(1f))
            Text("regenerare ≈ %.0f g".format(DpfState.REGEN_THRESHOLD_G), fontSize = 11.sp, color = C.Dim, style = Num)
        }

        if (s.regen) {
            val min = s.regenStartedAt?.let { (System.currentTimeMillis() - it) / 60_000 } ?: 0
            Spacer(Modifier.height(12.dp))
            Text(
                "Regenerare în curs de $min min — nu opri motorul, mergi mai departe.",
                fontSize = 14.sp, color = C.Red,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(C.Red.copy(alpha = 0.10f)).padding(10.dp)
            )
        }

        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border))
        Spacer(Modifier.height(14.dp))

        Row {
            Metric(Modifier.weight(1f), "Măsurată", f1(s.sootMeas), "g")
            Metric(Modifier.weight(1f), "De la regenerare", f1(s.distKm), "km")
            Metric(Modifier.weight(1f), "Cenușă ulei", f1(s.ashG), "g")
        }
        Spacer(Modifier.height(14.dp))
        Row {
            Metric(Modifier.weight(1f), "DPF intrare", f0(s.dpfInC), "°C")
            Metric(Modifier.weight(1f), "DPF ieșire", f0(s.dpfOutC), "°C")
            Metric(Modifier.weight(1f), "Presiune dif.", f1(s.diffRaw?.div(10.0)), "hPa")
        }
    }
}

/** Load bar 0..100 % of the regeneration threshold, with marks at 70 % and 90 %. */
@Composable
private fun SootBar(pct: Int?, color: Color) {
    val target = ((pct ?: 0) / 100f).coerceIn(0f, 1f)
    val p by animateFloatAsState(target, tween(600), label = "soot")
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(C.Track, cornerRadius = r)
        if (p > 0f) drawRoundRect(color, size = Size(size.width * p, size.height), cornerRadius = r)
        for (mark in listOf(0.7f, 0.9f)) {
            val x = size.width * mark
            drawLine(C.Card, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}

@Composable
private fun Metric(modifier: Modifier, label: String, value: String?, unit: String) {
    Column(modifier.padding(end = 6.dp)) {
        Text(label, fontSize = 12.sp, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        if (value == null) {
            Skeleton(Modifier.width(44.dp).height(16.dp).padding(top = 3.dp))
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = C.Text, style = Num, maxLines = 1)
                Text(" $unit", fontSize = 12.sp, color = C.Muted, modifier = Modifier.padding(bottom = 2.dp), maxLines = 1)
            }
        }
    }
}

/** Quiet placeholder while a value is not available yet. */
@Composable
private fun Skeleton(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "sk")
    val a by t.animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "a")
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(C.Track.copy(alpha = a)))
}

// ---------------------------------------------------------------------------------------------
// Sensor grid
// ---------------------------------------------------------------------------------------------

@Composable
private fun SensorGrid(s: DpfState) {
    val rows = listOf(
        listOf(
            Sensor(R.drawable.ic_oil, "Ulei motor", f0(s.oilC), "°C", oilLevel(s.oilC)),
            Sensor(R.drawable.ic_coolant, "Lichid răcire", s.coolantC?.toString(), "°C", coolantLevel(s.coolantC?.toDouble())),
        ),
        listOf(
            Sensor(R.drawable.ic_turbo, "Turbo", f2(s.boostBar), "bar", boostLevel(s.boostBar)),
            Sensor(R.drawable.ic_battery, "Baterie", f1(s.batteryV), "V", batteryLevel(s.batteryV)),
        ),
        listOf(
            Sensor(R.drawable.ic_outside, "Exterior", s.ambientC?.toString(), "°C", ambientLevel(s.ambientC)),
            Sensor(R.drawable.ic_intake, "Admisie", s.intakeC?.toString(), "°C", Level.NONE),
        ),
        listOf(
            Sensor(R.drawable.ic_rpm, "Turații", s.rpm?.toString(), "rpm", rpmLevel(s.rpm)),
            Sensor(R.drawable.ic_temp, "Temp. DPF", f0(s.dpfInC), "°C", dpfTempLevel(s.dpfInC)),
        ),
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { SensorCard(Modifier.weight(1f), it) }
            }
        }
    }
}

private data class Sensor(val icon: Int, val label: String, val value: String?, val unit: String, val level: Level)

@Composable
private fun SensorCard(modifier: Modifier, s: Sensor) {
    val tint = if (s.level == Level.NONE) C.Muted else s.level.color()
    Column(
        modifier
            .clip(CardShape)
            .background(C.Card)
            .border(1.dp, if (s.level == Level.WARN || s.level == Level.CRIT) tint.copy(alpha = 0.35f) else C.Border, CardShape)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTint(s.icon, tint, 20)
            Spacer(Modifier.width(8.dp))
            Text(s.label, fontSize = 13.sp, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            if (s.level == Level.WARN || s.level == Level.CRIT) Dot(tint, pulse = s.level == Level.CRIT, size = 6)
        }
        Spacer(Modifier.height(16.dp))
        if (s.value == null) {
            Skeleton(Modifier.width(64.dp).height(24.dp).padding(vertical = 3.dp))
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    s.value, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, style = Num, maxLines = 1,
                    color = if (s.level == Level.CRIT) C.Red else C.Text
                )
                Text(" ${s.unit}", fontSize = 14.sp, color = C.Muted, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Engine fault codes
// ---------------------------------------------------------------------------------------------

@Composable
private fun DtcCard() {
    val ctx = LocalContext.current
    val dtcs by DpfRepo.dtcs.collectAsStateWithLifecycle()
    val busy by DpfRepo.dtcBusy.collectAsStateWithLifecycle()
    val state by DpfRepo.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    val list = dtcs
    val headColor = when {
        list == null -> C.Muted
        list.isEmpty() -> C.Green
        list.any { !it.pending } -> C.Red
        else -> C.Yellow
    }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTint(R.drawable.ic_alert, headColor, 22)
            Spacer(Modifier.width(10.dp))
            Text("Erori motor", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text, modifier = Modifier.weight(1f))
            when {
                busy -> Text("se citește…", fontSize = 12.sp, color = C.Muted)
                list == null -> {}
                list.isEmpty() -> Chip("OK", C.Green)
                else -> Chip("${list.size}", headColor)
            }
        }
        Spacer(Modifier.height(12.dp))

        when {
            list == null -> Text("Apasă „Citește” cu contactul pus.", fontSize = 14.sp, color = C.Muted)
            list.isEmpty() -> Text("Nicio eroare în calculatorul motorului.", fontSize = 14.sp, color = C.Green)
            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { d ->
                    val c = if (d.pending) C.Yellow else C.Red
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.Raised).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(d.code, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 15.sp,
                            color = c, modifier = Modifier.width(76.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.description, fontSize = 14.sp, color = C.Text)
                            Text(if (d.pending) "în așteptare" else "activă", fontSize = 12.sp, color = C.Muted)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { DpfService.readDtcs(ctx) }, enabled = !busy,
                shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = C.Accent, contentColor = C.OnAccent)
            ) { Text("Citește", fontWeight = FontWeight.SemiBold) }
            Button(
                onClick = { confirm = true }, enabled = !busy && state.conn != Conn.STOPPED,
                shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, C.Border),
                colors = ButtonDefaults.buttonColors(containerColor = C.Raised, contentColor = C.Text)
            ) { Text("Șterge erorile") }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = C.Raised,
            title = { Text("Ștergi erorile din motor?") },
            text = {
                Text("Cel mai sigur: contactul pus, motorul oprit. Ștergerea nu repară defectul — dacă eroarea revine, problema e reală. Se resetează și datele de verificare OBD (readiness).")
            },
            confirmButton = { TextButton(onClick = { confirm = false; DpfService.clearDtcs(ctx) }) { Text("Șterge") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Anulează", color = C.Muted) } },
        )
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Text(
        text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color, style = Num,
        modifier = Modifier.clip(Pill).background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.3f), Pill).padding(horizontal = 10.dp, vertical = 3.dp)
    )
}

// ---------------------------------------------------------------------------------------------
// Settings, test and log (collapsible, out of the way while driving)
// ---------------------------------------------------------------------------------------------

@Composable
private fun AdvancedSections(paired: List<Paired>) {
    val ctx = LocalContext.current
    val log by DpfRepo.log.collectAsStateWithLifecycle()
    var adapter by remember { mutableStateOf(Prefs.adapter(ctx)) }
    var car by remember { mutableStateOf(Prefs.car(ctx)) }
    var custom by remember { mutableStateOf("") }

    Collapsible("Setări", initiallyOpen = adapter == null) {
        DevicePicker("Adaptor OBD (Carista)", paired, adapter) { adapter = it; Prefs.setAdapter(ctx, it) }
        Spacer(Modifier.height(12.dp))
        DevicePicker("Bluetooth-ul mașinii (pornire automată)", paired, car) { car = it; Prefs.setCar(ctx, it) }
        Text(
            "Când telefonul se conectează la Bluetooth-ul mașinii, monitorizarea pornește singură. " +
                "Pe Xiaomi: Autostart activ și Baterie „Fără restricții”.",
            color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp)
        )
        TextButton(onClick = {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }, contentPadding = PaddingValues(0.dp)) { Text("Deschide setările aplicației", color = C.Accent) }
    }

    Collapsible("Test în mașină", initiallyOpen = false) {
        Text("Cu motorul pornit: citește toate adresele cunoscute și le scrie în jurnal.", color = C.Muted, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
            Button(
                onClick = { DpfService.probe(ctx) }, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = C.Accent, contentColor = C.OnAccent)
            ) { Text("Testează adresele", fontWeight = FontWeight.SemiBold) }
            Button(
                onClick = { DpfRepo.clearLog() }, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, C.Border),
                colors = ButtonDefaults.buttonColors(containerColor = C.Raised, contentColor = C.Text)
            ) { Text("Golește jurnalul") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
            OutlinedTextField(
                value = custom, onValueChange = { custom = it.uppercase() },
                label = { Text("Comandă (ex. 22114F)") }, singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, color = C.Text),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = { if (custom.isNotBlank()) DpfService.probe(ctx, custom) }, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = C.Raised, contentColor = C.Text),
                border = BorderStroke(1.dp, C.Border)
            ) { Text("Trimite") }
        }
    }

    Collapsible("Jurnal", initiallyOpen = false) {
        Button(
            onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "DPF Monitor log")
                    putExtra(Intent.EXTRA_TEXT, log.joinToString("\n"))
                }
                ctx.startActivity(Intent.createChooser(send, "Trimite jurnalul"))
            },
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = C.Accent, contentColor = C.OnAccent)
        ) { Text("Trimite jurnalul", fontWeight = FontWeight.SemiBold) }
        Text(
            log.takeLast(120).reversed().joinToString("\n").ifEmpty { "(gol)" },
            fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = C.Muted, lineHeight = 16.sp,
            modifier = Modifier.padding(top = 10.dp)
        )
    }
}

@Composable
private fun Collapsible(title: String, initiallyOpen: Boolean, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(initiallyOpen) }
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(C.Card).border(1.dp, C.Border, CardShape)
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.Text, modifier = Modifier.weight(1f))
            Text(if (open) "Ascunde" else "Arată", fontSize = 13.sp, color = C.Accent)
        }
        if (open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), content = content)
        }
    }
}

@Composable
private fun DevicePicker(label: String, devices: List<Paired>, selected: String?, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = devices.firstOrNull { it.address == selected }?.name ?: selected ?: "Neales"
    Text(label, fontSize = 12.sp, color = C.Muted)
    Spacer(Modifier.height(6.dp))
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Raised)
                .border(1.dp, C.Border, RoundedCornerShape(12.dp)).clickable { open = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(name, fontSize = 15.sp, color = if (selected == null) C.Muted else C.Text, modifier = Modifier.weight(1f))
            Text("Schimbă", fontSize = 13.sp, color = C.Accent)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (devices.isEmpty()) {
                DropdownMenuItem(text = { Text("Niciun dispozitiv asociat (sau lipsă permisiune)") }, onClick = { open = false })
            }
            devices.forEach { d ->
                DropdownMenuItem(text = { Text("${d.name}\n${d.address}") }, onClick = { onPick(d.address); open = false })
            }
            DropdownMenuItem(text = { Text("— Niciunul —") }, onClick = { onPick(null); open = false })
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Building blocks
// ---------------------------------------------------------------------------------------------

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(C.Card).border(1.dp, C.Border, CardShape).padding(16.dp),
        content = content
    )
}

@Composable
private fun IconTint(res: Int, tint: Color, size: Int) {
    Image(painterResource(res), null, colorFilter = ColorFilter.tint(tint), modifier = Modifier.size(size.dp))
}
