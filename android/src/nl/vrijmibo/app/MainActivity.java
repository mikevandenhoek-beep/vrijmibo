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
    static final int SHELL_VERSION = 12;
    WebView web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(0xFFC98A12);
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
    }

    void offline(WebView v) {
        v.loadData("<html><body style='font-family:sans-serif;padding:32px;background:#fffaf0;color:#2a1a0e'>"
            + "<h2>Geen verbinding</h2><p>Vrijmibo heeft internet nodig. Controleer je verbinding.</p>"
            + "<p><a href='" + START + "' style='font-weight:bold;color:#d93a26'>Opnieuw proberen</a></p></body></html>",
            "text/html", "utf-8");
    }

    /** Vanuit de webapp: agenda en versiecontrole. */
    class Bridge {
        @JavascriptInterface
        public int version() { return SHELL_VERSION; }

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

    boolean external(Uri u) {
        String p = u.getPath() == null ? "" : u.getPath();
        if (HOST.equals(u.getHost()) && p.startsWith("/vrijmibo") && !p.endsWith(".apk")) return false;
        Intent i = new Intent(Intent.ACTION_VIEW, u);
        if (HOST.equals(u.getHost())) {
            // Eigen site buiten de app (bijv. de APK-download): altijd in de browser openen, niet in deze app.
            i.setSelector(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER));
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
