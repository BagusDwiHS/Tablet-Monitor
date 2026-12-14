# Pemantau Tablet

Aplikasi Android pendamping untuk proyek Supabase `ydbfopzfmabrdlmgxzpc`.
Service latar depan mengirim lokasi tiap 5 menit dan satu foto kamera depan
tiap 15 menit. Target Android 8.0+ (minSdk 26), Kotlin, tanpa Compose.

## Isi

| Berkas | Isi |
|---|---|
| `app/build.gradle.kts` | modul app, plugin Kotlin + serialization |
| `build.gradle.kts` | versi AGP 8.7.0 / Kotlin 2.0.21 |
| `app/src/main/AndroidManifest.xml` | izin, activity, service, receiver |
| `MainActivity.kt` | urutan izin, tombol baterai & autostart |
| `MonitorService.kt` | foreground service: lokasi + foto |
| `Api.kt` | REST Supabase (devices, locations, photos, storage) |
| `Store.kt` | device_id di SharedPreferences, level baterai |
| `BootReceiver.kt` | nyalakan ulang setelah boot / update |
| `.github/workflows/build-apk.yml` | APK dibangun di GitHub Actions |

## Build

Android Studio: buka folder ini, tunggu Gradle sync, lalu
**Build → Build Bundle(s)/APK(s) → Build APK(s)**.

Terminal (JDK 17 + Android SDK, isi `local.properties` dengan `sdk.dir=...`):

```bash
./gradlew assembleDebug
```

Hasil: `app/build/outputs/apk/debug/app-debug.apk`.

Alternatif tanpa memasang SDK: push ke GitHub, workflow `Build APK` menjalankan
`assembleDebug` di runner Ubuntu dan mengunggah `app-debug-apk` sebagai
artifact.

## Pemasangan di tablet

1. Pasang APK, buka aplikasi.
2. Tekan **Mulai pemantauan**, ikuti urutannya: notifikasi → lokasi → kamera →
   lokasi sepanjang waktu. Di Android 11+ langkah terakhir membuka halaman
   izin aplikasi; pilih **Izin → Lokasi → Izinkan sepanjang waktu**, lalu
   kembali — aplikasi meneruskan sendiri ke `start()`.
3. Tekan **Matikan optimasi baterai**, izinkan.
4. Tekan **Buka pengaturan autostart**, aktifkan aplikasi ini.
5. Di Supabase → Table Editor → `devices`, isi `user_id` baris tablet dengan
   UUID akun dashboard.
6. Reboot tablet; notifikasi "Pemantauan aktif" harus muncul sendiri.

## Yang sudah ditangani

- **Izin lokasi latar belakang** tidak bisa lewat dialog di Android 11+ (sistem
  langsung menolak). Aplikasi membuka halaman izin aplikasi dan melanjutkan
  sesudah pengguna kembali (`pendingStart` + `onResume`).
- **Daftar perangkat yang gagal** (jaringan mati saat boot) dicoba ulang tiap
  60 detik, bukan menyerah sekali lalu diam.
- **Tipe foreground service kamera** diminta hanya bila service dinyalakan dari
  tombol Mulai (Android 14+ melarang kamera dari `BOOT_COMPLETED`). Sesudah
  boot service berjalan dengan tipe `location` saja dan notifikasinya berbunyi
  "Buka aplikasi sekali untuk mengaktifkan kamera"; cukup membuka aplikasi
  untuk mengembalikan tipe kamera — tidak perlu menekan tombol.
- **`BootReceiver` tidak menyalakan apa pun** sebelum pengguna menekan Mulai
  (`Store.active`), jadi aplikasi yang baru dipasang tidak memantau diam-diam.
- **Dua proses foto tidak tumpang tindih**: pengambilan berjalan berurutan di
  satu coroutine, batas waktu 4 detik membungkus akuisisi gambar saja (bukan
  unggahan), kamera dan ImageReader selalu ditutup di `finally`.
- Foto hanya diambil saat layar menyala (`isInteractive`), karena kamera
  sering gagal dibuka saat layar mati.
- Xiaomi/Oppo/Vivo: autostart wajib; tanpa itu service dimatikan sistem.

## Yang belum bisa dipastikan tanpa perangkat

- **Kode belum pernah dikompilasi di sini** (tidak ada shell di aplikasi ini).
  Kesalahan kompilasi pertama paling mungkin ada di `MonitorService.kt`
  (camera2) atau pada nama kolom Supabase di bawah.
- Nama kolom tabel Supabase (`devices.name/id`, `locations.device_id/lat/lon/
  accuracy/battery`, `photos.device_id/storage_path`) harus cocok dengan skema
  yang sudah ada; kalau tidak, insert ditolak dan hanya terlihat di log.
- `devices` harus punya default untuk `user_id` (atau boleh kosong) supaya
  insert `{"name": ...}` dari tablet berhasil.
- Bucket Storage harus bernama `photos`.

## Catatan keamanan

`Api.kt` memuat **secret key** Supabase sesuai rancangan (tablet memakai secret,
dashboard memakai publishable). Kunci itu bisa dibaca siapa pun yang membongkar
APK, jadi jangan beredarkan APK ini. Bila bocor: Supabase → Settings → API Keys
→ putar kunci.
