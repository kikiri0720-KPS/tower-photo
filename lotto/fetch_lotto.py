# 동행복권 당첨번호를 받아 lotto/data.json 에 회차별로 쌓음 (GitHub Actions에서 실행)
import json, os, time, urllib.request
P = os.path.join(os.path.dirname(__file__), 'data.json')
try:
    D = json.load(open(P, encoding='utf-8'))
except Exception:
    D = {'draws': []}
have = {d['n'] for d in D['draws']}
n = max(have) + 1 if have else 1
UA = {'User-Agent': 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36',
      'Referer': 'https://www.dhlottery.co.kr/'}
fails = 0
while fails < 2:
    url = f'https://www.dhlottery.co.kr/common.do?method=getLottoNumber&drwNo={n}'
    try:
        r = json.loads(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=20).read().decode('utf-8'))
    except Exception as e:
        print('fail', n, e); fails += 1; time.sleep(2); continue
    if r.get('returnValue') != 'success':
        break
    D['draws'].append({'n': r['drwNo'], 'date': r['drwNoDate'],
                       'nums': [r[f'drwtNo{i}'] for i in range(1, 7)], 'bonus': r['bnusNo']})
    print('ok', n); n += 1; fails = 0; time.sleep(0.15)
D['draws'].sort(key=lambda d: d['n'])
D['updated'] = time.strftime('%Y-%m-%d %H:%M', time.gmtime(time.time() + 9 * 3600))
json.dump(D, open(P, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
print('total', len(D['draws']))
