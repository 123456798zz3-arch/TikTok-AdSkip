#!/bin/bash
# speed.sh ССЫЛКИ.txt [ждать с]: открывает ролики по ссылкам и показывает, как быстро мод их разобрал. В строке файла: имя, длина, ссылка.
. ./env.sh; export MSYS_NO_PATHCONV=1; "$ADB" logcat -c
tr -d '\r' < "$1" | while read -r n length link; do
  case "$("$ADB" shell "dumpsys window 2>/dev/null | grep -m1 mCurrentFocus" </dev/null)" in *musically/*) ;; *) echo "впереди не TikTok"; exit 1;; esac
  "$ADB" shell "am start -a android.intent.action.VIEW -d '$link' com.zhiliaoapp.musically >/dev/null 2>&1; for i in \$(seq 1 $(( ${2:-25} * 2 ))); do sleep .5; logcat -d | grep ' AdSkip *: ролик' | grep -q ': $(printf %.0f "$length") с, на экране' && break; done" </dev/null
done
"$ADB" shell "logcat -d | grep ' AdSkip *: ролик'" | "$PY" -c "
import re,sys
sys.stdin.reconfigure(encoding='utf-8')
for l in sys.stdin:
    m=re.search(r'(ролик \\d+): (\\d+) с, .*начат (\\d+), монтаж (\\d+), всё (\\d+), вставок (\\d+)(?:, первая через (\\d+))?(.*), страниц (\\d+), кадры за (\\d+) мс(.*?)(?:чтение (\\d+) мс)?\$',l.strip())
    if m:
        g=m.groups(); b=int(g[2]); print(f'{g[0]}: {g[1]:>3} с | первая вставка через {(int(g[6])-b)/1000 if g[6] else 0:.1f} с | весь разбор {(int(g[4])-b)/1000:.1f} с | страниц {g[8]} | кадры {int(g[9])/1000:.1f} с | чтение {g[11]} мс |{g[7]}')"
