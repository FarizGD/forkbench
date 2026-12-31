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

All builds are signed with the same key in `android/keystore/forkbench.jks`. A new build installs over the old one without an uninstall. Do not change or delete this key, or Android will refuse the next update. Builds made before this key was added used a random debug key, so uninstall the old app one time before you install a new build.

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
- Opening files uses the system file picker. You can pick any folder.
- Saving and exporting (`.bbmodel`, textures, models, zips, images) uses the Android save screen. You pick the file name and any folder.
- A native MCP server listens on `http://127.0.0.1:3010/mcp` (Streamable HTTP MCP, JSON-RPC over HTTP POST, no login). It answers POST with JSON or SSE, returns `Mcp-Session-Id` on `initialize`, handles batches, and serves a status page for browser GET. It gives MCP clients tools to read and edit the open model: `get_project_info`, `list_elements`, `create_cube`, `update_cube`, `select_elements`, `delete_elements`, `list_textures`. If port 3010 is busy, the app tries 3011 to 3020. Settings has an option to also listen on the Wi-Fi address (no login) so other devices on the same network can connect. Keep the app open while a client is connected.
- A native plugin manager stores Blockbench `.js` plugins in the app's private folder and loads the enabled ones when the page starts. ES module plugins (`import` statements) and desktop-only plugins do not work.
- Tap the small Android icon in the page header to open the native settings screen (MCP address, MCP switch, update checker, plugin list, add and remove plugin).
- The settings screen has an update checker. It asks the GitHub API for the latest release (`FarizGD/forkbench`) and compares the tag `build-<run number>-<run attempt>` with the build number inside the app. If a newer build exists, it shows a download button that opens the APK link in the browser. CI passes the run number and attempt to Gradle as `-PbuildNumber` and `-PbuildAttempt`, which sets the app version and `BuildConfig` fields. Local builds have version `0-0` and count as older than any release.
- External links open in the system browser.
- The back button goes back in the web app history first.
