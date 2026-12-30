package com.dozum.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** Tek ekran: arayüz uygulamanın içindeki assets/index.html dosyasıdır, internet kullanmaz. */
public final class MainActivity extends Activity {
    private static final int EXPORT = 1, IMPORT = 2, PERM = 3;
    private static final int MAX_BACKUP = 20 * 1024 * 1024;
    private static WeakReference<MainActivity> current = new WeakReference<>(null);
    private WebView web;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = new WeakReference<>(this);
        Notifier.channels(this);
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.bg));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }  // dışarı çıkma
        });
        web.addJavascriptInterface(new Bridge(), "Native");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onResume() {
        super.onResume();
        AlarmReceiver.wake(getApplicationContext());
        js("window.refresh&&refresh()");
    }

    @Override
    protected void onDestroy() {
        if (current.get() == this) current.clear();
        web.destroy();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.goBack?goBack():false", r -> { if (!"true".equals(r)) finish(); });
    }

    static void refresh() {
        MainActivity a = current.get();
        if (a != null) a.runOnUiThread(() -> a.js("window.refresh&&refresh()"));
    }

    private void js(String s) { if (web != null && !isDestroyed()) web.evaluateJavascript(s, null); }

    private void toast(String s) { runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    private boolean notifOk() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        return nm.areNotificationsEnabled()
                && nm.getNotificationChannel(Notifier.DOSE).getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private void open(Intent i) {
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        }
    }

    private void fix(String what) {
        Uri pkg = Uri.fromParts("package", getPackageName(), null);
        if (what.equals("notif")) {
            if (Build.VERSION.SDK_INT >= 33 && !getSystemService(NotificationManager.class).areNotificationsEnabled()
                    && !getPreferences(MODE_PRIVATE).getBoolean("asked", false)) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, PERM);
            } else {
                open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            }
        } else if (what.equals("exact") && Build.VERSION.SDK_INT >= 31) {
            open(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg));
        } else if (what.equals("battery")) {
            open(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } else if (what.equals("sound")) {
            open(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()).putExtra(Settings.EXTRA_CHANNEL_ID, Notifier.DOSE));
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) { js("window.refresh&&refresh()"); }

    @SuppressWarnings("deprecation")
    private void pick(boolean export) {
        Intent i = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? "application/json" : "*/*");
        if (export) i.putExtra(Intent.EXTRA_TITLE, "dozum-yedek-" + LocalDate.now() + ".json");
        try {
            startActivityForResult(i, export ? EXPORT : IMPORT);
        } catch (RuntimeException e) {
            toast("Bu telefonda dosya seçici bulunamadı");
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int code, int result, Intent d) {
        if (result != RESULT_OK || d == null || d.getData() == null) return;
        Uri u = d.getData();
        new Thread(() -> {
            try {
                if (code == EXPORT) {
                    String all = (String) Json.obj(Store.call(getApplicationContext(), "export", "")).get("data");
                    if (all == null) throw new IOException("export");
                    try (OutputStream o = getContentResolver().openOutputStream(u, "wt")) {
                        o.write(all.getBytes(StandardCharsets.UTF_8));
                    }
                    toast("Yedek kaydedildi");
                } else if (code == IMPORT) {
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    try (InputStream in = getContentResolver().openInputStream(u)) {
                        byte[] buf = new byte[8192];
                        for (int n; (n = in.read(buf)) > 0; ) {
                            o.write(buf, 0, n);
                            if (o.size() > MAX_BACKUP) throw new IOException("çok büyük");
                        }
                    }
                    Map<String, Object> a = new LinkedHashMap<>();
                    a.put("json", new String(o.toByteArray(), StandardCharsets.UTF_8));
                    Map<String, Object> r = Json.obj(Store.call(getApplicationContext(), "import", Json.write(a)));
                    toast(Boolean.TRUE.equals(r.get("ok")) ? "Yedek geri yüklendi" : String.valueOf(r.get("error")));
                    refresh();
                }
            } catch (IOException | RuntimeException e) {
                toast(code == EXPORT ? "Yedek kaydedilemedi" : "Dosya okunamadı");
            }
        }).start();
    }

    /** Arayüzün çağırabildiği tek kapı. */
    private final class Bridge {
        @JavascriptInterface
        public String call(String method, String args) {
            switch (method) {
                case "sys": {
                    Map<String, Object> r = new LinkedHashMap<>(), d = new LinkedHashMap<>();
                    d.put("notif", notifOk());
                    d.put("exact", AlarmReceiver.canExact(MainActivity.this));
                    d.put("battery", getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()));
                    d.put("maker", Build.MANUFACTURER);
                    r.put("ok", true);
                    r.put("data", d);
                    return Json.write(r);
                }
                case "fix": runOnUiThread(() -> fix(args)); break;
                case "test": Notifier.test(MainActivity.this); break;
                case "exportFile": runOnUiThread(() -> pick(true)); break;
                case "importFile": runOnUiThread(() -> pick(false)); break;
                case "share":
                    runOnUiThread(() -> startActivity(Intent.createChooser(
                            new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, args), "Raporu paylaş")));
                    break;
                default: return Store.call(getApplicationContext(), method, args);
            }
            return "{\"ok\":true,\"data\":true}";
        }
    }
}
