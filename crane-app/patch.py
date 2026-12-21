# CI에서 cap add android 직후 실행: 권한 추가, 버전 번호, 항상 최신 화면 (송전선 접근경보 · 기사용)
import os, re, glob
build = os.environ.get('BUILD_NO', '1')
man = 'android/app/src/main/AndroidManifest.xml'
s = open(man, encoding='utf-8').read()
perms = ['ACCESS_COARSE_LOCATION','ACCESS_FINE_LOCATION','ACCESS_BACKGROUND_LOCATION',
         'FOREGROUND_SERVICE','FOREGROUND_SERVICE_LOCATION','POST_NOTIFICATIONS',
         'WAKE_LOCK','VIBRATE','INTERNET','ACCESS_NETWORK_STATE','RECEIVE_BOOT_COMPLETED']
add = ''.join('    <uses-permission android:name="android.permission.%s" />\n' % p
              for p in perms if ('android.permission.%s"' % p) not in s)
for p in ['READ_EXTERNAL_STORAGE', 'WRITE_EXTERNAL_STORAGE']:
    if ('android.permission.%s"' % p) not in s:
        add += '    <uses-permission android:name="android.permission.%s" android:maxSdkVersion="29" />\n' % p
s = s.replace('</manifest>', add + '</manifest>', 1)
if 'requestLegacyExternalStorage' not in s:
    s = s.replace('<application', '<application android:requestLegacyExternalStorage="true"', 1)
# 백그라운드 감시 서비스 · 알림 버튼 · 부팅 시 자동 시작
comp = '''
        <service android:name=".OemulService" android:exported="false" android:foregroundServiceType="location" />
        <receiver android:name=".OemulActionReceiver" android:exported="false" />
        <receiver android:name=".OemulBootReceiver" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>
'''
if 'OemulService' not in s:
    s = s.replace('</application>', comp + '    </application>', 1)
open(man, 'w', encoding='utf-8').write(s)
g = 'android/app/build.gradle'
t = open(g, encoding='utf-8').read()
t = re.sub(r'versionCode \d+', 'versionCode %s' % build, t, 1)
t = re.sub(r'versionName "[^"]*"', 'versionName "1.0.%s"' % build, t, 1)
open(g, 'w', encoding='utf-8').write(t)
for f in glob.glob('android/app/src/main/java/**/MainActivity.java', recursive=True):
    pkg = open(f, encoding='utf-8').read().split(';')[0]
    open(f, 'w', encoding='utf-8').write(pkg + """;
import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;
import com.getcapacitor.BridgeActivity;
import java.util.ArrayList;
public class MainActivity extends BridgeActivity {
  private boolean reloaded = false;
  @Override
  public void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    try {
      final WebView w = getBridge().getWebView();
      w.clearCache(true); w.getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE);
      w.addJavascriptInterface(new OemulBridge(this), "OemulNative");   // 화면 ↔ 백그라운드 감시 연결
      w.postDelayed(() -> { try { w.evaluateJavascript("typeof window.OemulNative", v -> {
        if (v != null && v.contains("undefined") && !reloaded) { reloaded = true; w.reload(); } }); } catch (Exception e) {} }, 5000);
    } catch (Exception e) {}
    OemulService.start(this);
  }
  @Override public void onResume() { super.onResume(); OemulService.appVisible = true; }
  @Override public void onPause() { OemulService.appVisible = false; super.onPause(); }
  static void askPerms(Activity a) {
    if (Build.VERSION.SDK_INT < 23) return;
    ArrayList<String> l = new ArrayList<>();
    if (!OemulService.hasLoc(a)) { l.add(Manifest.permission.ACCESS_FINE_LOCATION); l.add(Manifest.permission.ACCESS_COARSE_LOCATION); }
    if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) l.add("android.permission.POST_NOTIFICATIONS");
    if (!l.isEmpty()) { a.requestPermissions(l.toArray(new String[0]), 901); return; }
    if (Build.VERSION.SDK_INT >= 29 && a.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED)
      a.requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 902);   // '항상 허용'
  }
  @Override
  public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    if (requestCode == 901 && OemulService.hasLoc(this)) askPerms(this);
    OemulService.start(this);
  }
}
""")
    print('MainActivity: no-cache + OemulNative bridge:', f)
    # 백그라운드 감시(서비스·알림 버튼·부팅 시작) 자바 파일을 같은 패키지에 넣기
    import shutil
    for jf in glob.glob('native/*.java'):
        shutil.copy(jf, os.path.dirname(f))
        print('native:', os.path.basename(jf))
print('patched; versionCode', build)
# 앱 아이콘: 노란 바탕 크레인 (crane-app/res → 안드로이드 res)
import shutil
for d in glob.glob('res/mipmap-*'):
    dst = os.path.join('android/app/src/main/res', os.path.basename(d))
    os.makedirs(dst, exist_ok=True)
    for f in glob.glob(d + '/*.png'):
        shutil.copy(f, dst)
for f in glob.glob('android/app/src/main/res/**/ic_launcher*.webp', recursive=True):
    os.remove(f)   # 기본 아이콘(webp)이 있으면 지워서 새 PNG가 쓰이게
bg = 'android/app/src/main/res/values/ic_launcher_background.xml'
if os.path.exists(bg):
    t = open(bg, encoding='utf-8').read()
    t = re.sub(r'#[0-9A-Fa-f]{6,8}', '#FFCC00', t)
    open(bg, 'w', encoding='utf-8').write(t)
print('icon: crane')
# 적응형 아이콘(안드로이드 8 이상)도 노란 바탕 + 크레인 PNG를 쓰게 직접 지정
os.makedirs('android/app/src/main/res/mipmap-anydpi-v26', exist_ok=True)
xml = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/oemul_icon_bg"/>
    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>
</adaptive-icon>
'''
for n in ['ic_launcher.xml', 'ic_launcher_round.xml']:
    open('android/app/src/main/res/mipmap-anydpi-v26/' + n, 'w', encoding='utf-8').write(xml)
open('android/app/src/main/res/values/oemul_colors.xml', 'w', encoding='utf-8').write(
    '<?xml version="1.0" encoding="utf-8"?>\n<resources><color name="oemul_icon_bg">#FFCC00</color></resources>\n')
print('adaptive icon: crane on yellow')
