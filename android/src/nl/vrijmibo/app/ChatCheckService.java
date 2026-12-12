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
    static final String PREFS = "vrijmibo";
    static final String CHANNEL = "chat";

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == JOB_ID) return;
        JobInfo info = new JobInfo.Builder(JOB_ID, new ComponentName(c, ChatCheckService.class))
            .setPeriodic(15 * 60 * 1000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build();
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
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        String raw = sp.getString("sync", null);
        if (raw == null) return;
        JSONObject cfg = new JSONObject(raw);
        String key = cfg.getString("apiKey"), project = cfg.getString("projectId"), me = cfg.optString("uid");
        String refresh = sp.getString("refreshToken", cfg.optString("refreshToken"));
        if (refresh.length() == 0) return;
        JSONObject tok = new JSONObject(http("https://securetoken.googleapis.com/v1/token?key=" + key,
            "application/x-www-form-urlencoded",
            "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8"), null));
        String idToken = tok.getString("id_token");
        if (tok.has("refresh_token")) sp.edit().putString("refreshToken", tok.getString("refresh_token")).apply();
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
                .newInstance(CHANNEL, "Chatberichten", 3 /* IMPORTANCE_DEFAULT */);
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
