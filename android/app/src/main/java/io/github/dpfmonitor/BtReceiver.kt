package io.github.dpfmonitor

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** Starts monitoring when the phone connects to the car's Bluetooth, stops when it disconnects. */
class BtReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    override fun onReceive(ctx: Context, intent: Intent) {
        val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        val car = Prefs.car(ctx) ?: return
        if (dev?.address != car) return

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                DpfRepo.log("Mașina s-a conectat prin Bluetooth")
                try {
                    DpfService.start(ctx)
                } catch (e: Exception) {
                    // Android may block background starts; offer a one-tap start instead.
                    DpfRepo.log("Pornire automată blocată: ${e.message}")
                    val nm = ctx.getSystemService(NotificationManager::class.java)
                    nm.createNotificationChannel(
                        NotificationChannel("start", "Pornire", NotificationManager.IMPORTANCE_HIGH)
                    )
                    val n = NotificationCompat.Builder(ctx, "start")
                        .setSmallIcon(R.drawable.ic_stat_dpf)
                        .setContentTitle("DPF Monitor")
                        .setContentText("Atinge pentru a porni monitorizarea")
                        .setContentIntent(DpfService.pendingStart(ctx))
                        .setAutoCancel(true)
                        .build()
                    runCatching { NotificationManagerCompat.from(ctx).notify(5, n) }
                }
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                DpfRepo.log("Mașina s-a deconectat")
                DpfService.stop(ctx)
            }
        }
    }
}
