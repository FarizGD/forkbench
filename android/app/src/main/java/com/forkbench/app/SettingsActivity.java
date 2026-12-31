package com.forkbench.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Native screen for Android-only features: the MCP server address and the plugin manager.
 */
public class SettingsActivity extends Activity {

    private static final int REQUEST_ADD_PLUGIN = 2001;
    private static final int MCP_FIRST_PORT = 3010;
    private static final String ANDROID_PREFS = "forkbench_android";
    private static final int COLOR_TEXT = Color.parseColor("#E6E8EB");
    private static final int COLOR_SUBTLE = Color.parseColor("#9AA0A6");
    private static final int COLOR_BG = Color.parseColor("#121418");

    private LinearLayout pluginList;
    private TextView emptyText;
    private TextView updateInfo;
    private Button downloadButton;
    private String latestApkUrl;
    private boolean changed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        // ----- MCP server -----
        root.addView(heading("MCP server"));
        boolean running = getIntent().getBooleanExtra("mcp_running", false);
        int port = getIntent().getIntExtra("mcp_port", -1);
        int effectivePort = port > 0 ? port : MCP_FIRST_PORT;
        boolean lan = getSharedPreferences(ANDROID_PREFS, MODE_PRIVATE).getBoolean("mcp_lan", false);
        String url = "http://127.0.0.1:" + effectivePort + "/mcp";
        String lanUrl = "http://" + localIpAddress() + ":" + effectivePort + "/mcp";
        TextView mcpInfo = body(
                "Status: " + (running ? "running" : "stopped") + "\n" +
                "Type: Streamable HTTP MCP (JSON-RPC over HTTP POST). No login needed.\n" +
                "Address: " + url + "\n" +
                (lan ? "Network address: " + lanUrl + "\n" : "") + "\n" +
                "The address shows a status page in the browser. That is normal: the MCP endpoint " +
                "answers to POST requests from an AI client.\n\n" +
                "Connect an AI client on this phone to " + url + ". " +
                "Keep the Forkbench app open while the client is connected.");
        mcpInfo.setTextIsSelectable(true);
        root.addView(mcpInfo);

        Button openMcp = new Button(this);
        openMcp.setText("Open MCP status page in browser");
        openMcp.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + effectivePort + "/mcp")));
            } catch (Exception e) {
                Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(openMcp);

        CheckBox startOnOpen = new CheckBox(this);
        startOnOpen.setText("Start the MCP server when the app opens");
        startOnOpen.setTextColor(COLOR_TEXT);
        startOnOpen.setChecked(getSharedPreferences(ANDROID_PREFS, MODE_PRIVATE).getBoolean("mcp_enabled", true));
        startOnOpen.setOnCheckedChangeListener((buttonView, isChecked) -> {
            getSharedPreferences(ANDROID_PREFS, MODE_PRIVATE).edit().putBoolean("mcp_enabled", isChecked).apply();
            Toast.makeText(this, "Restart the app to apply this change", Toast.LENGTH_SHORT).show();
        });
        root.addView(startOnOpen);

        CheckBox allowLan = new CheckBox(this);
        allowLan.setText("Also accept connections from other devices on the same Wi-Fi (no login)");
        allowLan.setTextColor(COLOR_TEXT);
        allowLan.setChecked(lan);
        allowLan.setOnCheckedChangeListener((buttonView, isChecked) -> {
            getSharedPreferences(ANDROID_PREFS, MODE_PRIVATE).edit().putBoolean("mcp_lan", isChecked).apply();
            Toast.makeText(this, "Restart the app to apply this change", Toast.LENGTH_SHORT).show();
        });
        root.addView(allowLan);

        // ----- Updates -----
        root.addView(heading("Updates"));
        updateInfo = body("Checking for updates...");
        root.addView(updateInfo);

        Button checkUpdates = new Button(this);
        checkUpdates.setText("Check for updates");
        checkUpdates.setOnClickListener(v -> checkForUpdates());
        root.addView(checkUpdates);

        downloadButton = new Button(this);
        downloadButton.setText("Download APK");
        downloadButton.setVisibility(View.GONE);
        downloadButton.setOnClickListener(v -> openLatestApk());
        root.addView(downloadButton);

        // ----- Plugins -----
        root.addView(heading("Plugins"));
        root.addView(body(
                "Plugins are .js files made for Blockbench. Add a plugin file from your device. " +
                "Enabled plugins load when the app starts. " +
                "Plugins that need a desktop computer (Node.js, Electron or file access outside the app) will not work."));

        Button add = new Button(this);
        add.setText("Add plugin (.js)");
        add.setOnClickListener(v -> pickPlugin());
        root.addView(add);

        emptyText = body("No plugins yet.");
        root.addView(emptyText);

        pluginList = new LinearLayout(this);
        pluginList.setOrientation(LinearLayout.VERTICAL);
        root.addView(pluginList);

        // ----- Local files -----
        root.addView(heading("Local files"));
        root.addView(body(
                "Open: use the normal Open button. The Android file picker lets you choose any folder.\n\n" +
                "Save and export: choose a file name, then pick any folder in the Android save screen. " +
                "The old automatic Downloads/Forkbench folder is not used now."));

        refreshPlugins();
        checkForUpdates();
    }

    private void checkForUpdates() {
        updateInfo.setText("Checking for updates...");
        downloadButton.setVisibility(View.GONE);
        latestApkUrl = null;
        UpdateChecker.check((release, error) -> {
            if (isFinishing() || isDestroyed()) return;
            if (error != null) {
                updateInfo.setText("Could not check for updates: " + error);
                return;
            }
            String current = BuildConfig.BUILD_NUMBER > 0
                    ? "build-" + BuildConfig.BUILD_NUMBER + "-" + BuildConfig.BUILD_ATTEMPT
                    : "local dev build";
            if (UpdateChecker.isNewer(release)) {
                updateInfo.setText(
                        "Update available: " + release.tag + "\n" +
                        "You have: " + current + "\n\n" +
                        "Download the APK, open it, and install it. Android may ask you to allow " +
                        "installs from this app.");
                latestApkUrl = release.apkUrl != null && !release.apkUrl.isEmpty()
                        ? release.apkUrl : release.pageUrl;
                if (latestApkUrl != null && !latestApkUrl.isEmpty()) {
                    downloadButton.setText("Download " + release.tag);
                    downloadButton.setVisibility(View.VISIBLE);
                }
            } else {
                updateInfo.setText("You have the latest build (" + current + ").");
            }
        });
    }

    private void openLatestApk() {
        if (latestApkUrl == null || latestApkUrl.isEmpty()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(latestApkUrl));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show();
        }
    }

    private TextView heading(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(COLOR_TEXT);
        view.setTextSize(20);
        int top = dp(24);
        view.setPadding(0, top, 0, dp(6));
        return view;
    }

    private TextView body(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(COLOR_SUBTLE);
        view.setTextSize(14);
        view.setLineSpacing(dp(2), 1f);
        view.setPadding(0, 0, 0, dp(8));
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Returns the phone's IPv4 address on Wi-Fi or mobile data, or "127.0.0.1" if none is found. */
    private String localIpAddress() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress address : Collections.list(nif.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }

    private void refreshPlugins() {
        pluginList.removeAllViews();
        List<String> names = PluginStore.list(this);
        emptyText.setVisibility(names.isEmpty() ? View.VISIBLE : View.GONE);

        for (String name : names) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(4), 0, dp(4));

            CheckBox enabled = new CheckBox(this);
            enabled.setText(name);
            enabled.setTextColor(COLOR_TEXT);
            enabled.setTextSize(15);
            enabled.setChecked(PluginStore.isEnabled(this, name));
            enabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
                PluginStore.setEnabled(this, name, isChecked);
                changed = true;
            });
            row.addView(enabled, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button remove = new Button(this);
            remove.setText("Remove");
            remove.setOnClickListener(v -> confirmRemove(name));
            row.addView(remove);

            pluginList.addView(row);
        }
    }

    private void pickPlugin() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/javascript", "text/javascript", "application/x-javascript", "text/plain", "*/*"
        });
        try {
            startActivityForResult(intent, REQUEST_ADD_PLUGIN);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker found", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmRemove(String name) {
        new AlertDialog.Builder(this)
                .setTitle("Remove plugin?")
                .setMessage(name + " will be deleted from this app.")
                .setPositiveButton("Remove", (dialog, which) -> {
                    PluginStore.delete(this, name);
                    changed = true;
                    refreshPlugins();
                    Toast.makeText(this, "Plugin removed", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_ADD_PLUGIN) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;

        Uri uri = data.getData();
        String displayName = null;
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) displayName = cursor.getString(index);
            }
        } catch (Exception ignored) {}

        if (displayName == null || displayName.trim().isEmpty()) {
            String last = uri.getLastPathSegment();
            displayName = last != null ? last : "plugin.js";
        }
        if (!displayName.toLowerCase(Locale.ROOT).endsWith(".js")) {
            Toast.makeText(this, "Pick a .js plugin file", Toast.LENGTH_LONG).show();
            return;
        }

        try {
            String stored = PluginStore.add(this, uri, displayName);
            changed = true;
            refreshPlugins();
            Toast.makeText(this, "Added " + stored, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Could not add plugin: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void finish() {
        setResult(changed ? RESULT_OK : RESULT_CANCELED);
        super.finish();
    }
}
