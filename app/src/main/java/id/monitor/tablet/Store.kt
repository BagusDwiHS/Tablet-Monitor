package id.monitor.tablet

import android.content.Context
import androidx.core.content.edit

object Store {
    private const val PREF = "monitor_prefs"
    private const val K_DEVICE = "device_id"
    private const val K_ACTIVE = "active"

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun deviceId(ctx: Context): String? = p(ctx).getString(K_DEVICE, null)

    fun setDeviceId(ctx: Context, id: String) = p(ctx).edit { putString(K_DEVICE, id) }

    /** Pengguna sudah pernah menekan Mulai; pemantauan memang diinginkan. */
    fun active(ctx: Context): Boolean = p(ctx).getBoolean(K_ACTIVE, false)

    fun setActive(ctx: Context, on: Boolean) = p(ctx).edit { putBoolean(K_ACTIVE, on) }

    fun battery(ctx: Context): Int {
        val bm = ctx.getSystemService(android.os.BatteryManager::class.java) ?: return -1
        val lvl = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (lvl in 0..100) lvl else -1
    }
}
