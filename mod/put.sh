#!/bin/bash
# Собрать всё и поставить поверх мода: put.sh папка-для-подписанного. Запуск из корня исходников.
set -e; bash mod/make.sh "$1"; . ./env.sh
export MSYS_NO_PATHCONV=1; cd "$1"; "$ADB" install-multiple -r *.apk 2>&1 | tail -1
"$ADB" logcat -c; "$ADB" shell "am start -W -n com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity" | grep Status
