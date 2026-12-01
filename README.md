# Floating Assistant (Auto-Build APK via GitHub Actions / Android Studio)

## Cara 1: Build Otomatis via GitHub (Langsung dari HP, Tanpa Laptop)
1. Buat repository baru di GitHub (contoh: `FloatingAssistant`).
2. Ekstrak file ZIP ini, lalu upload seluruh isi folder `FloatingAssistant` (termasuk folder `.github/workflows/build.yml`) ke repository GitHub tersebut.
3. Buka tab **Actions** di repository GitHub kamu, pilih workflow **Build Android APK**, lalu klik **Run workflow** (atau otomatis berjalan saat upload/push).
4. Tunggu ~2 menit hingga centang hijau muncul, lalu scroll ke bawah ke bagian **Artifacts** dan klik **FloatingAssistant-Debug-APK** untuk mengunduh file `app-debug.apk` siap instal!

## Cara 2: Build via Android Studio di Laptop Windows
1. Ekstrak file ZIP ini.
2. Buka folder `FloatingAssistant` di Android Studio.
3. Tunggu Gradle Sync selesai, lalu pilih **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

## Catatan v4
- Perbaikan crash Android 14: tipe foreground service `specialUse` saat start, naik ke `mediaProjection` hanya setelah izin tangkap layar disetujui.
- Ditambah callback MediaProjection (wajib di Android 14), `proguard-rules.pro`, dan `.gitignore`.
