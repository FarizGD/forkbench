# Forkbench for Android

A native Android wrapper for Forkbench. The app bundles the Blockbench web app and runs it
in an Android `WebView`, with the phone layout of Blockbench enabled automatically.

## Build

Requirements: JDK 17, Node.js, and the Android SDK (platform 35, build-tools 35.0.0), or Android Studio.

The web app files are not kept in git. Build them and copy them into the Android assets folder
first, then build the APK:

```bash
npm ci
./android/sync-web.sh
cd android
./gradlew assembleDebug
```

The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.

## Update the web app

After changing files in `js/`, `css/` or `assets/`, rebuild and copy the web files into the
Android assets folder:

```bash
./sync-web.sh
```

Run it from the repository root after `npm ci`.

## What the app adds on top of the web app

- Assets are served through `https://appassets.androidplatform.net/assets/www/` with `WebViewAssetLoader`. The page URL is `https://appassets.androidplatform.net/assets/www/index.html`.
- System bar and keyboard insets are applied so the UI does not draw under the status bar.
- Exported files (`.bbmodel`, textures, models, zips, images) are saved to `Downloads/Forkbench/`.
- Opening files uses the system file picker.
- External links open in the system browser.
- The back button goes back in the web app history first.
