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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ColorFilter
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val Bg = Color(0xFF0E1015)
private val CardBg = Color(0xFF1A1E27)
private val Orange = Color(0xFFFF8A3D)
private val Red = Color(0xFFFF5A52)
private val Green = Color(0xFF4CD27E)
private val Blue = Color(0xFF5EA0FF)
private val Teal = Color(0xFF3DD6C3)
private val Grey = Color(0xFF9AA3AE)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Orange, background = Bg, surface = Bg)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { MainScreen() }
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
    val log by DpfRepo.log.collectAsStateWithLifecycle()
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
    var adapter by remember { mutableStateOf(Prefs.adapter(ctx)) }
    var car by remember { mutableStateOf(Prefs.car(ctx)) }
    var custom by remember { mutableStateOf("") }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("DPF Monitor", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(connText(s.conn), color = connColor(s.conn), fontSize = 14.sp)
            }
            val running = s.conn != Conn.STOPPED
            Button(
                onClick = { if (running) DpfService.stop(ctx) else DpfService.start(ctx) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (running) Color(0xFF333A46) else Orange,
                    contentColor = if (running) Color.White else Color(0xFF1A1E27)
                )
            ) { Text(if (running) "Oprește" else "Pornește") }
        }

        // Big DPF card
        DpfCard(s)

        // Grid of engine values
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.weight(1f), R.drawable.ic_oil, "Ulei motor", s.oilC?.let { "%.0f°C".format(it) }, tempColor(s.oilC))
            Tile(Modifier.weight(1f), R.drawable.ic_coolant, "Lichid răcire", s.coolantC?.let { "$it°C" }, tempColor(s.coolantC?.toDouble()))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.weight(1f), R.drawable.ic_turbo, "Turbo", s.boostBar?.let { "%.2f bar".format(it) }, Teal)
            Tile(Modifier.weight(1f), R.drawable.ic_battery, "Baterie", s.batteryV?.let { "%.1f V".format(it) },
                if ((s.batteryV ?: 13.0) < 12.0) Red else Green)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.weight(1f), R.drawable.ic_outside, "Exterior", s.ambientC?.let { "$it°C" }, Grey)
            Tile(Modifier.weight(1f), R.drawable.ic_temp, "Admisie", s.intakeC?.let { "$it°C" }, Grey)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.weight(1f), R.drawable.ic_turbo, "Turație", s.rpm?.let { "$it rpm" }, Grey)
            Tile(Modifier.weight(1f), R.drawable.ic_temp, "Temp. DPF", s.dpfInC?.let { "%.0f°C".format(it) },
                if ((s.dpfInC ?: 0.0) >= DpfState.REGEN_TEMP_C) Red else Orange)
        }

        // Engine fault codes
        DtcSection()

        // Settings
        Section("Setări") {
            DevicePicker("Adaptor OBD (Carista)", paired, adapter) {
                adapter = it; Prefs.setAdapter(ctx, it)
            }
            Spacer(Modifier.height(8.dp))
            DevicePicker("Bluetooth-ul mașinii (pornire automată)", paired, car) {
                car = it; Prefs.setCar(ctx, it)
            }
            Text(
                "Când telefonul se conectează la Bluetooth-ul mașinii, monitorizarea pornește singură. " +
                    "Pe Xiaomi activează la aplicație „Pornire automată” și „Fără restricții” la baterie.",
                color = Grey, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)
            )
            TextButton(onClick = {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                )
            }) { Text("Deschide setările aplicației") }
        }

        // Probe
        Section("Test în mașină") {
            Text("Cu motorul pornit: citește toate adresele cunoscute și le scrie în jurnal.", color = Grey, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = { DpfService.probe(ctx) }) { Text("Testează adresele") }
                OutlinedButton(onClick = { DpfRepo.clearLog() }) { Text("Golește") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                OutlinedTextField(
                    value = custom, onValueChange = { custom = it.uppercase() },
                    label = { Text("Comandă (ex. 22114F)") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { if (custom.isNotBlank()) DpfService.probe(ctx, custom) }) { Text("Trimite") }
            }
        }

        // Log
        Section("Jurnal") {
            Button(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "DPF Monitor log")
                    putExtra(Intent.EXTRA_TEXT, log.joinToString("\n"))
                }
                ctx.startActivity(Intent.createChooser(send, "Trimite jurnalul"))
            }) { Text("Trimite jurnalul") }
            Text(
                log.takeLast(120).reversed().joinToString("\n").ifEmpty { "(gol)" },
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Grey,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun DtcSection() {
    val ctx = LocalContext.current
    val dtcs by DpfRepo.dtcs.collectAsStateWithLifecycle()
    val busy by DpfRepo.dtcBusy.collectAsStateWithLifecycle()
    val conn by DpfRepo.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    Section("Erori motor") {
        when {
            busy -> Text("Se citește…", color = Grey)
            dtcs == null -> Text("Apasă „Citește” cu contactul pus.", color = Grey, fontSize = 13.sp)
            dtcs!!.isEmpty() -> Text("Nicio eroare în motor ✓", color = Green)
            else -> dtcs!!.forEach { d ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(d.code, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                        color = if (d.pending) Color(0xFFFFC93D) else Red, modifier = Modifier.width(72.dp))
                    Column {
                        Text(d.description, fontSize = 14.sp)
                        if (d.pending) Text("în așteptare", fontSize = 12.sp, color = Grey)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = { DpfService.readDtcs(ctx) }, enabled = !busy) { Text("Citește") }
            OutlinedButton(onClick = { confirm = true }, enabled = !busy && conn.conn != Conn.STOPPED) { Text("Șterge erorile") }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Ștergi erorile din motor?") },
            text = { Text("Cel mai sigur: contactul pus, motorul oprit. Ștergerea nu repară defectul: dacă eroarea revine, problema e reală. Se resetează și datele de verificare OBD (readiness).") },
            confirmButton = { TextButton(onClick = { confirm = false; DpfService.clearDtcs(ctx) }) { Text("Șterge") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Anulează") } },
        )
    }
}

@Composable
private fun DpfCard(s: DpfState) {
    val pct = s.sootPct ?: 0
    val accent = when {
        s.regen -> Red
        pct >= 90 -> Red
        pct >= 70 -> Color(0xFFFFC93D)
        else -> Orange
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(R.drawable.ic_dpf, accent, 28)
                Spacer(Modifier.width(10.dp))
                Text("Filtru de particule", fontSize = 16.sp, color = Grey, modifier = Modifier.weight(1f))
                if (s.regen) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Red).padding(horizontal = 10.dp, vertical = 4.dp)
                    ) { Text("REGENERARE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(s.sootCalc?.let { "%.1f".format(it) } ?: "—", fontSize = 48.sp, fontWeight = FontWeight.Bold)
                Text(" g funingine", fontSize = 16.sp, color = Grey, modifier = Modifier.padding(bottom = 10.dp))
                Spacer(Modifier.weight(1f))
                Text(s.sootPct?.let { "$it%" } ?: "", fontSize = 22.sp, color = accent, modifier = Modifier.padding(bottom = 8.dp))
            }
            LinearProgressIndicator(
                progress = { (pct / 100f).coerceIn(0f, 1f) },
                color = accent, trackColor = Color(0xFF2A303B),
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50))
            )
            Spacer(Modifier.height(12.dp))
            Row {
                Mini(Modifier.weight(1f), "De la regenerare", s.distKm?.let { "%.1f km".format(it) })
                Mini(Modifier.weight(1f), "Măsurată", s.sootMeas?.let { "%.1f g".format(it) })
                Mini(Modifier.weight(1f), "Cenușă ulei", s.ashG?.let { "%.1f g".format(it) })
            }
            Spacer(Modifier.height(10.dp))
            Row {
                Mini(Modifier.weight(1f), "DPF intrare", s.dpfInC?.let { "%.0f°C".format(it) })
                Mini(Modifier.weight(1f), "DPF ieșire", s.dpfOutC?.let { "%.0f°C".format(it) })
                Mini(Modifier.weight(1f), "Presiune dif.", s.diffRaw?.let { "%.1f hPa".format(it / 10.0) })
            }
            if (s.regen) {
                val min = s.regenStartedAt?.let { (System.currentTimeMillis() - it) / 60_000 } ?: 0
                Text(
                    "Regenerare în curs de $min min. Nu opri motorul, mergi mai departe.",
                    color = Red, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun Mini(modifier: Modifier, label: String, value: String?) {
    Column(modifier) {
        Text(label, fontSize = 12.sp, color = Grey)
        Text(value ?: "—", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Tile(modifier: Modifier, icon: Int, label: String, value: String?, color: Color) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = CardBg), shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, color, 26)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(value ?: "—", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(label, fontSize = 12.sp, color = Grey)
            }
        }
    }
}

@Composable
private fun Icon(res: Int, tint: Color, size: Int) {
    Image(painterResource(res), null, colorFilter = ColorFilter.tint(tint), modifier = Modifier.size(size.dp))
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = CardBg), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun DevicePicker(label: String, devices: List<Paired>, selected: String?, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = devices.firstOrNull { it.address == selected }?.name ?: selected ?: "Neales"
    Text(label, fontSize = 13.sp, color = Grey)
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(name) }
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

private fun connText(c: Conn) = when (c) {
    Conn.STOPPED -> "Oprit"
    Conn.CONNECTING -> "Conectare la adaptor…"
    Conn.CONNECTED -> "Conectat la motor"
    Conn.NO_ADAPTER -> "Adaptorul OBD nu răspunde"
    Conn.ENGINE_OFF -> "Adaptor conectat, motorul nu răspunde"
}

private fun connColor(c: Conn) = when (c) {
    Conn.CONNECTED -> Green
    Conn.STOPPED -> Grey
    else -> Color(0xFFFFC93D)
}

private fun tempColor(c: Double?) = when {
    c == null -> Grey
    c < 60 -> Blue
    c > 110 -> Red
    else -> Green
}
