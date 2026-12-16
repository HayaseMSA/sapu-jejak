# Sapu Jejak

[English](README.en.md) · [Bahasa Indonesia](README.md)

![Tangkapan layar Sapu Jejak: beranda, Info Foto, dan editor Tutupi Area](docs/screenshots.jpg)

Aplikasi Android ringan dalam 5 bahasa (Indonesia, English, 日本語,
Русский, Español) untuk membersihkan jejak pada foto sebelum dibagikan:
baca EXIF, hapus metadata, dan tutupi area sensitif. Ditulis native
Java tanpa AndroidX. Ukuran APK sekitar 58 KB, bekerja sepenuhnya
offline, dan tidak meminta izin internet; foto asli tidak pernah diubah.

Versi sumber terbaru: **1.9**. APK versi terbit tersedia di halaman
[Releases](https://github.com/HayaseMSA/sapu-jejak/releases).

> **English summary:** Sapu Jejak is a lightweight Android app (about
> 58 KB, fully offline, no internet permission, 5 languages, Android 8.0+)
> that sweeps traces from your photos before you share them: read EXIF
> data, strip metadata, and cover sensitive areas with blur, mosaic, or
> solid brushes. Your original photo is never modified. Download the APK
> from [Releases](https://github.com/HayaseMSA/sapu-jejak/releases).

## Fitur

- **Info Foto** — lihat merek/tipe HP, lensa, waktu diambil, lokasi GPS,
  resolusi, ukuran berkas, dan jumlah tag metadata pada foto.
- **Bersihkan Metadata** — simpan salinan tanpa metadata ke galeri
  (folder Pictures/SapuJejak); foto asli tetap utuh.
- **Tutupi Area** — coret area sensitif seperti plat nomor, wajah, atau
  nomor rumah dengan kuas **Blur**, **Mosaik**, **Solid** (ada pipet
  warna), dan **Hapus** untuk mengembalikan piksel asli.
- Editor model ibisPaint: pratinjau offset dan ukuran kuas, tepian
  halus yang bisa diatur, undo/redo, perbesar, dan tombol Simpan yang
  nonaktif sampai ada perubahan. Metadata ikut terhapus saat disimpan,
  jadi cukup sekali edit.

## Syarat

- Android 8.0 (API 26) ke atas.
- Tanpa izin internet. Di Android 9 ke bawah aplikasi meminta izin
  penyimpanan hanya untuk menyimpan salinan bersih ke galeri publik.

## Membangun dari sumber

Butuh JDK 17 dan Android SDK platform 34 + build-tools 34.0.0.
Sesuaikan path di `build.sh`, lalu jalankan:

```bash
./build.sh
```

APK hasil build ada di folder di atas folder proyek. Kunci penandatanganan
debug dibuat otomatis saat build pertama dan tidak ikut di repo ini.

## Lisensi

[MIT](LICENSE) © 2026 HayaseMSA.
