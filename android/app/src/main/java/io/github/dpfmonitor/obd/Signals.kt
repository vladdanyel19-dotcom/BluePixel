package io.github.dpfmonitor.obd

/**
 * Values read from the engine ECU (VW EA288 2.0 TDI, e.g. CRLB).
 * UDS identifiers come from community research and are verified in the car with the probe screen.
 */
object Dids {
    const val SOOT_CALC = "114F"   // soot mass calculated, (A*256+B)/100 g
    const val SOOT_MEAS = "114E"   // soot mass measured, (A*256+B)/100 g
    const val DIST_REGEN = "1156"  // distance since last regeneration (scaling to verify)
    const val ASH = "178C"         // oil ash residue, (A*256+B)/10 g (T6 / Golf 7 forums)
    const val OIL_TEMP = "11BE"    // engine oil temperature, (A*256+B - 2731)/10 °C
    const val DPF_IN = "11B2"      // exhaust temperature before DPF, same scaling (verified CRLB)
    const val DPF_OUT = "10F9"     // exhaust temperature after DPF
    const val DIFF_P = "14F5"      // DPF differential pressure (scaling to verify)

    /** Candidates listed in the probe so we can confirm them in the car. */
    val probe = listOf(
        DPF_IN to "Temp. intrare DPF",
        DPF_OUT to "Temp. ieșire DPF",
        SOOT_CALC to "Funingine calculată",
        SOOT_MEAS to "Funingine măsurată",
        DIST_REGEN to "Km de la ultima regenerare",
        ASH to "Cenușă ulei",
        OIL_TEMP to "Temperatură ulei",
        "1044" to "Temp. suprafață DPF",
        DIFF_P to "Presiune diferențială DPF",
    )

    fun soot(b: ByteArray): Double? = if (b.size >= 2) b.u16() / 100.0 else null

    /** The ECU reports metres (CRLB: 00 00 DB D5 = 56 277 m). */
    fun distanceKm(b: ByteArray): Double? = when {
        b.size >= 4 -> ((b.u16(0).toLong() shl 16) or b.u16(2).toLong()) / 1000.0
        b.size >= 2 -> b.u16() / 1000.0
        else -> null
    }

    fun ash(b: ByteArray): Double? = if (b.size >= 2) b.u16() / 10.0 else null

    /** Temperatures are sent in 0.1 K. */
    fun kelvin10(b: ByteArray): Double? =
        if (b.size >= 2) (b.u16() - 2731) / 10.0 else null

    fun oilTemp(b: ByteArray): Double? = kelvin10(b)
}

/** Standard OBD-II mode 01 PIDs. */
object Pids {
    const val LOAD = "04"       // A*100/255 %
    const val COOLANT = "05"    // A-40 °C
    const val MAP = "0B"        // A kPa (absolute)
    const val RPM = "0C"        // (A*256+B)/4
    const val SPEED = "0D"      // A km/h
    const val INTAKE = "0F"     // A-40 °C
    const val FUEL = "2F"       // A*100/255 %
    const val BARO = "33"       // A kPa
    const val AMBIENT = "46"    // A-40 °C
}
