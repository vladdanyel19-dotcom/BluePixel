package io.github.dpfmonitor.obd

data class Dtc(val code: String, val pending: Boolean) {
    val description: String get() = DtcText.describe(code)
}

object DtcText {
    /** Decodes the two OBD-II DTC bytes, e.g. 06 71 -> P0671. */
    fun decode(a: Int, b: Int): String {
        val letter = "PCBU"[(a shr 6) and 3]
        return "%c%d%X%02X".format(letter, (a shr 4) and 3, a and 0x0F, b)
    }

    private val known = mapOf(
        "P0670" to "Modul bujii incandescente – circuit",
        "P0671" to "Bujie incandescentă cilindrul 1 – circuit",
        "P0672" to "Bujie incandescentă cilindrul 2 – circuit",
        "P0673" to "Bujie incandescentă cilindrul 3 – circuit",
        "P0674" to "Bujie incandescentă cilindrul 4 – circuit",
        "P0683" to "Comunicare modul bujii incandescente",
        "P2002" to "Filtru de particule – eficiență sub prag",
        "P2452" to "Senzor presiune diferențială DPF – circuit",
        "P2453" to "Senzor presiune diferențială DPF – plauzibilitate",
        "P2463" to "Filtru de particule – acumulare de funingine prea mare",
        "P244A" to "Presiune diferențială DPF prea mică",
        "P244B" to "Presiune diferențială DPF prea mare",
        "P0401" to "Recirculare gaze (EGR) – debit insuficient",
        "P0402" to "Recirculare gaze (EGR) – debit excesiv",
        "P0403" to "Supapă EGR – circuit",
        "P0299" to "Turbo – presiune prea mică",
        "P0234" to "Turbo – presiune prea mare",
        "P0101" to "Debitmetru aer (MAF) – plauzibilitate",
        "P0102" to "Debitmetru aer (MAF) – semnal prea mic",
        "P0103" to "Debitmetru aer (MAF) – semnal prea mare",
        "P0087" to "Presiune rampă combustibil prea mică",
        "P0088" to "Presiune rampă combustibil prea mare",
        "P0093" to "Scurgere mare în sistemul de combustibil",
        "P0117" to "Senzor temperatură lichid răcire – semnal mic",
        "P0118" to "Senzor temperatură lichid răcire – semnal mare",
        "P0128" to "Termostat – temperatură sub cea de regim",
        "P0300" to "Rateuri detectate",
        "P0380" to "Bujii incandescente – circuit",
        "P0545" to "Senzor temperatură gaze evacuare 1 – semnal mic",
        "P0546" to "Senzor temperatură gaze evacuare 1 – semnal mare",
        "P0562" to "Tensiune sistem prea mică",
        "P0563" to "Tensiune sistem prea mare",
        "P20EE" to "Catalizator SCR – eficiență sub prag",
        "P2BA9" to "AdBlue – calitate/dozare",
    )

    fun describe(code: String): String = known[code] ?: when (code.firstOrNull()) {
        'P' -> "Eroare motor"
        'U' -> "Eroare de comunicare"
        'C' -> "Eroare șasiu"
        'B' -> "Eroare caroserie"
        else -> ""
    }
}
