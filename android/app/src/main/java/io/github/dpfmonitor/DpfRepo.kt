package io.github.dpfmonitor

import io.github.dpfmonitor.obd.Dtc
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Conn { STOPPED, CONNECTING, CONNECTED, NO_ADAPTER, ENGINE_OFF }

data class DpfState(
    val conn: Conn = Conn.STOPPED,
    val sootCalc: Double? = null,
    val sootMeas: Double? = null,
    val distKm: Double? = null,
    val dpfInC: Double? = null,
    val dpfOutC: Double? = null,
    val diffRaw: Int? = null,
    val ashG: Double? = null,
    val regen: Boolean = false,
    val regenStartedAt: Long? = null,
    val oilC: Double? = null,
    val coolantC: Int? = null,
    val intakeC: Int? = null,
    val ambientC: Int? = null,
    val boostBar: Double? = null,
    val rpm: Int? = null,
    val speed: Int? = null,
    val loadPct: Int? = null,
    val batteryV: Double? = null,
    val updatedAt: Long = 0,
) {
    /** Approximate filter load; VW starts a regeneration at roughly 24 g on the 2.0 TDI. */
    val sootPct: Int? get() = sootCalc?.let { ((it / REGEN_THRESHOLD_G) * 100).toInt().coerceIn(0, 150) }

    companion object {
        const val REGEN_THRESHOLD_G = 24.0
        /** Normal driving stays well below this; an active regeneration heats the DPF to ~600 °C. */
        const val REGEN_TEMP_C = 500.0
    }
}

/** Shared state between the background service, the phone UI and Android Auto. */
object DpfRepo {
    private val _state = MutableStateFlow(DpfState())
    val state: StateFlow<DpfState> = _state

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    /** Engine fault codes from the last read; null = not read yet. */
    val dtcs = MutableStateFlow<List<Dtc>?>(null)
    val dtcBusy = MutableStateFlow(false)

    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    fun update(block: (DpfState) -> DpfState) = _state.update(block)

    fun log(line: String) {
        val l = "${fmt.format(Date())}  $line"
        _log.update { (it + l).takeLast(500) }
    }

    fun clearLog() { _log.value = emptyList() }
}
