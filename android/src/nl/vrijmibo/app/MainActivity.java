package nl.vrijmibo.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * Vrijmibo-app: laadt de online versie, zodat iedereen automatisch de nieuwste versie heeft.
 * Offline werkt de app via de service worker van de site.
 */
public class MainActivity extends Activity {
    static final String HOST = "mikevandenhoek-beep.github.io";
    static final String START = "https://" + HOST + "/vrijmibo/";
    static final int SHELL_VERSION = 16;
    static volatile boolean visible = false;
    WebView web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(0xFF12372C);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "VrijmiboAndroid");
        web.setWebViewClient(new WebViewClient() {
            @SuppressWarnings("deprecation")
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return external(Uri.parse(url));
            }
            @SuppressWarnings("deprecation")
            @Override public void onReceivedError(WebView v, int code, String desc, String url) {
                if (url != null && url.startsWith(START)) offline(v);
            }
        });
        setContentView(web);
        Intent in = getIntent();
        Uri data = in != null ? in.getData() : null;
        if (b != null) web.restoreState(b);
        else if (data != null && HOST.equals(data.getHost()) && !String.valueOf(data.getPath()).endsWith(".apk")) web.loadUrl(data.toString());
        else web.loadUrl(START);
        if (getSharedPreferences(ChatCheckService.PREFS, MODE_PRIVATE).contains("sync")) ChatCheckService.schedule(this);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        if (web != null) { web.resumeTimers(); web.onResume(); }
        // App open = alles gezien: meldingen (en daarmee de stip op het icoon) weghalen.
        try { ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancelAll(); } catch (Exception e) { }
    }

    @Override protected void onPause() {
        super.onPause(); visible = false;
        // Batterij: webpagina stilleggen als de app niet in beeld is.
        if (web != null) { web.onPause(); web.pauseTimers(); }
    }

    void offline(WebView v) {
        v.loadData("<html><body style='font-family:sans-serif;padding:32px;background:#f6f2ea;color:#1d2a24'>"
            + "<h2>Geen verbinding</h2><p>Vrijmibo heeft internet nodig. Controleer je verbinding.</p>"
            + "<p><a href='" + START + "' style='font-weight:bold;color:#12372c'>Opnieuw proberen</a></p></body></html>",
            "text/html", "utf-8");
    }

    /** Vanuit de webapp: agenda en versiecontrole. */
    class Bridge {
        @JavascriptInterface
        public int version() { return SHELL_VERSION; }

        /** De webapp geeft door welke groepen je hebt en wat je al gelezen hebt, voor de achtergrondcheck. */
        @JavascriptInterface
        public void setSync(String json) {
            android.content.SharedPreferences sp = getSharedPreferences(ChatCheckService.PREFS, MODE_PRIVATE);
            boolean first = !sp.contains("sync");
            if (json.equals(sp.getString("sync", null))) return;
            sp.edit().putString("sync", json).remove("refreshToken").remove("idToken").apply();
            ChatCheckService.schedule(MainActivity.this);
            if (first && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(new Runnable() { public void run() {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
                }});
            }
        }

        /** Delen: target "wa" = gewone WhatsApp (anders Business, anders deelmenu), anders het deelmenu. */
        @JavascriptInterface
        public void share(final String text, final String target) {
            runOnUiThread(new Runnable() { public void run() { doShare(text, target); }});
        }

        @JavascriptInterface
        public void addToCalendar(String title, String location, String description, double begin, double end) {
            Intent i = new Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, (long) begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, (long) end)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, location)
                .putExtra(CalendarContract.Events.DESCRIPTION, description);
            try { startActivity(i); } catch (Exception e) { }
        }
    }

    void doShare(String text, String target) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        if ("wa".equals(target)) {
            for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                try { startActivity(new Intent(send).setPackage(pkg)); return; } catch (Exception e) { }
            }
        }
        try { startActivity(Intent.createChooser(send, "Delen via")); } catch (Exception e) { }
    }

    boolean external(Uri u) {
        String host = u.getHost() == null ? "" : u.getHost();
        if (host.equals("wa.me") || host.equals("api.whatsapp.com")) {
            String t = u.getQueryParameter("text");
            if (t != null && (u.getPath() == null || u.getPath().length() <= 1)) { doShare(t, "wa"); return true; }
            for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, u).setPackage(pkg)); return true; } catch (Exception e) { }
            }
        }
        String p = u.getPath() == null ? "" : u.getPath();
        if (HOST.equals(u.getHost()) && p.startsWith("/vrijmibo") && !p.endsWith(".apk")) return false;
        Intent i = new Intent(Intent.ACTION_VIEW, u);
        if (HOST.equals(u.getHost())) {
            // Eigen site buiten de app (bijv. de APK-download): altijd in de browser openen, niet in deze app.
            for (String pkg : new String[]{"com.android.chrome", "com.sec.android.app.sbrowser"}) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, u).setPackage(pkg)); return true; } catch (Exception e) { }
            }
        }
        try { startActivity(i); } catch (Exception e) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e2) { }
        }
        return true;
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
