"""ui.py [слово]: что сейчас на экране телефона. Со словом: печатает середину первого элемента, где оно есть, или ничего (код 1)."""
import os
import re
import subprocess
import sys

env = dict(os.environ, MSYS_NO_PATHCONV='1')
adb = os.environ.get('ADB') or sys.exit('нет ADB: сначала . ./env.sh и export ADB')
x = subprocess.run([adb, 'exec-out', 'uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1; cat /data/local/tmp/u.xml; rm -f /data/local/tmp/u.xml'], capture_output=True, env=env).stdout.decode('utf-8', 'replace')
want = sys.argv[1].lower() if len(sys.argv) > 1 else None
for n in re.findall(r'<node [^>]*>', x):
    a = dict(re.findall(r'([\w-]+)="([^"]*)"', n))
    t = (a.get('text') or a.get('content-desc') or '').replace('&#10;', ' ').strip()
    if not t:
        continue
    l, u, r, d = map(int, re.findall(r'\d+', a['bounds']))
    if want is None:
        print(f'{(l + r) // 2},{(u + d) // 2}  {t[:60]}')
    elif want in t.lower():
        print((l + r) // 2, (u + d) // 2)
        sys.exit(0)
sys.exit(1 if want else 0)
