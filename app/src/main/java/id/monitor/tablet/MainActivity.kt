package id.monitor.tablet

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val fine = 100
    private val bg = 101
    private val cam = 102
    private val notif = 103

    private var pendingStart = false

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.activity_main)

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            if (notifOk()) askFine() else askNotif()
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { ignoreBattery() }
        findViewById<Button>(R.id.btnAuto).setOnClickListener { openAutostart() }
    }

    override fun onResume() {
        super.onResume()
        if (pendingStart && granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            pendingStart = false
            start()
            return
        }
        // Sesudah boot di Android 14+ service hanya boleh bertipe "location".
        // Membuka aplikasi sekali mengembalikan tipe kamera, tanpa perlu
        // menekan tombol apa pun bila semua izin sudah ada.
        if (Store.active(this) && allGranted() && !pendingStart) start()
    }

    private fun allGranted() = notifOk() &&
        granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
        granted(Manifest.permission.CAMERA) &&
        (Build.VERSION.SDK_INT < 29 ||
            granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    private fun notifOk() = Build.VERSION.SDK_INT < 33 ||
        granted(Manifest.permission.POST_NOTIFICATIONS)

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun status(t: String) = findViewById<TextView>(R.id.txtStatus).setText(t)

    private fun askNotif() = ActivityCompat.requestPermissions(
        this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), notif
    )

    private fun askFine() {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            askCam()
            return
        }
        ActivityCompat.requestPermissions(
            this,
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ),
            fine
        )
    }

    private fun askCam() {
        if (!granted(Manifest.permission.CAMERA)) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), cam)
        } else askBg()
    }

    /**
     * Sejak Android 11 izin lokasi latar belakang tidak bisa diminta lewat
     * dialog: sistem langsung menolaknya. Satu-satunya jalan adalah halaman
     * izin aplikasi, lalu Lokasi -> Izinkan sepanjang waktu. Sesudah pengguna
     * kembali, onResume melanjutkan ke start().
     */
    private fun askBg() {
        val p = Manifest.permission.ACCESS_BACKGROUND_LOCATION
        // Sebelum Android 10 izin ini belum ada; langsung mulai saja.
        if (Build.VERSION.SDK_INT < 29 || granted(p)) {
            start()
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            pendingStart = true
            status("Di halaman izin: ketuk Izin, lalu Lokasi, pilih Izinkan sepanjang waktu. Kembali ke sini untuk menyelesaikan.")
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(p), bg)
        }
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        when (c) {
            notif -> askFine()
            fine -> askCam()
            cam -> askBg()
            bg -> if (granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) start()
            else status("Izin lokasi sepanjang waktu belum diberikan. Tekan Mulai lagi.")
        }
    }

    private fun start() {
        Store.setActive(this, true)
        val ok = runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, MonitorService::class.java)
                    .putExtra(MonitorService.EXTRA_CAMERA, true)
            )
        }.isSuccess
        status(
            if (ok) "Aktif. Matikan optimasi baterai dan aktifkan autostart, lalu reboot tablet."
            else "Service ditolak sistem. Izinkan lokasi sepanjang waktu lebih dulu."
        )
    }

    private fun ignoreBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
    }

    private fun openAutostart() {
        val targets = listOf(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            ),
            ComponentName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppListActivity"
            ),
            ComponentName(
                "com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
            )
        )
        for (c in targets) {
            val i = Intent().setComponent(c)
            if (packageManager.resolveActivity(i, 0) != null) {
                runCatching { startActivity(i) }
                return
            }
        }
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }
}
