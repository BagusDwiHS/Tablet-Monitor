package id.monitor.tablet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class MonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fused: FusedLocationProviderClient
    private var cb: LocationCallback? = null
    private var loop: Job? = null

    @Volatile
    private var deviceId: String? = null

    @Volatile
    private var cameraReady = false

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        deviceId = Store.deviceId(this)
    }

    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        // Tipe kamera hanya diminta bila aplikasi sendiri yang menyalakan
        // service (tombol Mulai), atau di Android yang belum melarang kamera
        // dari BOOT_COMPLETED. Selain itu sistem menolaknya.
        val wantCamera = i?.getBooleanExtra(EXTRA_CAMERA, false) == true ||
            Build.VERSION.SDK_INT < 34

        if (!goForeground(wantCamera)) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Tekan Mulai berulang kali tidak boleh menambah loop foto atau
        // pendaftaran lokasi kedua.
        if (cb == null) track()
        if (loop?.isActive != true) loop = scope.launch {
            var id = deviceId
            while (id == null && isActive) {
                id = register()
                if (id == null) delay(RETRY_MS)
            }
            val fixed = id ?: return@launch

            while (isActive) {
                // Tanpa tipe foreground "camera" sistem menolak akses kamera,
                // dan kamera sering gagal dibuka saat layar mati.
                if (cameraReady && isScreenOn()) capture(fixed)
                delay(PHOTO_MS)
            }
        }
        return START_STICKY
    }

    /**
     * Service harus masuk latar depan segera. Bila tipe "camera" ditolak
     * sistem (service dinyalakan dari latar belakang, mis. sesudah
     * BOOT_COMPLETED), turun ke "location" saja supaya pelacakan tetap hidup;
     * tipe kamera didapat lagi saat aplikasi dibuka dan tombol Mulai ditekan.
     */
    private fun goForeground(wantCamera: Boolean): Boolean {
        // Tipe "camera" baru ada sejak Android 11. Di Android 8–10 kamera boleh
        // dipakai dari latar depan biasa.
        if (Build.VERSION.SDK_INT < 30) {
            cameraReady = true
            return runCatching {
                startForeground(NOTIF_ID, buildNotif(cameraReady = true))
            }.isSuccess
        }

        if (wantCamera) {
            val both = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (runCatching {
                    startForeground(NOTIF_ID, buildNotif(cameraReady = true), both)
                }.isSuccess
            ) {
                cameraReady = true
                return true
            }
        }

        cameraReady = false
        return runCatching {
            startForeground(
                NOTIF_ID,
                buildNotif(cameraReady = false),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        }.isSuccess
    }

    private suspend fun register(): String? {
        val id = Api.register("tablet-${Build.MODEL}") ?: return null
        Store.setDeviceId(this, id)
        deviceId = id
        return id
    }

    private fun isScreenOn() =
        getSystemService(PowerManager::class.java).isInteractive

    private fun track() {
        val callback = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) {
                val loc = r.lastLocation ?: return
                val id = deviceId ?: return
                scope.launch { Api.postLocation(this@MonitorService, loc, id) }
            }
        }

        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, LOC_MS)
            .setMinUpdateDistanceMeters(25f)
            .build()

        // Tanpa izin lokasi requestLocationUpdates melempar SecurityException.
        // cb hanya diisi bila berhasil, supaya panggilan berikutnya mencoba lagi.
        runCatching {
            fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
        }.onSuccess { cb = callback }
    }

    /**
     * Satu foto per panggilan. Batas waktu hanya membungkus akuisisi gambar,
     * bukan unggahannya, supaya unggahan lambat tidak memotong pengambilan.
     * Kamera selalu ditutup sebelum unggahan mulai.
     */
    private suspend fun capture(deviceId: String) {
        val jpeg = withContext(Dispatchers.Main) {
            withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { grabJpeg() }
        } ?: return
        Api.uploadPhoto(jpeg, deviceId)
    }

    private suspend fun grabJpeg(): ByteArray? {
        val mgr = getSystemService(CameraManager::class.java)
        val handler = Handler(Looper.getMainLooper())
        var cam: CameraDevice? = null
        var reader: ImageReader? = null
        try {
            val camId = mgr.cameraIdList.firstOrNull { cid ->
                mgr.getCameraCharacteristics(cid)
                    .get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_FRONT
            } ?: return null

            val map = mgr.getCameraCharacteristics(camId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: return null
            val size = map.getOutputSizes(ImageFormat.JPEG)
                .minByOrNull { it.width * it.height }
                ?: return null

            val latch = CompletableDeferred<ByteArray?>()
            val img = ImageReader.newInstance(
                size.width, size.height, ImageFormat.JPEG, 1
            )
            reader = img
            img.setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage()
                    ?: return@setOnImageAvailableListener
                val bytes = try {
                    val buf = image.planes[0].buffer
                    ByteArray(buf.remaining()).also { buf.get(it) }
                } finally {
                    image.close()
                }
                if (!latch.isCompleted) latch.complete(bytes)
            }, handler)

            val device = suspendCancellableCoroutine<CameraDevice?> { c ->
                mgr.openCamera(camId, object : CameraDevice.StateCallback() {
                    override fun onOpened(d: CameraDevice) {
                        if (c.isActive) c.resume(d) else d.close()
                    }

                    override fun onDisconnected(d: CameraDevice) = d.close()

                    override fun onError(d: CameraDevice, e: Int) {
                        d.close()
                        if (c.isActive) c.resume(null)
                    }
                }, handler)
            } ?: return null
            cam = device

            val surface = img.surface
            val req = device
                .createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                .apply { addTarget(surface) }
                .build()

            device.createCaptureSession(
                listOf(surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        runCatching { s.capture(req, null, handler) }
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) = Unit
                },
                handler
            )

            return latch.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { cam?.close() }
            runCatching { reader?.close() }
        }
    }

    private fun buildNotif(cameraReady: Boolean): Notification {
        val ch = "monitor"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    ch, "Pemantauan", NotificationManager.IMPORTANCE_MIN
                )
            )
        }
        val text = if (cameraReady) {
            "Lokasi dan foto dikirim berkala"
        } else {
            "Lokasi aktif. Buka aplikasi sekali untuk mengaktifkan kamera"
        }
        return NotificationCompat.Builder(this, ch)
            .setContentTitle("Pemantauan aktif")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        cb?.let { c -> runCatching { fused.removeLocationUpdates(c) } }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        const val NOTIF_ID = 1001
        const val EXTRA_CAMERA = "camera"
        const val LOC_MS = 5 * 60_000L
        const val PHOTO_MS = 15 * 60_000L
        const val RETRY_MS = 60_000L
        const val CAPTURE_TIMEOUT_MS = 4000L
    }
}
