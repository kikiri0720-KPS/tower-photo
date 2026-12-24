package com.kps.oemul;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONArray;

/** 알림 버튼: [장비 사용 예정] → 관할 근무자(3D 기별관리)에게 새 알림, [작업 없음] → 이 자리 다시 안 알림 */
public class OemulActionReceiver extends BroadcastReceiver {
    static final String PLAN = "com.kps.oemul.PLAN", QUIET = "com.kps.oemul.QUIET";
    static final String PLAN_WORK = "장비 사용 예정 (알림에서 누름)";

    @Override public void onReceive(Context c, Intent intent) {
        final String act = intent.getAction();
        final PendingResult pr = goAsync();
        final Context ctx = c.getApplicationContext();
        new Thread(() -> {
            try {
                SharedPreferences p = OemulService.prefs(ctx);
                if (PLAN.equals(act)) {
                    OemulService.info(ctx, "보내는 중…", "관할 전력지사 근무자에게 장비 사용 예정을 알리고 있어요");
                    // 자동 감지로 이미 올라간 줄이 있으면 한 번 닫고 새로 올려야 근무자 폰에 새 알림이 감
                    OemulService.report(ctx, p, "done", "");
                    boolean ok = OemulService.report(ctx, p, "planned", PLAN_WORK);
                    if (ok) {
                        p.edit().putBoolean("planned", true).putString("pLat", p.getString("aLat", "0"))
                            .putString("pLng", p.getString("aLng", "0")).apply();
                        OemulService.info(ctx, "✔ 관할 근무자에게 알렸어요",
                            "이 현장에서는 근처 알림을 다시 띄우지 않아요. 붐을 펴기 전에 앱을 열어 안전하게 펼 수 있는 길이와 안전확인서를 확인하세요.");
                    } else {
                        OemulService.info(ctx, "보내지 못했어요", "인터넷 연결을 확인하고 앱을 열어 [작업 예정]을 다시 눌러 주세요.");
                    }
                } else if (QUIET.equals(act)) {
                    JSONArray q = new JSONArray(p.getString("quiet", "[]"));
                    // 알림이 울린 자리와 지금 자리를 함께 적음: 조금 움직인 뒤에 눌러도 두 곳 다 조용히
                    long now = System.currentTimeMillis();
                    String[][] at = {{p.getString("alLat", p.getString("aLat", "0")), p.getString("alLng", p.getString("aLng", "0"))}, {p.getString("lat", "0"), p.getString("lng", "0")}};
                    double[] one = null;
                    for (String[] s : at) {
                        double la = Double.parseDouble(s[0]), ln = Double.parseDouble(s[1]);
                        if ((la == 0 && ln == 0) || (one != null && OemulService.dist(one[0], one[1], la, ln) < 30)) continue;
                        one = new double[]{la, ln};
                        q.put(new JSONArray().put(la).put(ln).put(now));
                    }
                    JSONArray keep = new JSONArray();
                    for (int i = Math.max(0, q.length() - 30); i < q.length(); i++) keep.put(q.get(i));
                    p.edit().putString("quiet", keep.toString()).putBoolean("auto", false).apply();
                    OemulService.report(ctx, p, "done", "");
                    android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    nm.cancel(OemulService.ID_ALERT);
                }
            } catch (Exception e) {
            } finally { pr.finish(); }
        }).start();
    }
}
