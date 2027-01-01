package com.forkbench.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {

    private static final String TAG = "Forkbench";
    private static final String APP_ORIGIN = "appassets.androidplatform.net";
    // The web build is copied into assets/www/ by sync-web.sh, and "/assets/" maps to the
    // assets folder root. So the page URL must include the "www/" part.
    private static final String START_URL = "https://" + APP_ORIGIN + "/assets/www/index.html";
    private static final int REQUEST_FILE_CHOOSER = 1001;
    private static final int REQUEST_SAVE_DOCUMENT = 1002;
    private static final int REQUEST_SETTINGS = 1003;
    private static final String ANDROID_PREFS = "forkbench_android";

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private WebViewAssetLoader assetLoader;
    private McpServer mcpServer;
    private byte[] pendingSaveBytes;
    private String pendingSaveName;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackgroundColor(0xFF121418);

        webView = new WebView(this);
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webView.setBackgroundColor(0xFF121418);
        root.addView(webView);
        setContentView(root);

        // Let the page draw behind the system bars, then pad the root layout by the real
        // insets. WebView can ignore its own padding, but a FrameLayout moves its child
        // inside its padding.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        // Blockbench opens links with window.open(); we catch that and use the system browser.
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);

        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .addPathHandler("/plugins/", path -> servePlugin(path))
                .build();

        webView.addJavascriptInterface(new DownloadBridge(), "ForkbenchAndroid");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                android.webkit.WebResourceResponse response = assetLoader.shouldInterceptRequest(request.getUrl());
                if (response != null) return response;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("https".equals(uri.getScheme()) && APP_ORIGIN.equals(uri.getHost())) {
                    return false;
                }
                openExternal(uri);
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                view.evaluateJavascript(DOWNLOAD_SHIM, null);
                super.onPageStarted(view, url, favicon);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.evaluateJavascript(ANDROID_BUTTON_SHIM, null);
                loadEnabledPlugins(view);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d(TAG, message.message() + " @ " + message.lineNumber() + " " + message.sourceId());
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(Intent.createChooser(intent, "Select file"), REQUEST_FILE_CHOOSER);
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                // Read the target URL from the new window, then hand it to the system browser.
                WebView temp = new WebView(MainActivity.this);
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                        openExternal(request.getUrl());
                        v.post(v::destroy);
                        return true;
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                if (url.startsWith("blob:") || url.startsWith("data:")) return; // handled by the JS shim
                try {
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                    request.addRequestHeader("User-Agent", userAgent);
                    request.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url));
                    request.setMimeType(mimeType);
                    String name = URLUtil.guessFileName(url, contentDisposition, mimeType);
                    request.setTitle(name);
                    request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Forkbench/" + name);
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    dm.enqueue(request);
                    Toast.makeText(MainActivity.this, "Downloading " + name, Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Log.e(TAG, "Download failed", e);
                    openExternal(Uri.parse(url));
                }
            }
        });

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != 0) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != 0) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 3);
        }

        // Keep the app alive in the background with an ongoing notification.
        Intent serviceIntent = new Intent(this, ForegroundService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }

        boolean mcpEnabled = getSharedPreferences(ANDROID_PREFS, MODE_PRIVATE).getBoolean("mcp_enabled", true);
        boolean mcpLan = getSharedPreferences(ANDROID_PREFS, MODE_PRIVATE).getBoolean("mcp_lan", false);
        if (mcpEnabled) {
            mcpServer = new McpServer(this::runJsSync, mcpLan);
            mcpServer.start();
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(START_URL);
        }
    }

    @Override
    protected void onDestroy() {
        if (mcpServer != null) mcpServer.stop();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_SAVE_DOCUMENT) {
            byte[] bytes = pendingSaveBytes;
            String name = pendingSaveName;
            pendingSaveBytes = null;
            pendingSaveName = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && bytes != null) {
                try (OutputStream out = getContentResolver().openOutputStream(data.getData(), "w")) {
                    if (out == null) throw new IOException("Cannot open output stream");
                    out.write(bytes);
                    Toast.makeText(this, "Saved " + name, Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Log.e(TAG, "Save failed", e);
                    Toast.makeText(this, "Could not save file", Toast.LENGTH_LONG).show();
                }
            } else {
                Toast.makeText(this, "Save cancelled", Toast.LENGTH_SHORT).show();
            }
            return;
        }

        if (requestCode == REQUEST_SETTINGS) {
            if (resultCode == RESULT_OK && webView != null) webView.reload();
            return;
        }

        if (requestCode != REQUEST_FILE_CHOOSER || filePathCallback == null) return;

        Uri[] results = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int count = data.getClipData().getItemCount();
                results = new Uri[count];
                for (int i = 0; i < count; i++) {
                    results[i] = data.getClipData().getItemAt(i).getUri();
                }
            } else if (data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
        }
        filePathCallback.onReceiveValue(results);
        filePathCallback = null;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    private void openExternal(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "No app can open " + uri, e);
        }
    }

    /**
     * Receives exported files from the web app and stores them in the public Downloads/Forkbench folder.
     */
    private class DownloadBridge {
        @JavascriptInterface
        public void saveBase64(String name, String mimeType, String base64) {
            try {
                String safeName = (name == null || name.trim().isEmpty()) ? "file" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
                byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                String mime = (mimeType == null || mimeType.isEmpty()) ? "application/octet-stream" : mimeType;
                // Show the Android save screen so the user can pick any folder.
                runOnUiThread(() -> startSaveDocument(safeName, mime, bytes));
            } catch (Exception e) {
                Log.e(TAG, "saveBase64 failed", e);
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Could not save file", Toast.LENGTH_LONG).show());
            }
        }

        @JavascriptInterface
        public void openSettings() {
            runOnUiThread(() -> {
                Intent intent = new Intent(MainActivity.this, SettingsActivity.class);
                intent.putExtra("mcp_running", mcpServer != null && mcpServer.isRunning());
                intent.putExtra("mcp_port", mcpServer != null ? mcpServer.getPort() : -1);
                startActivityForResult(intent, REQUEST_SETTINGS);
            });
        }
    }

    /** Serves /plugins/<name>.js from the app's private plugins folder. */
    private android.webkit.WebResourceResponse servePlugin(String path) {
        // WebViewAssetLoader strips the "/plugins/" prefix, so path is usually just "name.js".
        if (path == null) return null;
        String name = path;
        if (name.startsWith("/plugins/")) name = name.substring("/plugins/".length());
        while (name.startsWith("/")) name = name.substring(1);
        if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.contains("..") || !name.endsWith(".js")) return null;
        File file = new File(PluginStore.dir(this), name);
        if (!file.isFile()) return null;
        try {
            HashMap<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            return new android.webkit.WebResourceResponse("application/javascript", "utf-8", 200, "OK",
                    headers, new FileInputStream(file));
        } catch (IOException e) {
            return null;
        }
    }

    /** Runs a script in the page and waits for the string result. Call it from a background thread. */
    private String runJsSync(String js) {
        if (webView == null) return null;
        CountDownLatch latch = new CountDownLatch(1);
        String[] result = new String[1];
        webView.post(() -> {
            try {
                webView.evaluateJavascript(js, value -> {
                    result[0] = decodeJsString(value);
                    latch.countDown();
                });
            } catch (Exception e) {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return result[0];
    }

    private static String decodeJsString(String value) {
        if (value == null || value.equals("null")) return null;
        try {
            JSONArray array = new JSONArray("[" + value + "]");
            return array.isNull(0) ? null : array.getString(0);
        } catch (Exception e) {
            return null;
        }
    }

    private void startSaveDocument(String name, String mime, byte[] bytes) {
        if (pendingSaveBytes != null) {
            Toast.makeText(this, "Finish the current save first", Toast.LENGTH_SHORT).show();
            return;
        }
        pendingSaveBytes = bytes;
        pendingSaveName = name;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        intent.putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(intent, REQUEST_SAVE_DOCUMENT);
        } catch (Exception e) {
            pendingSaveBytes = null;
            pendingSaveName = null;
            Log.e(TAG, "No document picker", e);
            Toast.makeText(this, "No file picker found", Toast.LENGTH_LONG).show();
        }
    }

    /** Loads the enabled plugins from the app's plugins folder into the page. */
    private void loadEnabledPlugins(WebView view) {
        List<String> names = PluginStore.enabled(this);
        if (names.isEmpty()) return;
        view.evaluateJavascript(buildPluginLoaderJs(names), null);
    }

    static String buildPluginLoaderJs(List<String> names) {
        StringBuilder js = new StringBuilder();
        js.append("(function(){var names=").append(new JSONArray(names).toString()).append(";");
        js.append("if(!window.__fbPluginsQueued) window.__fbPluginsQueued={};");
        js.append("function ready(){return window.Blockbench && window.Plugin && window.Plugins && Plugins.registered;}");
        js.append("names.forEach(function(name){ if(window.__fbPluginsQueued[name]) return; window.__fbPluginsQueued[name]=true;");
        js.append("var id=name.replace(/\\.js$/i,'');");
        js.append("(function wait(){ if(!ready()){ setTimeout(wait,300); return; }");
        js.append("fetch(location.origin+'/plugins/'+encodeURIComponent(name),{cache:'no-store'})");
        js.append(".then(function(r){ if(!r.ok) throw new Error('HTTP '+r.status); return r.text(); })");
        js.append(".then(function(src){ try {");
        js.append("var p=new Plugin('unknown',{title:id,author:'Local',version:'1.0.0'}); p.source='file'; p.installed=true; Plugins.registered.unknown=p;");
        js.append("var fn=new Function('requireNativeModule','require', src+'\\n//# sourceURL=PLUGINS/(Plugin):'+id+'.js'); fn(undefined, undefined);");
        js.append("if(Plugins.registered.unknown===p) delete Plugins.registered.unknown;");
        js.append("console.log('[Forkbench] Plugin loaded: '+id+', registered: '+Object.keys(Plugins.registered).join(','));");
        js.append("} catch(e){ console.error('[Forkbench] Plugin failed: '+id, e); } })");
        js.append(".catch(function(e){ console.error('[Forkbench] Plugin fetch failed: '+id, e); });");
        js.append("})(); }); })();");
        return js.toString();
    }

    /** Adds a small Android button to the page header. It opens the native settings screen. */
    private static final String ANDROID_BUTTON_SHIM =
            "(function(){" +
            "function add(){ if(document.getElementById('android_settings_button')) return true; var header=document.querySelector('header'); if(!header) return false;" +
            "var b=document.createElement('div'); b.id='android_settings_button'; b.className='tool'; b.title='Forkbench Android: plugins and MCP';" +
            "b.innerHTML='<i class=\"material-icons icon\">android</i>';" +
            "b.style.cssText='display:flex;align-items:center;justify-content:center;height:100%;padding:0 10px;cursor:pointer;flex:0 0 auto;';" +
            "b.addEventListener('click', function(ev){ ev.preventDefault(); ev.stopPropagation(); try{ ForkbenchAndroid.openSettings(); }catch(e){ console.error(e); } });" +
            "header.insertBefore(b, header.firstChild); return true; }" +
            "if(add()) return; var tries=0; var t=setInterval(function(){ if(add() || ++tries>75) clearInterval(t); }, 200);" +
            "})();";

    /**
     * Turns blob downloads (file-saver in the web app) into calls to the Android bridge.
     */
    private static final String DOWNLOAD_SHIM =
            "(function(){" +
            "if (window.__forkbenchDownloadShim) return; window.__forkbenchDownloadShim = true;" +
            "var blobMap = new Map();" +
            "var origCreate = URL.createObjectURL.bind(URL);" +
            "URL.createObjectURL = function(b){ var u = origCreate(b); try { if (b instanceof Blob) blobMap.set(u, b); } catch(e){} return u; };" +
            "function saveBlob(blob, name) {" +
            "  var reader = new FileReader();" +
            "  reader.onload = function() {" +
            "    try {" +
            "      var res = String(reader.result);" +
            "      var idx = res.indexOf(',');" +
            "      ForkbenchAndroid.saveBase64(name || 'file', blob.type || 'application/octet-stream', res.substring(idx + 1));" +
            "    } catch (e) { console.error('forkbench-save', e); }" +
            "  };" +
            "  reader.readAsDataURL(blob);" +
            "}" +
            "function handle(anchor) {" +
            "  if (!anchor || !(anchor instanceof HTMLAnchorElement) || !anchor.hasAttribute('download')) return false;" +
            "  var href = anchor.href || '';" +
            "  if (href.indexOf('blob:') !== 0) return false;" +
            "  var name = anchor.getAttribute('download') || 'file';" +
            "  var blob = blobMap.get(href);" +
            "  if (blob) { saveBlob(blob, name); return true; }" +
            "  fetch(href).then(function(r){ return r.blob(); }).then(function(b){ saveBlob(b, name); }).catch(function(e){ console.error('forkbench-save', e); });" +
            "  return true;" +
            "}" +
            "var origDispatch = EventTarget.prototype.dispatchEvent;" +
            "EventTarget.prototype.dispatchEvent = function(ev) {" +
            "  if (ev && ev.type === 'click' && this instanceof HTMLAnchorElement && handle(this)) return true;" +
            "  return origDispatch.call(this, ev);" +
            "};" +
            "var origClick = HTMLAnchorElement.prototype.click;" +
            "HTMLAnchorElement.prototype.click = function() {" +
            "  if (handle(this)) return;" +
            "  return origClick.apply(this, arguments);" +
            "};" +
            "})();";

    @SuppressWarnings("unused")
    private String guessMime(String name) {
        String ext = MimeTypeMap.getFileExtensionFromUrl(name);
        return ext == null ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
    }
}
