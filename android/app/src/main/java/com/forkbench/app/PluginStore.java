package com.forkbench.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps Blockbench plugin files (.js) in the app's private files folder and
 * remembers which ones are enabled.
 */
final class PluginStore {

    private PluginStore() {}

    static File dir(Context context) {
        File d = new File(context.getFilesDir(), "plugins");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static List<String> list(Context context) {
        List<String> names = new ArrayList<>();
        File[] files = dir(context).listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().toLowerCase().endsWith(".js")) {
                    names.add(f.getName());
                }
            }
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("forkbench_plugins", Context.MODE_PRIVATE);
    }

    private static Set<String> enabledSet(Context context) {
        Set<String> existing = new HashSet<>(list(context));
        Set<String> saved = prefs(context).getStringSet("enabled", null);
        if (saved == null) return existing;
        Set<String> out = new HashSet<>(saved);
        out.retainAll(existing);
        return out;
    }

    static boolean isEnabled(Context context, String name) {
        return enabledSet(context).contains(name);
    }

    static void setEnabled(Context context, String name, boolean enabled) {
        Set<String> s = enabledSet(context);
        if (enabled) s.add(name);
        else s.remove(name);
        prefs(context).edit().putStringSet("enabled", s).apply();
    }

    static List<String> enabled(Context context) {
        List<String> out = new ArrayList<>();
        Set<String> s = enabledSet(context);
        for (String name : list(context)) {
            if (s.contains(name)) out.add(name);
        }
        return out;
    }

    /** Copies the picked document into the plugins folder. Returns the stored file name. */
    static String add(Context context, Uri uri, String displayName) throws Exception {
        String base = (displayName == null || displayName.trim().isEmpty()) ? "plugin.js" : displayName.trim();
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!base.toLowerCase().endsWith(".js")) base = base + ".js";

        File target = new File(dir(context), base);
        if (target.exists()) {
            String stem = base.substring(0, base.length() - 3);
            int n = 2;
            while (target.exists()) {
                target = new File(dir(context), stem + "-" + n + ".js");
                n++;
            }
        }

        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("Cannot open the selected file");
            try (FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            }
        }

        setEnabled(context, target.getName(), true);
        return target.getName();
    }

    static void delete(Context context, String name) {
        File file = new File(dir(context), name);
        if (file.exists()) file.delete();
        setEnabled(context, name, false);
    }
}
