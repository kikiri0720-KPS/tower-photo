package com.kps.oemul;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 휴대폰을 켜거나 앱을 업데이트하면, 앱을 열지 않아도 감시를 다시 시작 */
public class OemulBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) { OemulService.start(c.getApplicationContext()); }
}
