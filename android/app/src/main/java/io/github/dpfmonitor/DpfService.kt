package io.github.dpfmonitor

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.car.app.notification.CarAppExtender
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.dpfmonitor.obd.Dids
import io.github.dpfmonitor.obd.Elm327
import io.github.dpfmonitor.obd.ObdResult
import io.github.dpfmonitor.obd.Pids
import io.github.dpfmonitor.obd.toHex
import io.github.dpfmonitor.obd.u16
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Foreground service: keeps the Bluetooth link to the OBD adapter and polls the engine ECU.
 */
class DpfService : Service() {

    companion object {
        const val ACTION_STOP = "stop"
        const val ACTION_PROBE = "probe"
        const val EXTRA_CMD = "cmd"
        const val CMD_READ_DTC = "#DTC"
        const val CMD_CLEAR_DTC = "#CLEAR"

        private const val CH_STATUS = "status"
        private const val CH_ALERT = "alert"
        private const val ID_STATUS = 1
        private const val ID_ALERT = 2

        /** Give up after this long without answers from the engine (ignition off). */
        private const val ENGINE_OFF_STOP_MS = 5 * 60_000L

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DpfService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, DpfService::class.java))
        }

        /** Runs the identifier probe, or one custom command such as "22114F" or "0105". */
        fun probe(ctx: Context, cmd: String? = null) {
            val i = Intent(ctx, DpfService::class.java).setAction(ACTION_PROBE)
            if (cmd != null) i.putExtra(EXTRA_CMD, cmd)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun readDtcs(ctx: Context) { DpfRepo.dtcBusy.value = true; probe(ctx, CMD_READ_DTC) }
        fun clearDtcs(ctx: Context) { DpfRepo.dtcBusy.value = true; probe(ctx, CMD_CLEAR_DTC) }

        fun pendingStart(ctx: Context): PendingIntent {
            val i = Intent(ctx, DpfService::class.java)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(ctx, 10, i, PendingIntent.FLAG_IMMUTABLE)
            } else {
                PendingIntent.getService(ctx, 10, i, PendingIntent.FLAG_IMMUTABLE)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    /** "" = full identifier probe, otherwise a raw command. */
    private val probes = Channel<String>(Channel.UNLIMITED)

    private val regen = RegenDetector()
    private val unsupported = mutableMapOf<String, Int>()
    private var extendedSession = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, ID_STATUS, statusNotification("Pornire…"),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            )
        } catch (e: Exception) {
            DpfRepo.log("Nu pot porni serviciul: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PROBE) {
            probes.trySend(intent.getStringExtra(EXTRA_CMD) ?: "")
            DpfRepo.log("Test cerut, rulează la următoarea citire…")
        }
        if (loop?.isActive != true) loop = scope.launch { runLoop() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        DpfRepo.update { it.copy(conn = Conn.STOPPED, regen = false) }
        DpfRepo.dtcBusy.value = false
        DpfRepo.log("Monitorizare oprită")
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private suspend fun runLoop() {
        val addr = Prefs.adapter(this)
        if (addr == null) {
            DpfRepo.log("Nu e ales adaptorul OBD. Alege-l în aplicație.")
            DpfRepo.update { it.copy(conn = Conn.NO_ADAPTER) }
            setStatus("Alege adaptorul OBD în aplicație")
            delay(4000)
            stopSelf()
            return
        }
        val bt = getSystemService(BluetoothManager::class.java)?.adapter
        var lastAnswer = System.currentTimeMillis()

        while (scope.isActive) {
            DpfRepo.update { it.copy(conn = Conn.CONNECTING) }
            setStatus("Conectare la adaptor…")
            val elm = try {
                val dev = bt!!.getRemoteDevice(addr)
                // cancelDiscovery() would need BLUETOOTH_SCAN on Android 12+; not needed for a paired device.
                runCatching { bt.cancelDiscovery() }
                Elm327.connect(dev).also { e ->
                    e.init().forEach { DpfRepo.log(it) }
                    extendedSession = false
                    DpfRepo.log("Adaptor conectat")
                }
            } catch (e: Exception) {
                DpfRepo.log("Adaptor indisponibil: ${e.message}")
                DpfRepo.update { it.copy(conn = Conn.NO_ADAPTER) }
                setStatus("Adaptorul OBD nu răspunde, reîncerc…")
                if (System.currentTimeMillis() - lastAnswer > ENGINE_OFF_STOP_MS) { stopSelf(); return }
                delay(10_000)
                continue
            }

            try {
                var cycle = 0
                while (scope.isActive) {
                    // Requests from the probe screen come first.
                    while (true) {
                        val p = probes.tryReceive().getOrNull() ?: break
                        runProbe(elm, p)
                    }
                    val gotAnswer = pollOnce(elm, cycle++)
                    val now = System.currentTimeMillis()
                    if (gotAnswer) {
                        lastAnswer = now
                    } else {
                        DpfRepo.update { it.copy(conn = Conn.ENGINE_OFF) }
                        setStatus("Motorul nu răspunde (contact oprit?)")
                        if (now - lastAnswer > ENGINE_OFF_STOP_MS) {
                            DpfRepo.log("Fără răspuns de 5 minute, opresc.")
                            elm.close(); stopSelf(); return
                        }
                    }
                    delay(if (gotAnswer) 1500 else 5000)
                }
            } catch (e: IOException) {
                DpfRepo.log("Legătură pierdută: ${e.message}")
            } finally {
                elm.close()
            }
            delay(3000)
        }
    }

    /** One polling round. Slow-changing values are read every fifth round. Returns true if the ECU answered. */
    private fun pollOnce(elm: Elm327, cycle: Int): Boolean {
        val slow = cycle % 5 == 0
        var answered = false
        var s = DpfRepo.state.value

        did(elm, Dids.SOOT_CALC)?.let { b -> answered = true; s = s.copy(sootCalc = Dids.soot(b)) }
        did(elm, Dids.OIL_TEMP)?.let { b -> answered = true; s = s.copy(oilC = Dids.oilTemp(b)) }
        did(elm, Dids.DPF_IN)?.let { b -> s = s.copy(dpfInC = Dids.kelvin10(b)) }
        pid(elm, Pids.COOLANT)?.let { b -> answered = true; s = s.copy(coolantC = b[0].u() - 40) }
        pid(elm, Pids.RPM)?.let { b -> if (b.size >= 2) { answered = true; s = s.copy(rpm = (b[0].u() * 256 + b[1].u()) / 4) } }
        pid(elm, Pids.SPEED)?.let { b -> s = s.copy(speed = b[0].u()) }
        val map = pid(elm, Pids.MAP)?.get(0)?.u()
        if (slow) {
            did(elm, Dids.SOOT_MEAS)?.let { b -> s = s.copy(sootMeas = Dids.soot(b)) }
            did(elm, Dids.DIST_REGEN)?.let { b -> s = s.copy(distKm = Dids.distanceKm(b)) }
            did(elm, Dids.ASH)?.let { b -> s = s.copy(ashG = Dids.ash(b)) }
            did(elm, Dids.DPF_OUT)?.let { b -> s = s.copy(dpfOutC = Dids.kelvin10(b)) }
            did(elm, Dids.DIFF_P)?.let { b -> if (b.size >= 2) s = s.copy(diffRaw = b.u16()) }
            pid(elm, Pids.INTAKE)?.let { b -> s = s.copy(intakeC = b[0].u() - 40) }
            pid(elm, Pids.AMBIENT)?.let { b -> s = s.copy(ambientC = b[0].u() - 40) }
            pid(elm, Pids.LOAD)?.let { b -> s = s.copy(loadPct = b[0].u() * 100 / 255) }
            pid(elm, Pids.BARO)?.let { b -> baroKpa = b[0].u() }
            try { elm.voltage()?.let { v -> s = s.copy(batteryV = v) } } catch (_: Exception) {}
        }
        if (map != null) s = s.copy(boostBar = ((map - (baroKpa ?: 101)) / 100.0).coerceAtLeast(0.0))
        if (extendedSession && cycle % 2 == 0) runCatching { elm.raw("3E00") }

        if (!answered) return false

        // Regeneration: DPF very hot, or soot falling steadily (it is being burnt off).
        val wasRegen = s.regen
        val now = System.currentTimeMillis()
        val sootFalling = s.sootCalc?.let { regen.update(now, it) } ?: false
        val hot = (s.dpfInC ?: 0.0) >= DpfState.REGEN_TEMP_C
        val active = hot || sootFalling
        s = s.copy(
            conn = Conn.CONNECTED,
            regen = active,
            regenStartedAt = if (active) (s.regenStartedAt ?: now) else null,
            updatedAt = now,
        )
        DpfRepo.update { s }
        if (active && !wasRegen) {
            DpfRepo.log("Regenerare detectată (DPF %.0f°C, funingine %.1f g)".format(s.dpfInC ?: 0.0, s.sootCalc ?: 0.0))
            alert("Regenerare filtru de particule", "Nu opri motorul până se termină.")
        } else if (!active && wasRegen) {
            DpfRepo.log("Regenerare încheiată")
            alert("Regenerare încheiată", "Funingine: %.1f g".format(s.sootCalc ?: 0.0))
        }
        setStatus(statusText(s))
        return true
    }

    private var baroKpa: Int? = null

    private fun did(elm: Elm327, did: String): ByteArray? = read(elm, "22$did") { elm.readDid(did) }

    private fun pid(elm: Elm327, pid: String): ByteArray? =
        read(elm, "01$pid") { elm.readPid(pid) }?.takeIf { it.isNotEmpty() }

    /** Skips identifiers the ECU rejected several times; opens the extended session if needed. */
    private fun read(elm: Elm327, key: String, op: () -> ObdResult): ByteArray? {
        if ((unsupported[key] ?: 0) >= 3) return null
        var r = op()
        if (r is ObdResult.Negative && key.startsWith("22") && !extendedSession &&
            (r.code == 0x7F || r.code == 0x31 || r.code == 0x33)
        ) {
            val resp = elm.raw("1003")
            DpfRepo.log("1003 (sesiune extinsă) -> $resp")
            extendedSession = resp.replace(" ", "").contains("5003")
            if (extendedSession) r = op()
        }
        return when (r) {
            is ObdResult.Data -> { unsupported.remove(key); r.bytes }
            is ObdResult.Negative -> {
                unsupported[key] = (unsupported[key] ?: 0) + 1
                if (unsupported[key] == 3) DpfRepo.log("$key nu e suportat (NRC %02X)".format(r.code))
                null
            }
            ObdResult.NoData -> null
        }
    }

    private fun readDtcsInto(elm: Elm327) {
        val stored = elm.readDtcs(false)
        val pending = elm.readDtcs(true)
        if (stored == null && pending == null) {
            DpfRepo.log("Erori: motorul nu a răspuns")
            return
        }
        val all = (stored.orEmpty() + pending.orEmpty().filter { p -> stored.orEmpty().none { it.code == p.code } })
        DpfRepo.dtcs.value = all
        DpfRepo.log(if (all.isEmpty()) "Erori motor: niciuna" else "Erori motor: " + all.joinToString { it.code + if (it.pending) " (în așteptare)" else "" })
    }

    private fun runProbe(elm: Elm327, cmd: String) {
        if (cmd == CMD_READ_DTC || cmd == CMD_CLEAR_DTC) {
            try {
                if (cmd == CMD_CLEAR_DTC) {
                    elm.clearDtcs().forEach { DpfRepo.log(it) }
                    extendedSession = false
                    DpfRepo.log(if (elm.lastClearOk) "Erori motor șterse" else "Ștergerea a fost refuzată")
                    Thread.sleep(1500)
                }
                readDtcsInto(elm)
            } finally {
                DpfRepo.dtcBusy.value = false
            }
            return
        }
        if (cmd.isNotEmpty()) {
            val c = cmd.uppercase().replace(" ", "")
            DpfRepo.log("> $c")
            DpfRepo.log("< " + runCatching { elm.raw(c) }.getOrElse { "eroare: ${it.message}" })
            return
        }
        DpfRepo.log("=== Test adrese motor ===")
        for ((did, name) in Dids.probe) {
            val res = runCatching { elm.readDid(did) }.getOrNull()
            val text = when (res) {
                is ObdResult.Data -> res.bytes.toHex()
                is ObdResult.Negative -> "refuzat NRC %02X".format(res.code)
                else -> "fără răspuns"
            }
            DpfRepo.log("$did $name: $text   (raw: ${elm.lastRaw.replace("\r", " | ")})")
        }
        DpfRepo.log("=== Gata ===")
    }

    // ---------------------------------------------------------------------------------------

    private fun statusText(s: DpfState): String = buildString {
        if (s.regen) append("REGENERARE · ")
        s.sootCalc?.let { append("Funingine %.1f g".format(it)) }
        s.distKm?.let { append(" · %.0f km de la ultima".format(it)) }
        s.oilC?.let { append(" · Ulei %.0f°C".format(it)) }
    }.ifEmpty { "Conectat" }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_STATUS, "Monitorizare", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Alerte regenerare", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun statusNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DpfService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_dpf)
            .setContentTitle("DPF Monitor")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .addAction(0, "Oprește", stop)
            .build()
    }

    private var lastStatus = ""
    @SuppressLint("MissingPermission")
    private fun setStatus(text: String) {
        if (text == lastStatus) return
        lastStatus = text
        runCatching { NotificationManagerCompat.from(this).notify(ID_STATUS, statusNotification(text)) }
    }

    @SuppressLint("MissingPermission")
    private fun alert(title: String, text: String) {
        val n = NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_dpf)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            // Shown as a heads-up notification on the Android Auto screen.
            .extend(
                CarAppExtender.Builder()
                    .setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(R.drawable.ic_stat_dpf)
                    .setImportance(NotificationManagerCompat.IMPORTANCE_HIGH)
                    .build()
            )
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(ID_ALERT, n) }
    }
}

private fun Byte.u(): Int = toInt() and 0xFF

/**
 * Soot only drops while it is being burnt. If it fell by at least 0.4 g within the last
 * 4 minutes the filter is regenerating; once it stops falling for that long, it is over.
 */
class RegenDetector {
    private val history = ArrayDeque<Pair<Long, Double>>()

    fun update(now: Long, soot: Double): Boolean {
        history.addLast(now to soot)
        while (history.isNotEmpty() && now - history.first().first > 240_000) history.removeFirst()
        val max = history.maxOf { it.second }
        return max - soot >= 0.4
    }
}
