#!/bin/bash
# rec.sh ИМЯ СЕКУНД "действия на телефоне": записать экран, пока идут действия. Только если впереди TikTok. Итог: mod/neo/ИМЯ.mp4
. ./env.sh; export MSYS_NO_PATHCONV=1
case "$("$ADB" shell "dumpsys window 2>/dev/null | grep -m1 mCurrentFocus" 2>/dev/null)" in *musically/*) ;; *) echo "впереди не TikTok"; exit 1;; esac
"$ADB" shell "rm -f /data/local/tmp/r.mp4; (screenrecord --time-limit $2 --size 540x1170 --bit-rate 3000000 /data/local/tmp/r.mp4 &); sleep 1; $3; while pidof screenrecord >/dev/null; do sleep .5; done"
"$ADB" pull /data/local/tmp/r.mp4 "$(cygpath -w "$PWD/mod/neo/$1.mp4")" | tail -1; "$ADB" shell "rm -f /data/local/tmp/r.mp4"
