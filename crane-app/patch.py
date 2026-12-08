# CI에서 cap add android 직후 실행: 권한 추가, 버전 번호, 항상 최신 화면 (송전선 접근경보 · 기사용)
import os, re, glob
build = os.environ.get('BUILD_NO', '1')
man = 'android/app/src/main/AndroidManifest.xml'
s = open(man, encoding='utf-8').read()
perms = ['ACCESS_COARSE_LOCATION','ACCESS_FINE_LOCATION','ACCESS_BACKGROUND_LOCATION',
         'FOREGROUND_SERVICE','FOREGROUND_SERVICE_LOCATION','POST_NOTIFICATIONS',
         'WAKE_LOCK','VIBRATE','INTERNET','ACCESS_NETWORK_STATE']
add = ''.join('    <uses-permission android:name="android.permission.%s" />\n' % p
              for p in perms if ('android.permission.%s"' % p) not in s)
for p in ['READ_EXTERNAL_STORAGE', 'WRITE_EXTERNAL_STORAGE']:
    if ('android.permission.%s"' % p) not in s:
        add += '    <uses-permission android:name="android.permission.%s" android:maxSdkVersion="29" />\n' % p
s = s.replace('</manifest>', add + '</manifest>', 1)
if 'requestLegacyExternalStorage' not in s:
    s = s.replace('<application', '<application android:requestLegacyExternalStorage="true"', 1)
open(man, 'w', encoding='utf-8').write(s)
g = 'android/app/build.gradle'
t = open(g, encoding='utf-8').read()
t = re.sub(r'versionCode \d+', 'versionCode %s' % build, t, 1)
t = re.sub(r'versionName "[^"]*"', 'versionName "1.0.%s"' % build, t, 1)
open(g, 'w', encoding='utf-8').write(t)
for f in glob.glob('android/app/src/main/java/**/MainActivity.java', recursive=True):
    pkg = open(f, encoding='utf-8').read().split(';')[0]
    open(f, 'w', encoding='utf-8').write(pkg + """;
import android.os.Bundle;
import android.webkit.WebSettings;
import com.getcapacitor.BridgeActivity;
public class MainActivity extends BridgeActivity {
  @Override
  public void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    try { getBridge().getWebView().clearCache(true); getBridge().getWebView().getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE); } catch (Exception e) {}
  }
}
""")
    print('MainActivity no-cache:', f)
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
