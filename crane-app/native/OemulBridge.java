package com.kps.oemul;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.webkit.JavascriptInterface;
import org.json.JSONObject;

/** 앱 화면(crane.html) ↔ 백그라운드 감시: 기사 정보·서버 주소를 넘기고, 상태를 맞춤 */
public class OemulBridge {
    private final Activity a;
    OemulBridge(Activity a) { this.a = a; }

    @JavascriptInterface public void setProfile(String json) {
        try {
            JSONObject j = new JSONObject(json);
            SharedPreferences.Editor e = OemulService.prefs(a).edit();
            e.putString("url", j.optString("url", "")).putString("key", j.optString("key", ""))
             .putString("token", j.optString("token", "")).putString("eq", j.optString("eq", ""))
             .putFloat("boom", (float) j.optDouble("boom", 0)).putString("phone", j.optString("phone", ""))
             .putString("name", j.optString("name", "")).putBoolean("setup", j.optInt("setup", 0) == 1).apply();
            OemulService.start(a);
        } catch (Exception e) { }
    }
    @JavascriptInterface public void setPlanned(boolean on, double lat, double lng) {
        SharedPreferences.Editor e = OemulService.prefs(a).edit().putBoolean("planned", on);
        if (on && (lat != 0 || lng != 0)) e.putString("pLat", String.valueOf(lat)).putString("pLng", String.valueOf(lng));
        e.apply();
    }
    @JavascriptInterface public boolean isPlanned() { return OemulService.prefs(a).getBoolean("planned", false); }
    @JavascriptInterface public void setQuiet(String json) {
        SharedPreferences p = OemulService.prefs(a);
        p.edit().putString("quiet", json).apply();
        try {   // 앱 화면에서 [작업 없음]을 눌렀으면 떠 있던 휴대폰 알림도 지움
            if (OemulService.quietHere(p, Double.parseDouble(p.getString("lat", "0")), Double.parseDouble(p.getString("lng", "0")), 30f))
                ((android.app.NotificationManager) a.getSystemService(android.content.Context.NOTIFICATION_SERVICE)).cancel(OemulService.ID_ALERT);
        } catch (Exception e) { }
    }
    @JavascriptInterface public String getQuiet() { return OemulService.prefs(a).getString("quiet", "[]"); }
    @JavascriptInterface public boolean bgAllowed() {
        if (Build.VERSION.SDK_INT < 29) return OemulService.hasLoc(a);
        return a.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    @JavascriptInterface public void requestPerms() { a.runOnUiThread(() -> MainActivity.askPerms(a)); }
}
