# Transsion OTA Finder

Free, open-source **Full T-Card OTA** finder and SHA-256 verified firmware image extractor (`boot`, `init_boot`, `vendor_boot`, `vbmeta`, `dtbo`, etc.) strictly for **Transsion Holdings** devices (**Infinix**, **TECNO**, and **Itel**).

Designed as a universal tool — run it on **any Android phone** (even when your Infinix, TECNO, or Itel device is bricked or won't boot) using built-in synthetic device profiles. When opened directly on an Infinix, TECNO, or Itel phone, it auto-detects the device from `android.os.Build`. No root required, zero ads, no embedded secrets or tokens.

## What's New in v1.3.3

- **Cute Bubu & Dudu × Transsion Adaptive Icon (`Option 11A`)** — soft mint-cyan jelly shield featuring **Infinix**, **TECNO**, and **itel** badges, safe across `72dp` Circle, Squircle, and Rounded masks.
- **Liquid Glass UI & Animations** (`BubuGlass` design system inspired by our sibling detector app):
  - Translucent Liquid Glass cards with soft radial ambient backdrop (`System` / `Dark` / `Light`).
  - Clean **3-tab Floating Glass Pill Dock** (**Updates · Devices · Partitions**) with spring-sliding active pill, drag-to-switch, `HorizontalPager` swipe, and scroll auto-hide.
  - **iOS/HyperOS-style rubber-band overscroll** across all 3 tabs.
  - **Interactive peeking Bubu & Dudu mascot** (always on; tap to hop, reacts to idle/checking/found/warn/error) + skippable walking launch intro.
- **100% Real-Time Progress Overlay** — zero fake loops or oscillating percentages; streams manifest bytes in 16 KB chunks and shows real `bytesRead / totalBytes`, real stage ticks, and actual HTTP events.
- **Separate Actions on Updates Card** — **`Extract Images`** (HTTP Range manifest + selective partition extraction), **`Download Full OTA`** (system `DownloadManager` directly to `Downloads/TranssionOTAFinder/`), and **`Copy Link`** (`"Link copied"` toast).
- **Clean Settings Bottom Sheet** — Appearance mode, optional Archive Catalog URL, `Replay Intro`, and collapsed `Advanced` ADB/Logcat URL grabber.

## Highlights

- **43 live-verified models / 75 region presets** bundled in [catalog/models_presets.json](catalog/models_presets.json) (**Infinix:** 17/31 · **TECNO:** 24/42 · **Itel:** 2/2).
- **Step-by-step home screen:** `Company` → `Model` → `Region (+ Custom)` → `Version (Latest / Try Older)`.
- **Pure-Kotlin HTTP Range + ZIP64 + `CrAU v2` extractor:** fetches only ~400 KB for the manifest; extracts `REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `REPLACE_ZSTD`, `ZERO`, and `DISCARD`.
- **Strict SHA-256 verification** on every operation blob and final `.img` before atomic save (`.img`, `.img.sha256`, `metadata.json`). Temp `.part` files are deleted immediately on mismatch.
- **Auto-detect on Transsion hardware** — matches `Build.PRODUCT` / `Build.DEVICE` against presets automatically on launch, or loads `Build.*` directly if unlisted.

## Project Layout

```text
transsion-ota-finder/
├── android-app/              # Kotlin + Jetpack Compose Liquid Glass Android app (v1.3.3)
├── ota_finder/               # Zero-dep Python 3.14 CLI (Check-in, CrAU v2 Range extractor, catalog)
├── catalog/
│   ├── models.json           # GitHub-hosted verified image archive index
│   └── models_presets.json   # Live-verified Infinix / TECNO / Itel region presets
├── tests/                    # Unit tests (python3 -m unittest discover -s tests -v)
└── .github/workflows/
    ├── extract-ota.yml       # Cloud OTA extraction via payload-dumper-go (supports --old)
    └── build-apk.yml         # Android debug APK CI build
```

## Optional GitHub Archive Catalog URL (in app Settings)

```text
https://raw.githubusercontent.com/Pritam34/transsion-ota-finder/main/catalog/models.json
```

## Verified Examples

| Device | Build | Type / Size | Key Partitions |
| --- | --- | --- | --- |
| **Infinix GT 20 Pro (`X6871-OP`)** | `Tcard_X6871-16.3.0.155SP22-OP009PF001AZ_a15` | FULL · `8811.2 MB` | `boot` (`64 MB`, kernel `6.12.38-android16`, `ramdisk=0`), `vendor_boot` (`64 MB`, `vendor_ramdisk=32.02 MB`), no `init_boot` |
| **Infinix GT 30 Pro (`X6873-OP`)** | `Tcard_X6873-16.2.0.135SP15-OP006PF001AZ_a15` | FULL · `8709.8 MB` | `init_boot` (`8 MB`), `boot` (`64 MB`), `vendor_boot` (`64 MB`), `dtbo`, `vbmeta*` |

> **Why `Tcard_`?** On Transsion OS, `Tcard` (T-Flash / TF Card) is the full standalone recovery OTA package (`payload.bin` inside `.zip`). Note that live Google Check-in typically serves only the latest active Full OTA per `(brand, model, device, product)`.

## Build Android App Locally

Requirements: JDK 17, Android SDK (`android-35`, `build-tools 35.0.0`), Gradle 8.11.1.

```bash
cd android-app
echo "sdk.dir=/path/to/android-sdk" > local.properties
gradle assembleDebug
```

APK output: `android-app/app/build/outputs/apk/debug/app-debug.apk`
