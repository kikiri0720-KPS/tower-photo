# 로또 당첨번호를 받아 lotto/data.json 에 회차별로 쌓음 (GitHub Actions에서 실행)
# 동행복권 옛 API(getLottoNumber)는 2026년 개편으로 없어졌고 해외 서버도 막혀서,
# 공개 자료(smok95.github.io/lotto)에서 받고 번호를 검사한 뒤 저장함
import json, os, time, urllib.request
P = os.path.join(os.path.dirname(__file__), 'data.json')
try:
    D = json.load(open(P, encoding='utf-8'))
except Exception:
    D = {'draws': []}
have = {d['n']: d for d in D['draws']}
UA = {'User-Agent': 'Mozilla/5.0 lotto-bot'}

def get(url):
    return json.loads(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60).read().decode('utf-8'))

def add(r):
    try:
        n = int(r['draw_no']); nums = sorted(int(x) for x in r['numbers']); b = int(r['bonus_no'])
        date = str(r.get('date', ''))[:10]
    except Exception:
        return
    if len(nums) != 6 or len(set(nums)) != 6 or not all(1 <= x <= 45 for x in nums + [b]) or b in nums:
        return
    have[n] = {'n': n, 'date': date, 'nums': nums, 'bonus': b}

for url in ['https://smok95.github.io/lotto/results/all.json', 'https://smok95.github.io/lotto/results/latest.json']:
    try:
        j = get(url)
        for r in (j if isinstance(j, list) else [j]):
            add(r)
        print('ok', url)
    except Exception as e:
        print('fail', url, e)

D['draws'] = sorted(have.values(), key=lambda d: d['n'])
D['updated'] = time.strftime('%Y-%m-%d %H:%M', time.gmtime(time.time() + 9 * 3600))
D['source'] = 'smok95.github.io/lotto (공개 자료, 공식 결과는 동행복권에서 확인)'
json.dump(D, open(P, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
print('total', len(D['draws']), 'last', D['draws'][-1] if D['draws'] else None)
