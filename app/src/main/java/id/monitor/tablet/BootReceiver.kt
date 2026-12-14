package id.monitor.tablet

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED &&
            i.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        // Jangan menyalakan layanan bila pengguna belum pernah menekan Mulai:
        // aplikasi yang baru dipasang tidak boleh memantau apa pun.
        if (!Store.active(ctx)) return

        runCatching {
            ContextCompat.startForegroundService(
                ctx,
                // Tanpa EXTRA_CAMERA: pada Android 14+ kamera tidak boleh
                // dimulai dari BOOT_COMPLETED, jadi minta tipe "location" saja.
                Intent(ctx, MonitorService::class.java)
            )
        }
    }
}
