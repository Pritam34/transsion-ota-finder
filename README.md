# Transsion OTA Finder

Free, open-source **Full T-Card OTA** finder and SHA-256 verified firmware image extractor (`boot`, `init_boot`, `vendor_boot`, `vbmeta`, `dtbo`, etc.) strictly for **Transsion Holdings** devices (**Infinix**, **TECNO**, and **Itel**).

Designed as a universal tool — run it on **any Android phone** (even when your Infinix, TECNO, or Itel device is bricked or won't boot) using built-in synthetic device profiles. When opened directly on an Infinix, TECNO, or Itel phone, it auto-detects the device from `android.os.Build`. No root required, zero ads, no embedded secrets or tokens.

## What's New in v1.4.0

- **Signed Release Build** — official `Arundhara Mods` release APK (`Transsion-OTA-v1.4.0.apk`, `8.2 MB`, no debug build tag).
- **Built-in GitHub Release Updater** — checks `Pritam34/transsion-ota-finder/releases/latest` quietly on launch (and manually in **Settings & About**), downloads via HTTPS with real byte progress, verifies package name, and launches the system installer via scoped `FileProvider`.
- **About & Support Section** — GitHub, Telegram (`@arundhara`), Donate via UPI (`arundhara@upi` + Copy), and `Submit This Device` (pre-filled GitHub Issue).
- **Expanded Verified Catalog (`49 models / 87 regions`)** — added **Infinix Note 50X 5G+** (`X6857-OP` Global `9106.5 MB` & `X6857B-IN` India `8097.4 MB`), **Note 50S 5G+** (`X6870`), **Note 50 Pro+ 5G** (`X6856`), **GT 30 5G** (`X6876`), **Hot 60 Pro+** (`X6886`), and `X6858-RU`.

## Highlights

- **49 live-verified models / 87 region presets** bundled in [catalog/models_presets.json](catalog/models_presets.json) (**Infinix:** 23/43 · **TECNO:** 24/42 · **Itel:** 2/2).
- **Step-by-step home screen:** `Company` → `Model` → `Region (+ Custom)` → `Version (Latest / Try Older)`.
- **Pure-Kotlin HTTP Range + ZIP64 + `CrAU v2` extractor:** fetches only ~400 KB for the manifest; extracts `REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `REPLACE_ZSTD`, `ZERO`, and `DISCARD`.
- **Strict SHA-256 verification** on every operation blob and final `.img` before atomic save (`.img`, `.img.sha256`, `metadata.json`). Temp `.part` files are deleted immediately on mismatch.
- **Auto-detect on Transsion hardware** — matches `Build.PRODUCT` / `Build.DEVICE` against presets automatically on launch, or loads `Build.*` directly if unlisted.

## Project Layout

```text
transsion-ota-finder/
├── android-app/              # Kotlin + Jetpack Compose Liquid Glass Android app (v1.4.0)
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
