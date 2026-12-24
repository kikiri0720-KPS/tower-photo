package com.kps.oemul;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import androidx.core.app.NotificationCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 외물접촉 기사 앱 — 앱을 열지 않아도 동작하는 백그라운드 감시 (v21.121)
 * 송전선로 100m 안에 10분(전선 바로 밑 30m 안은 3분) 넘게 서 있으면
 * 관할 근무자에게 자동으로 알리고, 휴대폰 알림에 [장비 사용 예정] [작업 없음] 버튼을 띄움.
 */
public class OemulService extends Service implements LocationListener {
    static final String CH_RUN = "oemul_run_min", CH_ALERT = "oemul_alert";   // 감시 채널을 새 이름으로: 예전 채널 설정이 남아 알림이 떠 보이던 문제
    static final String IDLE = "감시 중 · 송전선로 100m 안에서 멈출 때만 알려요";
    static final int ID_RUN = 7001, ID_ALERT = 7002;
    static final String AUTO_WORK = "정차 10분 자동 감지";
    static volatile boolean appVisible = false;

    private LocationManager lm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile Location last;
    private boolean hasAnchor = false, spanTried = false, alerted = false;
    private double aLat, aLng;
    private long since;
    private volatile JSONObject span;
    private volatile boolean autoSent = false, netErr = false;
    private volatile long spanAt = 0;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("oemul", MODE_PRIVATE); }

    static boolean hasLoc(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    public static void start(Context c) {
        try {
            if (!hasLoc(c) || !prefs(c).getBoolean("setup", false)) return;
            Intent i = new Intent(c, OemulService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception e) { /* 백그라운드 시작이 막히면 다음에 앱을 열 때 시작 */ }
    }

    static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        try { nm.deleteNotificationChannel("oemul_run"); } catch (Exception e) { }
        NotificationChannel run = new NotificationChannel(CH_RUN, "백그라운드 감시 (조용히)", NotificationManager.IMPORTANCE_MIN);
        run.setShowBadge(false); run.setSound(null, null); run.enableVibration(false);
        nm.createNotificationChannel(run);
        NotificationChannel al = new NotificationChannel(CH_ALERT, "송전선로 근처 경보", NotificationManager.IMPORTANCE_HIGH);
        al.enableVibration(true);
        al.setVibrationPattern(new long[]{0, 400, 150, 400, 150, 400});
        nm.createNotificationChannel(al);
    }

    private String lastStatus = "";
    private void status(String text) {
        if (text.equals(lastStatus)) return;
        lastStatus = text;
        try {
            Notification n = new NotificationCompat.Builder(this, CH_RUN)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("송전선 접근경보 · 감시 중")
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setShowWhen(false).setContentIntent(openApp(this))
                .setPriority(NotificationCompat.PRIORITY_MIN).build();
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(ID_RUN, n);
        } catch (Exception e) { }
    }
    static String hhmm() { return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(new java.util.Date()); }

    static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override public void onCreate() {
        super.onCreate();
        channels(this);
        Notification n = new NotificationCompat.Builder(this, CH_RUN)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("송전선 접근경보")
            .setContentText(IDLE)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setShowWhen(false).setContentIntent(openApp(this))
            .setPriority(NotificationCompat.PRIORITY_MIN).build();
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            else startForeground(ID_RUN, n);
        } catch (Exception e) { stopSelf(); return; }
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 15000, 5, this, Looper.getMainLooper()); } catch (Exception e) { }
        try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 20000, 5, this, Looper.getMainLooper()); } catch (Exception e) { }
        h.postDelayed(tick, 20000);
    }

    private final Runnable tick = new Runnable() { public void run() { try { check(); } catch (Exception e) { } h.postDelayed(this, 20000); } };

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() { h.removeCallbacks(tick); try { if (lm != null) lm.removeUpdates(this); } catch (Exception e) { } super.onDestroy(); }

    @Override public void onLocationChanged(Location loc) {
        if (loc == null) return;
        if (loc.hasAccuracy() && loc.getAccuracy() > 150) return;
        Location p = last;
        if (p != null && LocationManager.NETWORK_PROVIDER.equals(loc.getProvider()) && LocationManager.GPS_PROVIDER.equals(p.getProvider())
            && loc.getTime() - p.getTime() < 60000) return;   // GPS가 살아 있으면 덜 정확한 통신망 위치는 무시
        last = loc;
        try { check(); } catch (Exception e) { }
    }
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }

    static double dist(double la1, double ln1, double la2, double ln2) {
        float[] r = new float[1];
        Location.distanceBetween(la1, ln1, la2, ln2, r);
        return r[0];
    }

    /* v21.132: [작업 없음]을 누른 자리 — 100m 안은 계속, 300m 안은 누른 뒤 12시간 동안 알리지 않음 (전선 밑으로 옮겨도) */
    static final double QUIET_M = 100, QUIET_DAY_M = 300;
    static boolean quietHere(SharedPreferences p, double la, double ln, float acc) {
        try {
            JSONArray q = new JSONArray(p.getString("quiet", "[]"));
            for (int i = 0; i < q.length(); i++) {
                JSONArray a = q.getJSONArray(i);
                double d = dist(a.getDouble(0), a.getDouble(1), la, ln);
                long at = a.optLong(2, 0), age = System.currentTimeMillis() - at;      // 셋째 값: 누른 시각 (예전 기록에는 없음)
                if (d < QUIET_M || (at > 0 && age >= 0 && age < HOLD_MS && d < QUIET_DAY_M + (acc > 80 ? acc : 0))) return true;
            }
        } catch (Exception e) { }
        return false;
    }

    /* v21.131: 같은 자리에서 알림이 되풀이되던 문제 — GPS가 흔들려 "움직였다 다시 섰다"로 보여도,
       한 번 알린 자리 200m 안에서는 12시간 동안 다시 울리지 않음 (자리는 저장해 두어 서비스가 다시 켜져도 유지) */
    static final double HOLD_M = 200;
    static final long HOLD_MS = 12 * 3600000L;
    static boolean held(SharedPreferences p, double la, double ln, float acc, long now) {
        long at = p.getLong("alAt", 0);
        if (at <= 0 || now - at < 0 || now - at > HOLD_MS) return false;
        double d = dist(Double.parseDouble(p.getString("alLat", "0")), Double.parseDouble(p.getString("alLng", "0")), la, ln);
        return d <= HOLD_M || (acc > 80 && d <= HOLD_M + 2 * acc);   // 오차가 큰 위치 한 번으로 떠났다고 보지 않음
    }

    private void check() {
        SharedPreferences p = prefs(this);
        Location loc = last;
        if (!p.getBoolean("setup", false)) { status("앱을 한 번 열어 기사 정보를 저장해 주세요"); return; }
        if (loc == null) { status("위치를 찾는 중… (위치 권한 '항상 허용'·GPS 켜짐 확인)"); return; }
        double la = loc.getLatitude(), ln = loc.getLongitude();
        p.edit().putString("lat", String.valueOf(la)).putString("lng", String.valueOf(ln))
            .putFloat("acc", loc.hasAccuracy() ? loc.getAccuracy() : 0f).apply();
        long now = System.currentTimeMillis();
        double moveLim = Math.max(30, Math.min(120, (loc.hasAccuracy() ? loc.getAccuracy() : 30) * 1.5));
        if (!hasAnchor || dist(aLat, aLng, la, ln) > moveLim) {   // 움직였으면 새로 잼 (위치 오차만큼은 흔들려도 정차로 봄)
            boolean stay = held(p, la, ln, loc.hasAccuracy() ? loc.getAccuracy() : 30f, now);
            if (!stay && p.getLong("alAt", 0) > 0) p.edit().remove("alAt").apply();     // 정말 떠났으면 다음 현장에서는 다시 알림
            if (!stay && (autoSent || p.getBoolean("auto", false))) { autoSent = false; p.edit().putBoolean("auto", false).apply(); final SharedPreferences fp = p; new Thread(() -> report(this, fp, "done", "")).start(); }
            hasAnchor = true; aLat = la; aLng = ln; since = now; span = null; spanTried = false; alerted = false; spanAt = 0;
            p.edit().putString("aLat", String.valueOf(la)).putString("aLng", String.valueOf(ln)).apply();
            status(IDLE);   // 선로와 상관없는 상태는 한 문구로 고정 → 알림이 계속 바뀌며 뜨지 않게
            return;
        }
        if (p.getBoolean("planned", false)) {                     // [작업 예정]을 알린 현장이면 다시 안 띄움
            double pl = Double.parseDouble(p.getString("pLat", "0")), pn = Double.parseDouble(p.getString("pLng", "0"));
            if (dist(pl, pn, la, ln) < 300) { status("작업 예정을 알린 현장이에요 · 이 근처에선 다시 알리지 않아요"); return; }
            p.edit().putBoolean("planned", false).apply();         // 현장에서 멀리 벗어나면 다음 현장을 위해 풀어 둠
        }
        if (quietHere(p, la, ln, loc.hasAccuracy() ? loc.getAccuracy() : 30f)) { status("[작업 없음]으로 표시한 자리예요"); return; }
        long sec = (now - since) / 1000;
        if (sec < 60) { status(IDLE); return; }   // 지나가는 중엔 서버에 묻지도 않음
        if (!spanTried) {
            if (netErr) { netErr = false; status("서버에 연결하지 못했어요 · 다시 시도 중 (인터넷 확인)"); }
            spanTried = true;
            final double qla = la, qln = ln;
            new Thread(() -> {
                try {
                    JSONObject b = new JSONObject().put("p_lat", qla).put("p_lng", qln);
                    String r = rpc(prefs(this), "oemul_span", b);
                    JSONObject j = new JSONObject(r);
                    if (j.optBoolean("near", false)) span = j; else { span = null; spanAt = System.currentTimeMillis(); }
                } catch (Exception e) { spanTried = false; netErr = true; }      // 통신 실패면 다음 차례에 다시
            }).start();
            return;
        }
        JSONObject sp = span;
        if (sp == null) {
            if (netErr) { netErr = false; status("서버에 연결하지 못했어요 · 인터넷을 확인해 주세요"); }
            else status(IDLE);
            if (spanAt > 0 && now - spanAt > 5 * 60000) { spanTried = false; spanAt = 0; }   // 5분마다 다시 확인
            return;
        }
        double d = sp.optDouble("dist", 99);
        long lim = (d <= 30 ? 3 : 10) * 60;
        String nm = sp.optString("line_name", "송전선로");
        if (alerted) { status("⚠ " + nm + " 근처 · 전선까지 " + Math.round(d) + "m · 알림을 보냈어요"); return; }
        if (sec < lim) { status("⚡ " + nm + " 인식 · 전선까지 " + Math.round(d) + "m · " + ((lim - sec) / 60 + 1) + "분 더 서 있으면 알려요"); return; }
        alerted = true;
        p.edit().putString("spanName", sp.optString("line_name", "송전선로")).putInt("kv", sp.optInt("kv", 154))
            .putFloat("dist", (float) d).putString("aLat", String.valueOf(aLat)).putString("aLng", String.valueOf(aLng)).apply();
        // 이미 알린 자리면 조용히 위치만 갱신 (근무자 폰에도 새 알림이 가지 않음). 전선 바로 밑(30m)으로 옮겨 온 경우만 한 번 더 알림
        boolean again = held(p, la, ln, loc.hasAccuracy() ? loc.getAccuracy() : 30f, now) && !(d <= 30 && p.getFloat("alD", 0f) > 30f);
        if (!again) {
            p.edit().putString("alLat", String.valueOf(aLat)).putString("alLng", String.valueOf(aLng))
                .putLong("alAt", now).putFloat("alD", (float) d).apply();
            if (!appVisible) showAlert(this, sp.optInt("kv", 154), d, sec);
        }
        new Thread(() -> { if (report(this, prefs(this), "planned", AUTO_WORK)) { autoSent = true; prefs(this).edit().putBoolean("auto", true).apply(); } }).start();
    }

    static void showAlert(Context c, int kv, double d, long sec) {
        channels(c);
        Intent plan = new Intent(c, OemulActionReceiver.class).setAction(OemulActionReceiver.PLAN);
        Intent quiet = new Intent(c, OemulActionReceiver.class).setAction(OemulActionReceiver.QUIET);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        String body = "이곳에 " + (sec / 60) + "분째 서 있어요. 전선까지 수평 약 " + Math.round(d) + "m · "
            + "장비를 쓸 예정이면 [장비 사용 예정]을 눌러 주세요. 관할 근무자에게 바로 알려요.";
        Notification n = new NotificationCompat.Builder(c, CH_ALERT)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("⚠ 근처에 " + kv + "kV 송전선로가 있어요")
            .setContentText("장비를 쓸 예정이면 [장비 사용 예정]을 눌러 주세요")
            .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(false).setContentIntent(openApp(c))
            .setVibrate(new long[]{0, 400, 150, 400, 150, 400})
            .addAction(0, "장비 사용 예정", PendingIntent.getBroadcast(c, 11, plan, fl))
            .addAction(0, "작업 없음", PendingIntent.getBroadcast(c, 12, quiet, fl))
            .build();
        try { ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).notify(ID_ALERT, n); } catch (Exception e) { }
    }

    static void info(Context c, String title, String body) {
        channels(c);
        Notification n = new NotificationCompat.Builder(c, CH_ALERT)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title).setContentText(body)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT).setOnlyAlertOnce(true)
            .setAutoCancel(true).setContentIntent(openApp(c)).build();
        try { ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).notify(ID_ALERT, n); } catch (Exception e) { }
    }

    /** 서버 함수 호출 (로그인 없이, 공개 키) */
    static String rpc(SharedPreferences p, String fn, JSONObject body) throws Exception {
        String base = p.getString("url", ""), key = p.getString("key", "");
        if (base.isEmpty() || key.isEmpty()) throw new Exception("no server");
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/rest/v1/rpc/" + fn).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000); c.setReadTimeout(15000);
        c.setRequestProperty("apikey", key);
        c.setRequestProperty("Content-Type", "application/json");
        c.setDoOutput(true);
        OutputStream os = c.getOutputStream();
        os.write(body.toString().getBytes("UTF-8")); os.close();
        int code = c.getResponseCode();
        InputStream is = code < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int k;
        if (is != null) { while ((k = is.read(buf)) > 0) bo.write(buf, 0, k); is.close(); }
        c.disconnect();
        String s = bo.toString("UTF-8");
        if (code >= 400) throw new Exception("HTTP " + code + " " + s);
        return s;
    }

    /** oemul_report 호출 — 앱 화면(crane.html)과 같은 서버 함수, 같은 기기 표식 */
    static boolean report(Context ctx, SharedPreferences p, String status, String work) {
        try {
            String tok = p.getString("token", "");
            if (tok.length() < 16) return false;
            double la = Double.parseDouble(p.getString("aLat", p.getString("lat", "0")));
            double ln = Double.parseDouble(p.getString("aLng", p.getString("lng", "0")));
            float boom = p.getFloat("boom", 0f);
            String eq = p.getString("eq", "");
            JSONObject b = new JSONObject()
                .put("p_token", tok).put("p_eq", eq.isEmpty() ? "unknown" : eq)
                .put("p_boom", boom > 0 ? (Object) boom : JSONObject.NULL)
                .put("p_lat", la).put("p_lng", ln).put("p_acc", (double) p.getFloat("acc", 0f))
                .put("p_work", work == null ? "" : work).put("p_dur", "")
                .put("p_phone", p.getString("phone", "")).put("p_status", status)
                .put("p_clear", JSONObject.NULL);
            rpc(p, "oemul_report", b);
            return true;
        } catch (Exception e) { return false; }
    }
}
