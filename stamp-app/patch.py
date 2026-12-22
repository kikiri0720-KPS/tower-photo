# CI에서 cap add android 직후 실행: 권한 추가, 버전 번호, 아이콘 (현장사진표기 앱)
import os, re
build = os.environ.get('BUILD_NO', '1')
man = 'android/app/src/main/AndroidManifest.xml'
s = open(man, encoding='utf-8').read()
perms = ['CAMERA', 'READ_MEDIA_IMAGES', 'INTERNET', 'ACCESS_NETWORK_STATE', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']
add = ''.join('    <uses-permission android:name="android.permission.%s" />\n' % p
              for p in perms if ('android.permission.%s"' % p) not in s)
# 안드로이드 9 이하에서 Documents 폴더에 저장할 때만 필요
for p in ['READ_EXTERNAL_STORAGE', 'WRITE_EXTERNAL_STORAGE']:
    if ('android.permission.%s"' % p) not in s:
        add += '    <uses-permission android:name="android.permission.%s" android:maxSdkVersion="29" />\n' % p
s = s.replace('</manifest>', add + '</manifest>', 1)
if 'android.hardware.camera' not in s:
    s = s.replace('</manifest>', '    <uses-feature android:name="android.hardware.camera" android:required="false" />\n</manifest>', 1)
if 'requestLegacyExternalStorage' not in s:
    s = s.replace('<application', '<application android:requestLegacyExternalStorage="true"', 1)
open(man, 'w', encoding='utf-8').write(s)
g = 'android/app/build.gradle'
t = open(g, encoding='utf-8').read()
t = re.sub(r'versionCode \d+', 'versionCode %s' % build, t, 1)
t = re.sub(r'versionName "[^"]*"', 'versionName "1.0.%s"' % build, t, 1)
open(g, 'w', encoding='utf-8').write(t)
# 앱을 켤 때마다 서버의 최신 화면을 받음 (휴대폰에 남은 옛 화면을 쓰지 않음)
import glob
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

# 앱 아이콘: 남색 바탕 송전철탑 + 카메라 (stamp-app/res → 안드로이드 res)
import shutil
for d in glob.glob('res/mipmap-*'):
    dst = os.path.join('android/app/src/main/res', os.path.basename(d))
    os.makedirs(dst, exist_ok=True)
    for f in glob.glob(d + '/*.png'):
        shutil.copy(f, dst)
for f in glob.glob('android/app/src/main/res/**/ic_launcher*.webp', recursive=True):
    os.remove(f)
os.makedirs('android/app/src/main/res/mipmap-anydpi-v26', exist_ok=True)
xml = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/stamp_icon_bg"/>
    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>
</adaptive-icon>
'''
for n in ['ic_launcher.xml', 'ic_launcher_round.xml']:
    open('android/app/src/main/res/mipmap-anydpi-v26/' + n, 'w', encoding='utf-8').write(xml)
open('android/app/src/main/res/values/stamp_colors.xml', 'w', encoding='utf-8').write(
    '<?xml version="1.0" encoding="utf-8"?>\n<resources><color name="stamp_icon_bg">#1F3B57</color></resources>\n')
print('icon: tower on navy')
