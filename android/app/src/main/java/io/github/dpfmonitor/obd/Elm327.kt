package io.github.dpfmonitor.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Result of one diagnostic request. */
sealed class ObdResult {
    class Data(val bytes: ByteArray) : ObdResult()
    /** Negative response, e.g. 0x31 = requestOutOfRange, 0x7F = not supported in session. */
    class Negative(val code: Int) : ObdResult()
    object NoData : ObdResult()
}

/**
 * Minimal ELM327 driver over Bluetooth Classic (SPP). Blocking calls: run them on Dispatchers.IO.
 */
class Elm327 private constructor(private val socket: BluetoothSocket) {
    private val input: InputStream = socket.inputStream
    private val output: OutputStream = socket.outputStream

    /** Raw text of the last response, for the diagnostic log. */
    var lastRaw: String = ""
        private set

    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("MissingPermission")
        @Throws(IOException::class)
        fun connect(device: BluetoothDevice): Elm327 {
            val socket = try {
                device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
            } catch (e: IOException) {
                // Some clones only accept an insecure channel.
                device.createInsecureRfcommSocketToServiceRecord(SPP).also { it.connect() }
            }
            return Elm327(socket)
        }
    }

    fun close() {
        try { socket.close() } catch (_: IOException) {}
    }

    /** Sends a command and returns the text before the '>' prompt. */
    @Throws(IOException::class)
    fun command(cmd: String, timeoutMs: Long = 2500): String {
        while (input.available() > 0) input.read()
        output.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()
        val sb = StringBuilder()
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (input.available() > 0) {
                val b = input.read()
                if (b == -1) throw IOException("stream closed")
                if (b == '>'.code) {
                    lastRaw = sb.toString().trim()
                    return lastRaw
                }
                sb.append(b.toChar())
            } else {
                Thread.sleep(5)
            }
        }
        lastRaw = sb.toString().trim() + " [timeout]"
        return lastRaw
    }

    /** ELM setup for VW MQB engine ECU: CAN 11 bit 500 kbit, request 7E0, answer 7E8. */
    @Throws(IOException::class)
    fun init(): List<String> {
        val out = mutableListOf<String>()
        out += "ATZ -> " + command("ATZ", 4000)
        Thread.sleep(300)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP6", "ATSH7E0", "ATCRA7E8")) {
            out += "$c -> " + command(c)
        }
        return out
    }

    /** Battery voltage measured by the adapter. */
    @Throws(IOException::class)
    fun voltage(): Double? {
        val r = command("ATRV").uppercase().replace("V", "").trim()
        return r.toDoubleOrNull()
    }

    /** UDS ReadDataByIdentifier (service 0x22), did as 4 hex chars, e.g. "114F". */
    @Throws(IOException::class)
    fun readDid(did: String): ObdResult = request("22$did", "62$did", "22")

    /** Standard OBD-II mode 01 PID, e.g. "05". */
    @Throws(IOException::class)
    fun readPid(pid: String): ObdResult = request("01$pid", "41$pid", "01")

    @Throws(IOException::class)
    fun raw(cmd: String): String = command(cmd)

    /** Mode 03 = stored, 07 = pending. Returns null if the ECU did not answer. */
    @Throws(IOException::class)
    fun readDtcs(pending: Boolean): List<Dtc>? {
        val mode = if (pending) "07" else "03"
        val positive = if (pending) "47" else "43"
        return when (val r = request(mode, positive, mode)) {
            is ObdResult.Data -> {
                // CAN: first byte = number of codes, then two bytes per code.
                val b = r.bytes
                val n = if (b.isNotEmpty()) b.u8(0) else 0
                (0 until n).mapNotNull { i ->
                    val o = 1 + i * 2
                    if (o + 1 < b.size) Dtc(DtcText.decode(b.u8(o), b.u8(o + 1)), pending) else null
                }.filter { it.code != "P0000" }
            }
            else -> null
        }
    }

    /**
     * Clears the engine fault memory. First the generic OBD way (mode 04); VW ECUs often refuse
     * that, so then the way VCDS does it: extended session (10 03) + UDS ClearDiagnosticInformation
     * (14 FF FF FF). Returns a log of what was sent and answered; [lastClearOk] says if it worked.
     */
    var lastClearOk = false
        private set

    @Throws(IOException::class)
    fun clearDtcs(): List<String> {
        val out = mutableListOf<String>()
        fun clean(r: String) = r.uppercase().replace(" ", "").replace("\r", "|")
        val r04 = clean(command("04", 5000)); out += "04 -> $r04"
        if (r04.contains("44") && !r04.contains("7F04")) { lastClearOk = true; return out }
        val r10 = clean(command("1003")); out += "1003 -> $r10"
        val r14 = clean(command("14FFFFFF", 8000)); out += "14FFFFFF -> $r14"
        lastClearOk = r14.contains("54") && !r14.substringAfterLast("7F14", "").let { it.isNotEmpty() && !it.startsWith("78") }
        // Back to the default session.
        out += "1001 -> " + clean(command("1001"))
        return out
    }

    @Throws(IOException::class)
    private fun request(cmd: String, positive: String, service: String): ObdResult {
        val raw = command(cmd)
        return parse(raw, positive, service)
    }

    private fun parse(raw: String, positive: String, service: String): ObdResult {
        val lines = raw.uppercase().split('\r', '\n')
            .map { it.replace(" ", "").trim() }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") }
        if (lines.any {
                it.contains("NODATA") || it.contains("ERROR") || it.contains("UNABLE") ||
                    it.contains("STOPPED") || it.contains("TIMEOUT") || it.contains("?")
            }) return ObdResult.NoData

        val hexOnly = Regex("^[0-9A-F]+$")
        val frame = Regex("^[0-9A-F]:[0-9A-F]+$")
        val hex = buildString {
            for ((i, l) in lines.withIndex()) {
                when {
                    frame.matches(l) -> append(l.substring(2))
                    // First line of a multi-frame answer is the byte count, e.g. "00A".
                    l.length == 3 && i == 0 && lines.size > 1 && hexOnly.matches(l) -> {}
                    hexOnly.matches(l) -> append(l)
                }
            }
        }
        val idx = hex.indexOf(positive)
        if (idx >= 0) {
            val data = hex.substring(idx + positive.length)
            val n = data.length / 2
            return ObdResult.Data(ByteArray(n) { data.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        }
        // 0x78 = "response pending": the real answer follows it.
        val codes = Regex("7F$service([0-9A-F]{2})").findAll(hex).map { it.groupValues[1].toInt(16) }
            .filter { it != 0x78 }.toList()
        if (codes.isNotEmpty()) return ObdResult.Negative(codes.last())
        return ObdResult.NoData
    }
}

fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
fun ByteArray.u16(i: Int = 0): Int = (u8(i) shl 8) or u8(i + 1)
fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
