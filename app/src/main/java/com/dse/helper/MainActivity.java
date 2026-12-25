package com.dse.helper;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.util.Base64;
import android.view.KeyEvent;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;
import java.io.File;
import java.io.FileOutputStream;

public class MainActivity extends Activity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQUEST = 1001;
    // Drive-select save (test, 2026-12-23): pending file waiting for the
    // system document picker result.
    private static final int CREATE_DOC_REQUEST = 1002;
    private byte[] pendingDriveBytes;
    private String pendingDriveName;
    // Document upload location (v2.1.13): pending WebView
    // geolocation prompt waiting for the Android runtime permission.
    private static final int GEO_PERMISSION_REQUEST = 1003;
    private GeolocationPermissions.Callback geoCallback;
    private String geoOrigin;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        // Test build only: homepage animation video autoplays (muted, local asset).
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        // v2.1.16b: never serve a cached index.html — after an APK update the
        // app data (incl. WebView cache) survives, so LOAD_DEFAULT could keep
        // showing the OLD page and a fix would never reach the phone.
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setSupportMultipleWindows(true);
        // Document upload location (v2.1.13).
        s.setGeolocationEnabled(true);
        // Durable loading (v2.1.7): the app is served from a real https address
        // inside the phone (WebViewAssetLoader) instead of a local file
        // (file:///android_asset/...). A file:// page is forbidden by Android
        // from reaching the internet, which is why the update check (and
        // Firebase sign-in) silently failed. From an https origin the page
        // behaves like a normal website: fetch/XHR work, so the
        // setAllow*FromFileURLs override from v2.1.5 is no longer needed.
        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    // v2.1.15: AB Bank pages (Live + Cards links) open INSIDE the
                    // app so the user stays in DSE Helper; Back returns to the app.
                    // Every other domain still opens in the external browser.
                    if (isAbbl(uri)) {
                        view.loadUrl(uri.toString());
                        return true;
                    }
                    openExternal(uri);
                    return true;
                }
                return false;
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                // Without this, <input type="file"> (profile photo) does nothing in a WebView.
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = filePathCallback;
                Intent intent = fileChooserParams.createIntent();
                try {
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST);
                } catch (ActivityNotFoundException e) {
                    MainActivity.this.filePathCallback = null;
                    return false;
                }
                return true;
            }

            // Document upload location (v2.1.13): the page asks
            // for geolocation only when a customer document is uploaded.
            // Grant the WebView prompt only after the Android runtime
            // permission; denying it just means no location is stored.
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback callback) {
                boolean granted =
                        checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                                == android.content.pm.PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                                == android.content.pm.PackageManager.PERMISSION_GRANTED;
                if (granted) {
                    callback.invoke(origin, true, false);
                    return;
                }
                geoCallback = callback;
                geoOrigin = origin;
                requestPermissions(new String[] {
                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                }, GEO_PERMISSION_REQUEST);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                WebView temp = new WebView(view.getContext());
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                        Uri u = request.getUrl();
                        // v2.1.15: target=_blank abbl.com links (Live + Cards)
                        // open in the MAIN WebView, not the browser.
                        if (isAbbl(u)) {
                            view.loadUrl(u.toString());
                            return true;
                        }
                        openExternal(u);
                        return true;
                    }
                });
                ((WebView.WebViewTransport) resultMsg.obj).setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });
        // Native share sheet (v2.1.12): navigator.share() does not reliably open
        // the system share sheet from inside a WebView, so the page calls this
        // bridge instead. It fires a normal ACTION_SEND chooser with every app
        // the phone offers (WhatsApp, Facebook, Messenger, ...).
        webView.addJavascriptInterface(new ShareBridge(), "DSEShare");
        // In-app update (v2.1.14): downloads the APK inside the app and
        // opens the system installer (see UpdateBridge below).
        webView.addJavascriptInterface(new UpdateBridge(), "DSEUpdate");
        // The address MUST come from WebViewAssetLoader.DEFAULT_DOMAIN
        // ("appassets.androidplatform.net" in webkit 1.12.0) - hardcoding the
        // old documented address "appassets.androidx.webkit.internal" broke
        // v2.1.7: the loader did not recognise the URL, the WebView tried a
        // real DNS lookup for it and failed (ERR_NAME_NOT_RESOLVED).
        webView.loadUrl("https://" + WebViewAssetLoader.DEFAULT_DOMAIN + "/assets/index.html");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == GEO_PERMISSION_REQUEST && geoCallback != null) {
            boolean granted = false;
            for (int r : grantResults) {
                if (r == android.content.pm.PackageManager.PERMISSION_GRANTED) granted = true;
            }
            geoCallback.invoke(geoOrigin, granted, false);
            geoCallback = null;
            geoOrigin = null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                String dataString = data.getDataString();
                if (dataString != null) results = new Uri[]{Uri.parse(dataString)};
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
        if (requestCode == CREATE_DOC_REQUEST) {
            byte[] bytes = pendingDriveBytes;
            String name = pendingDriveName;
            pendingDriveBytes = null;
            pendingDriveName = null;
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                driveResult("cancel");
                return;
            }
            if (bytes == null) {
                driveResult("error");
                return;
            }
            final Uri uri = data.getData();
            final byte[] payload = bytes;
            final String fname = name;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    boolean ok = false;
                    try {
                        java.io.OutputStream os = getContentResolver().openOutputStream(uri, "w");
                        if (os != null) {
                            os.write(payload);
                            os.flush();
                            os.close();
                            ok = true;
                        }
                    } catch (Exception e) { ok = false; }
                    final boolean saved = ok;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            android.widget.Toast.makeText(MainActivity.this,
                                    saved ? "Drive-\u09a4\u09c7 \u09b8\u09c7\u09ad \u09b9\u09af\u09bc\u09c7\u099b\u09c7 \u2713 " + (fname == null ? "" : fname)
                                          : "\u09b8\u09c7\u09ad \u0995\u09b0\u09be \u09af\u09be\u09af\u09bc\u09a8\u09bf\u0964 \u0986\u09ac\u09be\u09b0 \u099a\u09c7\u09b7\u09cd\u099f\u09be \u0995\u09b0\u09c1\u09a8\u0964",
                                    android.widget.Toast.LENGTH_LONG).show();
                            driveResult(saved ? "ok" : "error");
                        }
                    });
                }
            }).start();
        }
    }

    // Report the Drive picker outcome back to the page (Bengali message
    // is shown by the page; a toast is also shown natively above).
    private void driveResult(final String status) {
        if (webView == null) return;
        webView.post(new Runnable() {
            @Override
            public void run() {
                try {
                    webView.evaluateJavascript(
                            "window.__dseDriveResult && window.__dseDriveResult('" + status + "')", null);
                } catch (Exception ignored) {}
            }
        });
    }

    private void openExternal(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            startActivity(intent);
        } catch (Exception ignored) {}
    }

    // v2.1.15: only abbl.com and www.abbl.com stay inside the WebView.
    // Subdomains (e.g. internet banking) and every other site stay external.
    private boolean isAbbl(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
        String host = uri.getHost();
        return "abbl.com".equals(host) || "www.abbl.com".equals(host);
    }

    private class ShareBridge {
        @JavascriptInterface
        public void share(final String title, final String text, final String url) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String body = text == null ? "" : text;
                        if (url != null && url.length() > 0) body = body + "\n" + url;
                        Intent intent = new Intent(Intent.ACTION_SEND);
                        intent.setType("text/plain");
                        if (title != null) intent.putExtra(Intent.EXTRA_SUBJECT, title);
                        intent.putExtra(Intent.EXTRA_TEXT, body);
                        startActivity(Intent.createChooser(intent, title));
                    } catch (Exception ignored) {}
                }
            });
        }

        // Long-text share (v2.1.17): the JS->Java bridge cuts a single call at
        // ~4KB (the World card share is ~7KB, so its tail + footer never
        // reached WhatsApp). The page splits long text into <=3500-byte
        // chunks and calls shareLong for each; the chunks are reassembled
        // here and shared once, in order, when the last chunk arrives.
        private final StringBuilder shareBuf = new StringBuilder();
        @JavascriptInterface
        public void shareLong(final String title, final String chunk, final int index, final int total) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (index == 0) shareBuf.setLength(0);
                        if (chunk != null) shareBuf.append(chunk);
                        if (index >= total - 1) {
                            String body = shareBuf.toString();
                            shareBuf.setLength(0);
                            Intent intent = new Intent(Intent.ACTION_SEND);
                            intent.setType("text/plain");
                            if (title != null) intent.putExtra(Intent.EXTRA_SUBJECT, title);
                            intent.putExtra(Intent.EXTRA_TEXT, body);
                            startActivity(Intent.createChooser(intent, title));
                        }
                    } catch (Exception ignored) {}
                }
            });
        }

        // Share a notification photo (v2.1.13): the page passes the photo as a
        // JPEG data URL. It is written to the cache dir and shared through a
        // FileProvider content URI, so WhatsApp/Facebook/Messenger receive the
        // actual image (a file:// URI would be rejected on Android 7+).
        // On any failure, fall back to the text-only share sheet.
        @JavascriptInterface
        public void shareImage(final String title, final String text, final String dataUrl) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String b64 = dataUrl;
                        int comma = dataUrl.indexOf(',');
                        if (comma >= 0) b64 = dataUrl.substring(comma + 1);
                        byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                        File dir = new File(getCacheDir(), "shared");
                        dir.mkdirs();
                        File f = new File(dir, "dse-share.jpg");
                        FileOutputStream fos = new FileOutputStream(f);
                        fos.write(bytes);
                        fos.close();
                        android.net.Uri uri = FileProvider.getUriForFile(MainActivity.this, "com.dse.helper.fileprovider", f);
                        Intent intent = new Intent(Intent.ACTION_SEND);
                        intent.setType("image/jpeg");
                        if (title != null) intent.putExtra(Intent.EXTRA_SUBJECT, title);
                        intent.putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
                        intent.putExtra(Intent.EXTRA_STREAM, uri);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(intent, title));
                    } catch (Exception e) {
                        share(title, text, "");
                    }
                }
            });
        }

        @JavascriptInterface
        public void shareFile(final String title, final String filename, final String mime, final String dataUrl) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String b64 = dataUrl;
                        int comma = dataUrl.indexOf(',');
                        if (comma >= 0) b64 = dataUrl.substring(comma + 1);
                        byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                        File dir = new File(getCacheDir(), "shared");
                        dir.mkdirs();
                        String safe = (filename == null || filename.isEmpty()) ? "dse-file" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                        File f = new File(dir, safe);
                        FileOutputStream fos = new FileOutputStream(f);
                        fos.write(bytes);
                        fos.close();
                        android.net.Uri uri = FileProvider.getUriForFile(MainActivity.this, "com.dse.helper.fileprovider", f);
                        Intent intent = new Intent(Intent.ACTION_SEND);
                        intent.setType((mime == null || mime.isEmpty()) ? "application/octet-stream" : mime);
                        if (title != null) intent.putExtra(Intent.EXTRA_SUBJECT, title);
                        intent.putExtra(Intent.EXTRA_STREAM, uri);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(intent, title));
                    } catch (Exception e) {
                        share(title, filename, "");
                    }
                }
            });
        }

        @JavascriptInterface
        public void downloadFile(final String filename, final String mime, final String dataUrl) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String b64 = dataUrl;
                        int comma = dataUrl.indexOf(',');
                        if (comma >= 0) b64 = dataUrl.substring(comma + 1);
                        byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                        String safe = (filename == null || filename.isEmpty()) ? "dse-file" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                        String mt = (mime == null || mime.isEmpty()) ? "application/octet-stream" : mime;
                        boolean saved = false;
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            try {
                                android.content.ContentValues values = new android.content.ContentValues();
                                values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safe);
                                values.put(android.provider.MediaStore.Downloads.MIME_TYPE, mt);
                                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 1);
                                android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                                if (uri != null) {
                                    java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                                    os.write(bytes);
                                    os.close();
                                    values.clear();
                                    values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0);
                                    getContentResolver().update(uri, values, null, null);
                                    saved = true;
                                }
                            } catch (Exception e) { saved = false; }
                        }
                        if (!saved) {
                            File dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                            if (dir == null) dir = new File(getCacheDir(), "downloads");
                            dir.mkdirs();
                            File f = new File(dir, safe);
                            FileOutputStream fos = new FileOutputStream(f);
                            fos.write(bytes);
                            fos.close();
                            saved = true;
                        }
                        if (saved) {
                            android.widget.Toast.makeText(MainActivity.this, "Downloaded: " + safe, android.widget.Toast.LENGTH_LONG).show();
                        } else {
                            throw new Exception("save failed");
                        }
                    } catch (Exception e) {
                        try { shareFile(filename, filename, mime, dataUrl); } catch (Exception e2) {}
                    }
                }
            });
        }

        @JavascriptInterface
        public void downloadUrl(final String url, final String filename) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    boolean saved = false;
                    String safe = (filename == null || filename.isEmpty()) ? "ab-form.pdf" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                    try {
                        java.net.URL u = new java.net.URL(url);
                        java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                        c.setConnectTimeout(30000);
                        c.setReadTimeout(60000);
                        c.setInstanceFollowRedirects(true);
                        c.setRequestProperty("User-Agent", "Mozilla/5.0");
                        int code = c.getResponseCode();
                        if (code >= 200 && code < 300) {
                            java.io.InputStream in = c.getInputStream();
                            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) > 0) baos.write(buf, 0, n);
                            in.close();
                            byte[] bytes = baos.toByteArray();
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                try {
                                    android.content.ContentValues values = new android.content.ContentValues();
                                    values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safe);
                                    values.put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/pdf");
                                    values.put(android.provider.MediaStore.Downloads.IS_PENDING, 1);
                                    android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                                    if (uri != null) {
                                        java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                                        os.write(bytes);
                                        os.close();
                                        values.clear();
                                        values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0);
                                        getContentResolver().update(uri, values, null, null);
                                        saved = true;
                                    }
                                } catch (Exception e) { saved = false; }
                            }
                            if (!saved) {
                                File dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                                if (dir == null) dir = new File(getCacheDir(), "downloads");
                                dir.mkdirs();
                                File f = new File(dir, safe);
                                FileOutputStream fos = new FileOutputStream(f);
                                fos.write(bytes);
                                fos.close();
                                saved = true;
                            }
                        }
                    } catch (Exception e) { saved = false; }
                    final boolean ok = saved;
                    final String nm = safe;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (ok) {
                                android.widget.Toast.makeText(MainActivity.this, "Downloaded: " + nm, android.widget.Toast.LENGTH_LONG).show();
                            } else {
                                try {
                                    Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
                                    startActivity(intent);
                                } catch (Exception e2) {}
                            }
                        }
                    });
                }
            }).start();
        }

        // Drive-select save (test, 2026-12-23): the page sends the file as
        // base64 in <=3000-char chunks (single bridge call truncates ~4KB),
        // reassembled here; on the last chunk the Android system document
        // picker (ACTION_CREATE_DOCUMENT) opens, where the user picks any
        // Google account logged in on the phone + Drive folder + filename.
        // No OAuth/API setup: Drive itself handles account and upload.
        // The picker also offers local/other providers if Drive is absent.
        private final StringBuilder driveBuf = new StringBuilder();
        @JavascriptInterface
        public void saveToDriveChunk(final String filename, final String mime,
                                     final String chunk, final int index, final int total) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (index == 0) driveBuf.setLength(0);
                        if (chunk != null) driveBuf.append(chunk);
                        if (index < total - 1) return;
                        String b64 = driveBuf.toString();
                        driveBuf.setLength(0);
                        pendingDriveBytes = Base64.decode(b64, Base64.DEFAULT);
                        pendingDriveName = (filename == null || filename.isEmpty())
                                ? "dse-file" : filename;
                        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType((mime == null || mime.isEmpty())
                                ? "application/octet-stream" : mime);
                        intent.putExtra(Intent.EXTRA_TITLE, pendingDriveName);
                        try {
                            startActivityForResult(intent, CREATE_DOC_REQUEST);
                        } catch (ActivityNotFoundException e) {
                            pendingDriveBytes = null;
                            pendingDriveName = null;
                            android.widget.Toast.makeText(MainActivity.this,
                                    "\u09b8\u09c7\u09ad \u0995\u09b0\u09be\u09b0 \u099c\u09be\u09af\u09bc\u0997\u09be \u09ac\u09be\u099b\u09be\u0987 \u0995\u09b0\u09be \u09af\u09be\u09af\u09bc\u09a8\u09bf\u0964",
                                    android.widget.Toast.LENGTH_LONG).show();
                            driveResult("error");
                        }
                    } catch (Exception e) {
                        pendingDriveBytes = null;
                        pendingDriveName = null;
                        driveResult("error");
                    }
                }
            });
        }

        // Customer Form in a Chrome Custom Tab (v2.1.7): the form opens
        // inside the app (in-app browser overlay) with the phone's
        // signed-in Google account, so submissions are recorded with
        // that Gmail silently - no account switcher, no leaving the app.
        // A WebView cannot sign in to Google at all (Google blocks it),
        // which is why the form must not stay in an iframe.
        @JavascriptInterface
        public void openCustomTab(final String url) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        androidx.browser.customtabs.CustomTabsIntent.Builder b =
                                new androidx.browser.customtabs.CustomTabsIntent.Builder();
                        b.setToolbarColor(0xFF0E5C52);
                        b.setShowTitle(true);
                        androidx.browser.customtabs.CustomTabsIntent t = b.build();
                        t.launchUrl(MainActivity.this, android.net.Uri.parse(url));
                    } catch (Exception e) {
                        try {
                            Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
                            startActivity(intent);
                        } catch (Exception e2) {}
                    }
                }
            });
        }
    }

    // In-app update (v2.1.14): the page downloads the APK through this
    // bridge instead of the browser. The file is written to the cache
    // dir and installed through the FileProvider (same provider the
    // notification photo share uses). The system installer still asks
    // the user to tap Install once - Android does not allow silent
    // installs for sideloaded apps. On Android 8+ the user must also
    // allow "install unknown apps" for DSE Helper once (canInstall()
    // reports it; openInstallSettings() opens that settings page).
    private class UpdateBridge {
        private volatile int progress = -2; // -2 not started, -1 failed, 0-100
        private volatile boolean downloading = false;

        @JavascriptInterface
        public boolean canInstall() {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                try { return getPackageManager().canRequestPackageInstalls(); } catch (Exception e) { return false; }
            }
            return true;
        }

        @JavascriptInterface
        public void openInstallSettings() {
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void startDownload(final String url) {
            if (downloading) return;
            downloading = true;
            progress = 0;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        java.net.URL u = new java.net.URL(url);
                        java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                        c.setConnectTimeout(30000);
                        c.setReadTimeout(30000);
                        c.setInstanceFollowRedirects(true);
                        c.connect();
                        int total = c.getContentLength();
                        java.io.InputStream in = c.getInputStream();
                        File dir = new File(getCacheDir(), "shared");
                        dir.mkdirs();
                        File f = new File(dir, "DSE-Helper.apk");
                        FileOutputStream out = new FileOutputStream(f);
                        byte[] buf = new byte[8192];
                        int n;
                        long got = 0;
                        while ((n = in.read(buf)) != -1) {
                            out.write(buf, 0, n);
                            got += n;
                            if (total > 0) progress = (int) (got * 100 / total);
                        }
                        out.close();
                        in.close();
                        progress = 100;
                    } catch (Exception e) {
                        progress = -1;
                    } finally {
                        downloading = false;
                    }
                }
            }).start();
        }

        @JavascriptInterface
        public int getProgress() {
            return progress;
        }

        @JavascriptInterface
        public boolean install() {
            try {
                File f = new File(new File(getCacheDir(), "shared"), "DSE-Helper.apk");
                if (!f.exists()) return false;
                android.net.Uri uri = FileProvider.getUriForFile(MainActivity.this, "com.dse.helper.fileprovider", f);
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setDataAndType(uri, "application/vnd.android.package-archive");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && webView != null) {
            // Ask the page first: it closes the topmost open panel/sheet
            // or steps its own history back, and only answers "exit"
            // from home with nothing open. Panels never pushed history
            // entries, so canGoBack() alone exited the app from them.
            webView.evaluateJavascript(
                    "window.DSE_BACK ? window.DSE_BACK() : 'exit'",
                    new android.webkit.ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            if (value != null && value.contains("handled")) return;
                            if (webView != null && webView.canGoBack()) {
                                webView.goBack();
                            } else {
                                finish();
                            }
                        }
                    });
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
