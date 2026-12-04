package io.github.dpfmonitor.car

import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.dpfmonitor.Conn
import io.github.dpfmonitor.DpfRepo
import io.github.dpfmonitor.DpfService
import io.github.dpfmonitor.DpfState
import io.github.dpfmonitor.R
import kotlinx.coroutines.launch

class DpfScreen(ctx: CarContext) : Screen(ctx) {

    private var state: DpfState = DpfRepo.state.value
    private var lastDraw = 0L

    private val orange = CarColor.createCustom(0xFFFF8A3D.toInt(), 0xFFFF8A3D.toInt())
    private val red = CarColor.createCustom(0xFFE53935.toInt(), 0xFFFF5A52.toInt())
    private val green = CarColor.createCustom(0xFF2E9E57.toInt(), 0xFF4CD27E.toInt())
    private val blue = CarColor.createCustom(0xFF2F7BFF.toInt(), 0xFF5EA0FF.toInt())
    private val teal = CarColor.createCustom(0xFF00897B.toInt(), 0xFF3DD6C3.toInt())
    private val yellow = CarColor.createCustom(0xFFC79100.toInt(), 0xFFFFC93D.toInt())
    private val grey = CarColor.createCustom(0xFF808890.toInt(), 0xFFB0B8C0.toInt())

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                DpfRepo.state.collect { s ->
                    val regenChanged = s.regen != state.regen
                    if (s.regen && !state.regen) {
                        CarToast.makeText(carContext, "Regenerare DPF – nu opri motorul", CarToast.LENGTH_LONG).show()
                    }
                    state = s
                    val now = System.currentTimeMillis()
                    if (regenChanged || now - lastDraw > 2000) {
                        lastDraw = now
                        invalidate()
                    }
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val s = state
        val items = ItemList.Builder()

        // 1. Soot load
        val sootColor = when {
            s.regen -> red
            (s.sootPct ?: 0) >= 90 -> red
            (s.sootPct ?: 0) >= 70 -> yellow
            else -> orange
        }
        items.addItem(
            item(
                R.drawable.ic_dpf, sootColor,
                s.sootCalc?.let { "%.1f g".format(it) },
                s.sootPct?.let { "Funingine · $it%" } ?: "Funingine"
            )
        )

        // 2. Regeneration
        items.addItem(
            if (s.regen) {
                val min = s.regenStartedAt?.let { (System.currentTimeMillis() - it) / 60_000 } ?: 0
                item(R.drawable.ic_flame, red, "ACTIVĂ", "Regenerare · $min min")
            } else {
                item(R.drawable.ic_flame, green, if (s.conn == Conn.CONNECTED) "Nu" else null, "Regenerare")
            }
        )

        // 3. DPF temperature
        items.addItem(
            item(
                R.drawable.ic_temp,
                if ((s.dpfInC ?: 0.0) >= DpfState.REGEN_TEMP_C) red else orange,
                s.dpfInC?.let { "%.0f°C".format(it) }, "Temp. DPF"
            )
        )

        // 4. Distance since last regeneration
        items.addItem(item(R.drawable.ic_road, blue, s.distKm?.let { "%.0f km".format(it) }, "De la regenerare"))

        // 4..8 engine values
        items.addItem(item(R.drawable.ic_oil, tempColor(s.oilC), s.oilC?.let { "%.0f°C".format(it) }, "Ulei motor"))
        items.addItem(item(R.drawable.ic_coolant, tempColor(s.coolantC?.toDouble()), s.coolantC?.let { "$it°C" }, "Lichid răcire"))
        items.addItem(item(R.drawable.ic_turbo, teal, s.boostBar?.let { "%.2f bar".format(it) }, "Turbo"))
        items.addItem(
            item(
                R.drawable.ic_battery,
                if ((s.batteryV ?: 13.0) < 12.0) red else green,
                s.batteryV?.let { "%.1f V".format(it) }, "Baterie"
            )
        )
        items.addItem(item(R.drawable.ic_outside, grey, s.ambientC?.let { "$it°C" }, "Exterior"))

        val running = s.conn != Conn.STOPPED
        val strip = ActionStrip.Builder().addAction(
            Action.Builder()
                .setTitle(if (running) "Oprește" else "Pornește")
                .setOnClickListener {
                    if (running) DpfService.stop(carContext) else DpfService.start(carContext)
                }
                .build()
        ).build()

        @Suppress("DEPRECATION")
        return GridTemplate.Builder()
            .setTitle(title(s))
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(items.build())
            .setActionStrip(strip)
            .build()
    }

    private fun title(s: DpfState): String = when (s.conn) {
        Conn.CONNECTED -> if (s.regen) "DPF · REGENERARE" else "DPF Monitor"
        Conn.CONNECTING -> "Conectare…"
        Conn.NO_ADAPTER -> "Adaptor OBD indisponibil"
        Conn.ENGINE_OFF -> "Motorul nu răspunde"
        Conn.STOPPED -> "Monitorizare oprită"
    }

    private fun tempColor(c: Double?): CarColor = when {
        c == null -> grey
        c < 60 -> blue
        c > 110 -> red
        else -> green
    }

    private fun item(@DrawableRes icon: Int, color: CarColor, value: String?, label: String): GridItem =
        GridItem.Builder()
            .setTitle(value ?: "—")
            .setText(label)
            .setImage(
                CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).setTint(color).build(),
                GridItem.IMAGE_TYPE_ICON
            )
            .build()
}
