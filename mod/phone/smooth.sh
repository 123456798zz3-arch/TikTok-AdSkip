#!/bin/bash
# smooth.sh: плавность, пока мод разбирает ролики. Открой просмотр роликов из чата: листает туда и обратно восемь раз и считает кадры интерфейса.
. ./env.sh; export MSYS_NO_PATHCONV=1
case "$("$ADB" shell "dumpsys window 2>/dev/null | grep -m1 mCurrentFocus")" in *musically/*) ;; *) echo "впереди не TikTok"; exit 1;; esac
"$ADB" shell "P=com.zhiliaoapp.musically; dumpsys gfxinfo \$P reset >/dev/null; for i in 1 2 3 4; do input swipe 540 700 540 1800 180; sleep 1.2; input swipe 540 700 540 1800 180; sleep 1.2; input swipe 540 1700 540 500 180; sleep 1.2; input swipe 540 1700 540 500 180; sleep 1.2; done; dumpsys gfxinfo \$P | grep -E 'Total frames|Janky frames|percentile|Missed Vsync|Slow UI|Slow issue' | sort | uniq -c | head -16; top -b -n 1 | grep musically | head -2; logcat -d | grep ' AdSkip *:' | tail -3 | cut -c7-160"
