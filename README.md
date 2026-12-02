# Icon Pack Background Updater

An Android utility that automatically exports your currently active **Icon Pack Studio** theme into a standalone icon pack APK (`dev.vibecoder.iconpackupdater.pack`) and silently updates it in the background — **no root, no ADB, and no Shizuku required**.

## How it works

1. **Direct Icon Rendering:** Queries Icon Pack Studio's exported `IconGeneratorProvider` (`content://ginlemon.iconpackstudio.iconprovider`) to read the current theme revision (`getIconsRevision`) and render themed PNG icons for all installed launchable apps.
2. **Incremental Caching:** Caches rendered PNGs per `(revision, package, activity, appVersionCode)` so installing a single new app re-renders only that 1 icon and rebuilds the APK in ~1–2 seconds.
3. **On-Device APK Assembly & Signing:**
   - Bundles a clean, zero-permission `:pack-template` APK compiled from source inside this repo.
   - Patches `android:versionCode` in-place inside binary `AndroidManifest.xml` (`AxmlVersionPatcher`).
   - Writes `assets/appfilter.xml`, `res/raw/appfilter.xml`, `assets/drawable.xml`, `res/raw/drawable.xml`, a 2×2 mosaic launcher icon, and 4-byte aligned `STORED` `resources.arsc` + icon PNGs.
   - Signs the APK on-device with a locally generated persistent RSA-2048 X.509 certificate using Google `apksig` (APK Signature Scheme v1 + v2 + v3).
4. **Silent Background Updates:** Uses Android's `PackageInstaller` with `UPDATE_PACKAGES_WITHOUT_USER_ACTION` and `USER_ACTION_NOT_REQUIRED`. After confirming the first installation once, all subsequent updates install silently in the background and survive reboots.
5. **Triggers & Samsung Theme Park Integration:**
   - Periodic `WorkManager` check every 15 minutes (zero persistent notification) for installed/updated/removed apps and IPS theme revision changes, plus an optional instant foreground monitor.
   - Optional automatic **Samsung Good Lock Theme Park** sync (`Refresh Samsung Theme Park`) so newly installed apps automatically pick up their styled icons in Samsung One UI Recents.

## Project structure

- `:app` — **Icon Pack Background Updater** (`dev.vibecoder.iconpackupdater`), Jetpack Compose + Material 3 Expressive UI, build/sign engine, silent installer, WorkManager triggers, and Theme Park sync bridge.
- `:pack-template` — Clean zero-permission icon pack template APK (`dev.vibecoder.iconpackupdater.pack`) with 1,500 pre-allocated drawable slots and standard launcher intent filters, automatically synced into `:app` assets at build time.

## Building

Requires JDK 17+ and Android SDK (API 36).

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

## First-time setup on device

1. Install **Icon Pack Background Updater** and make sure **Icon Pack Studio** has an active theme applied.
2. Grant **Install unknown apps** (and set battery to **Unrestricted** on Samsung One UI).
3. Tap **Build & Install Icon Pack** and confirm the one-time installation of **IPS Auto Pack**.
4. Apply **IPS Auto Pack** in your launcher (or in **Samsung Good Lock → Theme Park → Icon** for One UI Recents).

> **Note on Google Play Protect:** Because each rebuilt APK has a unique on-device SHA-256 hash, Google Play Protect's real-time scanning ("App scan recommended") may interrupt silent background updates unless scanning is disabled in Play Store → Play Protect settings.

## Debugging

Structured logs are written both to Logcat (`adb logcat -s IPBU:*`) and a rolling file at:

```text
/sdcard/Android/data/dev.vibecoder.iconpackupdater/files/debug.log
```
