#!/bin/bash
# search.sh СЛОВО ИТОГ.png: ищет слово в открытом TikTok и снимает вкладки «Лучшее», «Видео» и «Люди» рядом. Слово латиницей. Запуск из корня исходников, после probe.sh.
. ./env.sh; export MSYS_NO_PATHCONV=1; A="$ADB"; O=mod/out/search; mkdir -p $O
# Нажимаем, только если впереди TikTok: иначе попали бы в чужое приложение
go() { "$A" shell "dumpsys window 2>/dev/null | grep mCurrentFocus" | grep -q "musically/" || { echo "впереди не TikTok"; exit 1; }; "$A" shell "input $1"; sleep $2; }
go "tap 108 2130" 1.5; go "tap 1010 175" 2; go "text $1" 1; go "keyevent 66" 5; "$A" exec-out screencap -p > $O/1.png
go "tap 360 303" 4; "$A" exec-out screencap -p > $O/2.png; go "tap 543 303" 4; "$A" exec-out screencap -p > $O/3.png
go "keyevent 4" .7; go "keyevent 4" .7
"$PY" - "$2" $O <<'P'
import sys
from PIL import Image
all=Image.new('RGB',(1100,780),'white')
for i in range(3): all.paste(Image.open('%s/%d.png'%(sys.argv[2],i+1)).convert('RGB').resize((360,780)),(370*i,0))
all.save(sys.argv[1])
P
rm -r mod/out/search
