package com.ahmed.freeiptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;



import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private WebView web;
    private FrameLayout root;
    private View customView;
    private WebChromeClient.CustomViewCallback customCb;
    private static final long CHECK_EVERY_MS = 6L * 60 * 60 * 1000; // كل 6 ساعات

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        immersive();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowUniversalAccessFromFileURLs(true);   // يسمح للصفحة بالاتصال بسيرفرات IPTV بدون قيود CORS
        s.setAllowFileAccessFromFileURLs(true);
        if (Build.VERSION.SDK_INT >= 21) s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        web.setBackgroundColor(0xFF0F1115);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View v, CustomViewCallback cb) {
                customView = v; customCb = cb; web.setVisibility(View.GONE);
                root.addView(v, new FrameLayout.LayoutParams(-1, -1)); immersive();
            }
            @Override public void onHideCustomView() { hideCustom(); }
        });
        web.loadUrl("file:///android_asset/index.html");
    }

    private void hideCustom() {
        if (customView == null) return;
        root.removeView(customView); customView = null; web.setVisibility(View.VISIBLE);
        if (customCb != null) customCb.onCustomViewHidden();
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | (Build.VERSION.SDK_INT >= 19 ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0));
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    /** زر الرجوع = خطوة واحدة للخلف داخل الصفحة، وبعدها الخروج. */
    @Override public void onBackPressed() {
        if (customView != null) { hideCustom(); return; }
        web.evaluateJavascript("(window.__back ? window.__back() : false)", new ValueCallback<String>() {
            @Override public void onReceiveValue(String r) { if (!"true".equals(r)) finish(); }
        });
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            web.evaluateJavascript("(window.togglePlay && togglePlay())", null); return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override protected void onResume() { super.onResume(); maybeCheckUpdate(); }
    @Override protected void onDestroy() { web.destroy(); super.onDestroy(); }

    /* ───────── جسر JavaScript ───────── */
    private class Bridge {
        @JavascriptInterface public void exit() { runOnUiThread(new Runnable() { public void run() { finish(); } }); }

        @JavascriptInterface public void openExternal(String url) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(Uri.parse(url), "video/*");
                startActivity(Intent.createChooser(i, "فتح في مشغل خارجي"));
            } catch (Exception e) { toast("مفيش مشغل خارجي متسطّب (جرّب VLC)"); }
        }

        /** تحميل احترافي عبر DownloadManager: استكمال تلقائي + إشعارات + بيكمل والتطبيق مقفول. */
        @JavascriptInterface public void download(String url, String name) {
            try {
                String ext = "mp4"; String p = Uri.parse(url).getLastPathSegment();
                if (p != null && p.contains(".")) ext = p.substring(p.lastIndexOf('.') + 1);
                String file = name.replaceAll("[\\\\/:*?\"<>|]", "_") + "." + ext;
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.setTitle(file);
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalFilesDir(MainActivity.this, Environment.DIRECTORY_MOVIES, file);
                ((DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(r);
                toast("بدأ التحميل — تابعه من الإشعارات");
            } catch (Exception e) { toast("فشل بدء التحميل: " + e.getMessage()); }
        }
    }

    private void toast(final String m) {
        runOnUiThread(new Runnable() { public void run() { Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show(); } });
    }

    /* ───────── التحديث التلقائي من GitHub Releases ───────── */
    private void maybeCheckUpdate() {
        final SharedPreferences sp = getSharedPreferences("upd", MODE_PRIVATE);
        if (System.currentTimeMillis() - sp.getLong("last", 0) < CHECK_EVERY_MS) return;
        final String repo = getString(R.string.update_repo);
        if (repo.contains("OWNER")) return;
        sp.edit().putLong("last", System.currentTimeMillis()).apply();
        new Thread(new Runnable() { public void run() {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/repos/" + repo + "/releases/latest").openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                JSONObject j = new JSONObject(readAll(c.getInputStream()));
                int tag = Integer.parseInt(j.getString("tag_name").replaceAll("\\D", ""));
                if (tag <= BuildConfig.VERSION_CODE) return;
                final String apk = j.getJSONArray("assets").getJSONObject(0).getString("browser_download_url");
                runOnUiThread(new Runnable() { public void run() { askUpdate(apk); } });
            } catch (Exception ignored) {}
        } }).start();
    }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n); in.close(); return o.toString("UTF-8");
    }

    private void askUpdate(final String apkUrl) {
        new AlertDialog.Builder(this).setTitle("تحديث جديد متاح").setMessage("تحميل وتثبيت النسخة الأحدث الآن؟")
            .setPositiveButton("تحديث", new android.content.DialogInterface.OnClickListener() {
                public void onClick(android.content.DialogInterface d, int w) { downloadAndInstall(apkUrl); } })
            .setNegativeButton("لاحقاً", null).show();
    }

    private void downloadAndInstall(final String apkUrl) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            toast("اسمح بالتثبيت من هذا التطبيق ثم أعد المحاولة");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); return;
        }
        toast("جاري تحميل التحديث…");
        new Thread(new Runnable() { public void run() {
            try {
                File f = new File(getExternalFilesDir(null), "update.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(30000);
                InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f);
                byte[] b = new byte[16384]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n);
                out.close(); in.close();
                Intent i = new Intent(Intent.ACTION_VIEW);
                Uri u = Build.VERSION.SDK_INT >= 24
                    ? androidx.core.content.FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", f) : Uri.fromFile(f);
                i.setDataAndType(u, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) { toast("فشل التحديث: " + e.getMessage()); }
        } }).start();
    }
}
