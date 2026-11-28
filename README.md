# NordClean

A free, ad-free, privacy-first Android storage cleaner by Kutija. All scanning stays on-device. Kotlin, Jetpack Compose and Material You. Android 11–16 (API 30–36).

## Download

**[Download the latest NordClean APK](https://github.com/tdavor/NordClean/releases/latest)** · [All versions](https://github.com/tdavor/NordClean/releases)

Android 11 or later. This is a debug-signed test build. Download the APK, open it on your phone and allow installation from the chosen source if Android asks. Only install from this official repository. Device testing is still pending. Debug signatures can differ between CI builds; if Android rejects the update, uninstall the previous debug build first (this resets NordClean settings).

## Features
- Duplicate images (SHA-256 of accessible bytes) and visually similar photos (64-bit dHash).
- Review individual photos and request system-confirmed deletion; keep a copy of each exact group.
- Large media, old downloads and APKs in accessible documents; empty folders in explicitly granted SAF trees.
- App storage/cache statistics with Usage Access; select multiple apps, review total cache and follow guided manual cleaning through Android App info. The report compares available cache statistics before and after the session. No Shizuku, root or Accessibility Service.
- Dynamic colors, dark theme, English, Swedish and Croatian system/app languages.

## Access and limits
No INTERNET, analytics, all-files access, accessibility service or root. Android 14+ may grant selected media only. Use the document picker for inaccessible downloads; Android may disallow selecting the Download root. App inventory is limited to visible packages. SHA-256 compares readable bytes, which Android can redact; visual matches are not exact matches. Storage categories can overlap. No automatic cache clearing or file deletion. Empty folders are reported for manual review only. Document deletion requires explicit confirmation and provider write support. No release signing keys in this repository.

## Build
Install JDK 17, Android SDK 36 and Gradle 8.13, then run:
```sh
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```
GitHub Actions builds a debug APK; a successful main build publishes a new versioned GitHub release when the version changes. Debug APK is for testing, not Play distribution. Device QA is required before public release.

Support: https://buymeacoffee.com/wjkrddbhyx
