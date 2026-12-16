# Sapu Jejak

[English](README.en.md) · [Bahasa Indonesia](README.md)

![Sapu Jejak screenshots: home, Photo Info, and the Cover Area editor](docs/screenshots.jpg)

A lightweight Android app in 5 languages (Indonesian, English, Japanese,
Russian, Spanish) that sweeps traces from your photos before you share
them: read EXIF data, strip metadata, and cover sensitive areas.
Written in native Java without AndroidX. The APK is about 58 KB, works
fully offline, and asks for no internet permission; your original photo
is never modified.

Latest source version: **1.9**. Published APKs are on the
[Releases](https://github.com/HayaseMSA/sapu-jejak/releases) page.

## Features

- **Photo Info** — see the phone make/model, lens, capture time, GPS
  location, resolution, file size, and metadata tag count of a photo.
- **Strip Metadata** — save a metadata-free copy to your gallery
  (Pictures/SapuJejak folder); the original stays untouched.
- **Cover Area** — paint over sensitive areas such as license plates,
  faces, or house numbers with **Blur**, **Mosaic**, **Solid** (with a
  color eyedropper), and **Erase** brushes to restore original pixels.
- ibisPaint-style editor: offset and brush-size preview, adjustable
  feathered edges, undo/redo, zoom, and a Save button that stays
  disabled until something changes. Metadata is stripped on save too,
  so one edit is enough.

## Requirements

- Android 8.0 (API 26) or above.
- No internet permission. On Android 9 and below the app asks for
  storage permission only to save the clean copy to the public gallery.

## Building from source

You need JDK 17 and Android SDK platform 34 + build-tools 34.0.0.
Adjust the paths in `build.sh`, then run:

```bash
./build.sh
```

The built APK lands in the folder above the project folder. A debug
signing key is generated automatically on the first build and is not
included in this repository.

## License

[MIT](LICENSE) © 2026 HayaseMSA.
