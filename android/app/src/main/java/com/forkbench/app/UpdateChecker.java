package com.forkbench.app;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks the latest GitHub release of FarizGD/forkbench for a newer build.
 * Release tags look like build-&lt;run number&gt;-&lt;run attempt&gt;.
 */
public final class UpdateChecker {

    private static final String LATEST_URL =
            "https://api.github.com/repos/FarizGD/forkbench/releases/latest";
    private static final Pattern TAG = Pattern.compile("^build-(\\d+)-(\\d+)$");

    private UpdateChecker() {}

    public static final class Release {
        public final String tag;
        public final int run;
        public final int attempt;
        public final String apkUrl;
        public final String pageUrl;

        Release(String tag, int run, int attempt, String apkUrl, String pageUrl) {
            this.tag = tag;
            this.run = run;
            this.attempt = attempt;
            this.apkUrl = apkUrl;
            this.pageUrl = pageUrl;
        }
    }

    public interface Callback {
        void onResult(Release release, String error);
    }

    /** Fetches the latest release on a background thread and calls back on the main thread. */
    public static void check(Callback callback) {
        new Thread(() -> {
            Release release = null;
            String error = null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(LATEST_URL).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "Forkbench-Android");
                int code = conn.getResponseCode();
                if (code != 200) throw new IOException("GitHub returned HTTP " + code);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                }
                JSONObject json = new JSONObject(sb.toString());
                String tag = json.optString("tag_name", "");
                Matcher m = TAG.matcher(tag);
                if (!m.matches()) throw new IOException("Latest release has an unknown tag: " + tag);
                String apkUrl = null;
                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        if (asset.optString("name", "").endsWith(".apk")) {
                            apkUrl = asset.optString("browser_download_url", null);
                            break;
                        }
                    }
                }
                release = new Release(tag, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                        apkUrl, json.optString("html_url", ""));
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            } finally {
                if (conn != null) conn.disconnect();
            }
            final Release result = release;
            final String message = error;
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(result, message));
        }).start();
    }

    /** True when the release is newer than the running build. */
    public static boolean isNewer(Release release) {
        int run = BuildConfig.BUILD_NUMBER;
        int attempt = BuildConfig.BUILD_ATTEMPT;
        return release.run > run || (release.run == run && release.attempt > attempt);
    }
}
