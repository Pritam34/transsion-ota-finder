# Transsion OTA Finder

Free, open-source **Full T-Card OTA** finder and verified `boot.img` / `init_boot.img` / `vendor_boot.img` / `vbmeta.img` extractor strictly for **Transsion Holdings** devices (**Infinix**, **TECNO**, and **Itel**).

Designed as a universal tool — run it on **any Android phone** (even if your Infinix, TECNO, or Itel device is bricked or won't boot) using built-in synthetic device profiles. No root required, zero ads, no embedded secrets or tokens.

## Highlights

- **43 live-verified models / 75 region presets** bundled in [catalog/models_presets.json](catalog/models_presets.json) (**Infinix:** 17 models / 31 regions · **TECNO:** 24 models / 42 regions · **Itel:** 2 models / 2 regions).
- **Direct Google Check-in Protobuf client** — queries `https://android.clients.google.com/checkin` using only `brand`, `model`, `device`, `product` region suffix (`OP`, `IN`, `GL`, `RU`, etc.) and an older synthetic build timestamp to fetch the latest active **Full T-Card OTA**.
- **Pure-Kotlin HTTP Range + ZIP64 + `CrAU v2` extractor** — parses the manifest with **~400 KB** of traffic and extracts only selected partitions (`boot`, `init_boot`, `vendor_boot`, `vbmeta`, `dtbo`, etc.) without downloading 7–10 GB archives. Supports `REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `REPLACE_ZSTD`, `ZERO`, and `DISCARD`.
- **Strict SHA-256 verification** — checks every operation blob hash plus final partition size and SHA-256 against the payload manifest before atomic save to `Downloads/TranssionOTAFinder/<folder>/` (`.img`, `.img.sha256`, `metadata.json`). Temp `.part` files are deleted immediately on any mismatch.
- **GitHub Catalog cache & `Try Older` archive support** — checks `catalog/models.json` before re-extracting and shows archived older builds when configured.
- **Oxygen Updater-inspired Material 3 UI** — Step-by-step **1. Company → 2. Model → 3. Region (+ Custom) → 4. Version (`Latest` / `Try Older`)**, **Copy Link** with `"Link copied"` toast, **Verify `.img`** local SHA-256 checker, toggleable **Live Debug** console, and **ADB/Shizuku Logcat OTA Grabber** fallback.

## Project Layout

```text
transsion-ota-finder/
├── android-app/              # Kotlin + Jetpack Compose Material 3 Android app (v1.1.0)
├── ota_finder/               # Zero-dep Python 3.14 CLI (Check-in, CrAU v2 Range extractor, catalog)
├── catalog/
│   ├── models.json           # GitHub-hosted verified image archive index
│   └── models_presets.json   # Live-verified Infinix / TECNO / Itel region presets
├── tests/                    # Unit tests (python3 -m unittest discover -s tests -v)
└── .github/workflows/
    ├── extract-ota.yml       # Cloud OTA extraction via payload-dumper-go (supports --old)
    └── build-apk.yml         # Android debug APK CI build
```

## GitHub Catalog URL (optional in app Debug tab)

```text
https://raw.githubusercontent.com/Pritam34/transsion-ota-finder/main/catalog/models.json
```

## Verified Examples

| Device | Build | Type / Size | Key Partitions |
| --- | --- | --- | --- |
| **Infinix GT 20 Pro (`X6871-OP`)** | `Tcard_X6871-16.3.0.155SP22-OP009PF001AZ_a15` | FULL · `8811.2 MB` | `boot` (`64 MB`, kernel `6.12.38-android16`, `ramdisk=0`), `vendor_boot` (`64 MB`, `vendor_ramdisk=32.02 MB`), no `init_boot` |
| **Infinix GT 30 Pro (`X6873-OP`)** | `Tcard_X6873-16.2.0.135SP15-OP006PF001AZ_a15` | FULL · `8709.8 MB` | `init_boot` (`8 MB`), `boot` (`64 MB`), `vendor_boot` (`64 MB`), `dtbo`, `vbmeta*` |

> **Note on older versions:** Live Google Check-in typically serves only the latest active Full T-Card OTA per `(brand, model, device, product)`. `Try Older` mode sweeps SDK 32–35 and queries archived builds indexed in `catalog/models.json`.

## Build Android App Locally

Requirements: JDK 17, Android SDK (`android-35`, `build-tools 35.0.0`), Gradle 8.11.1.

```bash
cd android-app
echo "sdk.dir=/path/to/android-sdk" > local.properties
gradle assembleDebug
```

APK output: `android-app/app/build/outputs/apk/debug/app-debug.apk`

## Python CLI Quick Start

```bash
python3 -m unittest discover -s tests -v
python3 -m ota_finder.cli inspect "https://android.googleapis.com/packages/ota-api/package/<id>.zip"
python3 -m ota_finder.cli extract "https://android.googleapis.com/packages/ota-api/package/<id>.zip" -p boot,vbmeta -o ./out
```
