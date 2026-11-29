# NordClean

A free, ad-free, privacy-first Android storage cleaner by Kutija. All scanning stays on-device. Kotlin, Jetpack Compose and Material You. Android 11–16 (API 30–36).

## Download

**[Download the latest NordClean APK](https://github.com/tdavor/NordClean/releases/latest)** · [All versions](https://github.com/tdavor/NordClean/releases)

Android 11 or later. Releases before 1.2.0 are debug-signed test builds. Starting with 1.2.0, public releases require persistent signing. Download the APK, open it on your phone and allow installation from the chosen source if Android asks. Only install from this official repository. Device testing is still pending. Debug signatures can differ between CI builds; if Android rejects the update, uninstall the previous debug build first (this resets NordClean settings).

## Features
- Duplicate images (SHA-256 of accessible bytes) and visually similar photos (64-bit dHash).
- Review individual photos and request system-confirmed deletion; keep a copy of each exact group.
- Large media, old downloads and APKs in accessible documents; empty folders in explicitly granted SAF trees.
- App storage/cache statistics with Usage Access; select multiple apps, review total cache and follow guided manual cleaning through Android App info. The report compares available cache statistics before and after the session. No Shizuku, root or Accessibility Service.
- Dynamic colors, dark theme, English, Swedish and Croatian system/app languages.

## Access and limits
No analytics, all-files access, accessibility service or root. Internet is used only for GitHub release checks and downloads; file and app-cache analysis stays on-device. Android 14+ may grant selected media only. Use the document picker for inaccessible downloads; Android may disallow selecting the Download root. App inventory is limited to visible packages. SHA-256 compares readable bytes, which Android can redact; visual matches are not exact matches. Storage categories can overlap. No automatic cache clearing or file deletion. Empty folders are reported for manual review only. Document deletion requires explicit confirmation and provider write support. No release signing keys in this repository.

## Build
Install JDK 17, Android SDK 36 and Gradle 8.13, then run:
```sh
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```
GitHub Actions builds a debug APK; a successful main build publishes a new signed GitHub release when the version changes and signing secrets are configured. Debug APK is for testing, not Play distribution. Device QA is required before public release.

Support: https://buymeacoffee.com/wjkrddbhyx

## About and updates
Author: Kutija — t.davor@gmail.com. Automatic update checks on startup can be disabled in About. The GitHub updater validates the SHA-256 digest, expected app identity, version code and installed signing certificate before invoking Android PackageInstaller. Google Play installations use Play for updates. Android may still require confirmation or Play Protect verification. No silent bypass is attempted.

## Persistent release signing (maintainer setup)
For Ubuntu/Linux with JDK 17 and authenticated GitHub CLI, run `bash scripts/setup-release-signing.sh` from the repository root. The helper creates the key outside the repo and uploads encrypted GitHub Actions secrets. It refuses to overwrite an existing key secret. Alternatively, create and securely back up a dedicated NordClean PKCS12 keystore locally. Example (keytool prompts for a password):

```sh
keytool -genkeypair -storetype PKCS12 -keystore nordclean-release.p12 -alias nordclean -keyalg RSA -keysize 3072 -validity 10000
```

Configure repository Actions secrets: NORDCLEAN_KEYSTORE_B64 (base64 of the keystore), NORDCLEAN_KEYSTORE_PASSWORD, NORDCLEAN_KEY_ALIAS (nordclean), NORDCLEAN_KEY_PASSWORD. Never commit the keystore or passwords. Only the main-branch release job uses these secrets; PR tests remain debug builds. The release job intentionally refuses publication if signing is not configured. Keep the same key for every subsequent release. Migration from older debug-signed builds may require one uninstall/reinstall, resetting NordClean settings; do not uninstall other apps.

## Smart Cleaning 1.3
Color-coded dashboard, browser-only guided cache cleaning, screenshot review and batch deletion (up to 500; favorites and exact duplicate groups excluded from batch), unused apps with 30/60/90-day filters, protected apps/files and local cleaning history. File scans run through WorkManager and save an atomic local snapshot. Optional daily scan while charging is best-effort; Android may defer or stop it, especially for long jobs. No deletion in background. Browser cleaning never requests clear storage. Usage history is limited to visible apps and available Android records. No guarantee that clearing another app's cache preserves every login.

### 1.3.1
Fix screenshot batch confirmation being composed outside the visible viewport; retain selections on cancellation and compact long filenames.
