package io.github.dpfmonitor

import android.content.Context

object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("dpf", Context.MODE_PRIVATE)

    fun adapter(ctx: Context): String? = sp(ctx).getString("adapter", null)
    fun setAdapter(ctx: Context, addr: String?) = sp(ctx).edit().putString("adapter", addr).apply()

    /** The car's own Bluetooth (Discover Media). Connecting to it starts monitoring. */
    fun car(ctx: Context): String? = sp(ctx).getString("car", null)
    fun setCar(ctx: Context, addr: String?) = sp(ctx).edit().putString("car", addr).apply()
}
