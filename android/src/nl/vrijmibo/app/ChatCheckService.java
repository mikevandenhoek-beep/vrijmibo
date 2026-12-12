package nl.vrijmibo.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Kijkt elk kwartier (ook als de app dicht is) of er nieuwe chatberichten zijn en toont dan een melding.
 * Die melding zorgt ook voor de rode stip op het app-icoon. Geen externe app of betaald account nodig:
 * de app leest zelf via Firebase (met hetzelfde anonieme account als in de app).
 */
public class ChatCheckService extends JobService {
    static final int JOB_ID = 4711;
    /** Elke 30 minuten (Android bundelt dit met andere apps en slaat het over in diepe slaap). */
    static final long INTERVAL = 30 * 60 * 1000L;
    static final String PREFS = "vrijmibo";
    static final String CHANNEL = "chat";

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == JOB_ID && j.getIntervalMillis() == INTERVAL) return;
        JobInfo.Builder jb = new JobInfo.Builder(JOB_ID, new ComponentName(c, ChatCheckService.class))
            .setPeriodic(INTERVAL)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true);
        // Android 8+: niet draaien als de batterij bijna leeg is.
        try { JobInfo.Builder.class.getMethod("setRequiresBatteryNotLow", boolean.class).invoke(jb, true); } catch (Exception e) { }
        JobInfo info = jb.build();
        try { js.schedule(info); } catch (Exception e) { }
    }

    @Override public boolean onStartJob(final JobParameters p) {
        new Thread(new Runnable() { public void run() {
            try { check(ChatCheckService.this); } catch (Exception e) { }
            jobFinished(p, false);
        }}).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }

    static void check(Context c) throws Exception {
        if (MainActivity.visible) return;
        // 's Nachts (23:00-07:00) niets doen.
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (hour >= 23 || hour < 7) return;
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        String raw = sp.getString("sync", null);
        if (raw == null) return;
        JSONObject cfg = new JSONObject(raw);
        String key = cfg.getString("apiKey"), project = cfg.getString("projectId"), me = cfg.optString("uid");
        String refresh = sp.getString("refreshToken", cfg.optString("refreshToken"));
        if (refresh.length() == 0) return;
        // Toegangssleutel hergebruiken zolang hij geldig is (1 uur), dat scheelt een verbinding per keer.
        String idToken = sp.getString("idToken", "");
        if (idToken.length() == 0 || System.currentTimeMillis() > sp.getLong("idTokenExp", 0)) {
            JSONObject tok = new JSONObject(http("https://securetoken.googleapis.com/v1/token?key=" + key,
                "application/x-www-form-urlencoded",
                "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8"), null));
            idToken = tok.getString("id_token");
            long exp = System.currentTimeMillis() + (tok.optLong("expires_in", 3600) - 300) * 1000L;
            SharedPreferences.Editor ed = sp.edit().putString("idToken", idToken).putLong("idTokenExp", exp);
            if (tok.has("refresh_token")) ed.putString("refreshToken", tok.getString("refresh_token"));
            ed.apply();
        }
        JSONArray groups = cfg.optJSONArray("groups");
        JSONObject seen = cfg.optJSONObject("seen");
        if (groups == null) return;
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.getJSONObject(i);
            String gid = g.getString("id"), gname = g.optString("name", "Vrijmibo");
            String q = "{\"structuredQuery\":{\"from\":[{\"collectionId\":\"chat\"}],"
                + "\"orderBy\":[{\"field\":{\"fieldPath\":\"at\"},\"direction\":\"DESCENDING\"}],\"limit\":1}}";
            String res;
            try {
                res = http("https://firestore.googleapis.com/v1/projects/" + project
                    + "/databases/(default)/documents/vgroups/" + gid + ":runQuery", "application/json", q, idToken);
            } catch (Exception e) { continue; }
            JSONArray arr = new JSONArray(res);
            if (arr.length() == 0 || !arr.getJSONObject(0).has("document")) continue;
            JSONObject f = arr.getJSONObject(0).getJSONObject("document").getJSONObject("fields");
            String uid = str(f, "uid");
            if (uid.equals(me)) continue;
            long at = ts(str(f, "at", "timestampValue"));
            long seenAt = seen != null ? seen.optLong(gid, 0) : 0;
            long notified = sp.getLong("notified." + gid, 0);
            if (at <= seenAt || at <= notified) continue;
            sp.edit().putLong("notified." + gid, at).apply();
            notify(c, gid.hashCode(), gname, str(f, "name") + ": " + str(f, "text"));
        }
        checkHosts(c, sp, cfg, project, me, idToken);
    }

    static final String[] DAGEN = {"zondag", "maandag", "dinsdag", "woensdag", "donderdag", "vrijdag", "zaterdag"};
    static final String[] MAANDEN = {"januari", "februari", "maart", "april", "mei", "juni", "juli", "augustus", "september", "oktober", "november", "december"};

    /** Host-meldingen: voorgesteld als host (nog bevestigen) en een herinnering in de week zelf. */
    static void checkHosts(Context c, SharedPreferences sp, JSONObject cfg, String project, String me, String idToken) throws Exception {
        JSONArray hosts = cfg.optJSONArray("hosts");
        if (hosts == null) return;
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        java.util.Calendar today = java.util.Calendar.getInstance();
        long t0 = df.parse(df.format(today.getTime())).getTime();
        java.util.HashSet<String> askSeen = new java.util.HashSet<String>();
        for (int i = 0; i < hosts.length(); i++) {
            JSONObject h = hosts.getJSONObject(i);
            String g = h.getString("g"), k = h.getString("k"), d = h.getString("d");
            long dt; try { dt = df.parse(d).getTime(); } catch (Exception e) { continue; }
            long days = Math.round((dt - t0) / 86400000.0);
            if (days < 0) continue;
            boolean ok = h.optBoolean("ok");
            boolean firstOpen = !ok && askSeen.add(g);   // alleen de eerstvolgende onbevestigde beurt per groep
            boolean wantRemind = days <= 6 && !sp.getBoolean("remind." + g + k, false);
            boolean wantAsk = firstOpen && days <= 28 && !sp.getBoolean("ask." + g + k, false);
            if (!wantRemind && !wantAsk) continue;
            // Controleer of het nog klopt: afgezegd, afgemeld of iemand anders host?
            String base = "https://firestore.googleapis.com/v1/projects/" + project + "/databases/(default)/documents/vgroups/" + g;
            try {
                String ev = get(base + "/events/" + k, idToken);
                if (ev != null) {
                    JSONObject f = new JSONObject(ev).optJSONObject("fields");
                    if (f != null) {
                        JSONObject cx = f.optJSONObject("cx");
                        if (cx != null && cx.optBoolean("booleanValue")) continue;
                        String host = str(f, "host");
                        JSONObject hok = f.optJSONObject("hostOk");
                        if (host.length() > 0 && !host.equals(me) && hok != null && hok.optBoolean("booleanValue")) continue;
                        if (host.equals(me) && hok != null && hok.optBoolean("booleanValue")) { ok = true; wantAsk = false; }
                    }
                }
                String ab = get(base + "/absences/" + k + "__" + me, idToken);
                if (ab != null) {
                    JSONObject f = new JSONObject(ab).optJSONObject("fields");
                    JSONObject out = f == null ? null : f.optJSONObject("out");
                    if (out == null || out.optBoolean("booleanValue")) continue;
                }
            } catch (Exception e) { continue; }
            java.util.Calendar cal = java.util.Calendar.getInstance(); cal.setTimeInMillis(dt);
            String when = DAGEN[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1] + " " + cal.get(java.util.Calendar.DAY_OF_MONTH) + " " + MAANDEN[cal.get(java.util.Calendar.MONTH)];
            String time = h.optString("t", "");
            String gname = h.optString("n", "Vrijmibo");
            if (wantRemind) {
                sp.edit().putBoolean("remind." + g + k, true).putBoolean("ask." + g + k, true).apply();
                notify(c, (g + k + "r").hashCode(), "Hé, jij host deze week!",
                    gname + ": " + (days == 0 ? "vandaag" : when) + (time.length() > 0 ? " om " + time : "") + "." + (ok ? "" : " Bevestig je het nog even in de app?"));
            } else if (wantAsk) {
                sp.edit().putBoolean("ask." + g + k, true).apply();
                notify(c, (g + k + "a").hashCode(), "Jij bent aan de beurt als host",
                    gname + ": " + when + (time.length() > 0 ? " om " + time : "") + ". Bevestig je het in de app?");
            }
        }
    }

    /** GET; null bij 404 (document bestaat niet). */
    static String get(String url, String bearer) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(15000);
        h.setRequestProperty("Authorization", "Bearer " + bearer);
        int code = h.getResponseCode();
        if (code == 404) return null;
        if (code >= 400) throw new Exception("HTTP " + code);
        InputStream in = h.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }

    static String str(JSONObject f, String k) { return str(f, k, "stringValue"); }
    static String str(JSONObject f, String k, String type) {
        JSONObject v = f.optJSONObject(k);
        return v == null ? "" : v.optString(type, "");
    }

    static long ts(String s) {
        if (s.length() < 19) return 0;
        try {
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            df.setTimeZone(TimeZone.getTimeZone("UTC"));
            long ms = df.parse(s.substring(0, 19)).getTime();
            if (s.length() > 20 && s.charAt(19) == '.') {
                String frac = s.substring(20).replaceAll("[^0-9].*$", "");
                frac = (frac + "000").substring(0, 3);
                ms += Long.parseLong(frac);
            }
            return ms;
        } catch (Exception e) { return 0; }
    }

    static String http(String url, String type, String body, String bearer) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(15000);
        h.setRequestMethod("POST"); h.setDoOutput(true);
        h.setRequestProperty("Content-Type", type);
        if (bearer != null) h.setRequestProperty("Authorization", "Bearer " + bearer);
        OutputStream o = h.getOutputStream(); o.write(body.getBytes("UTF-8")); o.close();
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while (in != null && (n = in.read(buf)) > 0) b.write(buf, 0, n);
        if (code >= 400) throw new Exception("HTTP " + code);
        return b.toString("UTF-8");
    }

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Class<?> ch = Class.forName("android.app.NotificationChannel");
            Object chan = ch.getConstructor(String.class, CharSequence.class, int.class)
                .newInstance(CHANNEL, "Vrijmibo-meldingen", 3 /* IMPORTANCE_DEFAULT */);
            ch.getMethod("setShowBadge", boolean.class).invoke(chan, true);
            NotificationManager.class.getMethod("createNotificationChannel", ch).invoke(nm, chan);
        } catch (Exception e) { }
    }

    @SuppressWarnings("deprecation")
    static void notify(Context c, int id, String title, String text) {
        ensureChannel(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder nb;
        try {
            nb = Build.VERSION.SDK_INT >= 26
                ? Notification.Builder.class.getConstructor(Context.class, String.class).newInstance(c, CHANNEL)
                : new Notification.Builder(c);
        } catch (Exception e) { nb = new Notification.Builder(c); }
        if (text.length() > 140) text = text.substring(0, 140) + "…";
        nb.setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title).setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setColor(0xFF12372C).setAutoCancel(true).setContentIntent(pi)
            .setNumber(1);
        try { nm.notify(id, nb.build()); } catch (Exception e) { }
    }
}
