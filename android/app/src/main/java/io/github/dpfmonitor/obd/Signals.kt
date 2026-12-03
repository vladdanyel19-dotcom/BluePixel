package io.github.dpfmonitor.obd

/**
 * Values read from the engine ECU (VW EA288 2.0 TDI, e.g. CRLB).
 * UDS identifiers come from community research and are verified in the car with the probe screen.
 */
object Dids {
    const val SOOT_CALC = "114F"   // soot mass calculated, (A*256+B)/100 g
    const val SOOT_MEAS = "114E"   // soot mass measured, (A*256+B)/100 g
    const val DIST_REGEN = "1156"  // distance since last regeneration (scaling to verify)
    const val ASH = "178C"         // oil ash residue (scaling to verify)
    const val OIL_TEMP = "11BE"    // engine oil temperature, (A*256+B - 2731)/10 °C

    /** Candidates listed in the probe so we can confirm them in the car. */
    val probe = listOf(
        SOOT_CALC to "Funingine calculată",
        SOOT_MEAS to "Funingine măsurată",
        DIST_REGEN to "Km de la ultima regenerare",
        ASH to "Cenușă ulei",
        OIL_TEMP to "Temperatură ulei",
        "1AD4" to "Stare regenerare (candidat)",
        "1ABE" to "Funingine măsurată (alt.)",
        "2609" to "Funingine calculată (alt.)",
        "1ABA" to "Km regenerare (alt.)",
        "1AC9" to "Regenerări întrerupte",
        "11B2" to "Temp. intrare DPF (candidat)",
        "10F9" to "Temp. ieșire DPF (candidat)",
        "1044" to "Temp. suprafață DPF (candidat)",
        "14F5" to "Presiune diferențială DPF",
        "1157" to "Nr. regenerări (candidat)",
        "114D" to "Grad încărcare (candidat)",
    )

    fun soot(b: ByteArray): Double? = if (b.size >= 2) b.u16() / 100.0 else null

    fun distanceKm(b: ByteArray): Long? = when {
        b.size >= 4 -> ((b.u16(0).toLong() shl 16) or b.u16(2).toLong())
        b.size >= 2 -> b.u16().toLong()
        else -> null
    }

    fun ash(b: ByteArray): Double? = if (b.size >= 2) b.u16() / 100.0 else null

    fun oilTemp(b: ByteArray): Double? =
        if (b.size >= 2) (b.u16() - 2731) / 10.0 else null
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
