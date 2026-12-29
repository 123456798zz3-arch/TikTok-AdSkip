#!/bin/bash
# probe.sh КАРТА СТРАНА [СМАХИВАНИЙ]: перезапускает TikTok в проверочной сборке из make.py, листает ленту и печатает, какую страну видит сервер и что пришло.
# КАРТА: ru, если телефон должен притвориться российским, иначе пусто. СТРАНА: код из списка мода, минус — не менять, auto — авто, пусто — как выбрано в меню. Запуск из корня исходников.
# Сервер запоминает последнюю карту, и после российской лента на пару минут становится старой. Поэтому настоящую российскую карту не отправляем никогда.
[ "$1" != ru ] || case "$2" in ""|-) echo "российская карта без подмены: так нельзя, укажите auto или страну"; exit 1;; esac
. ./env.sh; export MSYS_NO_PATHCONV=1; A="$ADB"
"$A" shell "am force-stop com.zhiliaoapp.musically; setprop debug.adskip.sim '$1'; setprop debug.adskip.region '$2'"; "$A" logcat -c
"$A" shell "am start -W -n com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity" | grep -E "Status"
"$A" shell <<SH
sleep 7
i=0
while [ \$i -lt ${3:-24} ]; do
  f="\$(dumpsys window 2>/dev/null | grep mCurrentFocus)"
  case "\$f" in *musically/*) ;; *) echo "впереди не TikTok: \$f"; break;; esac
  input swipe 540 1600 540 500 120
  i=\$((i+1)); sleep 0.7
done
sleep 2
SH
"$A" logcat -d | grep -E " AdSkip *:" | grep -E "страна:|проба:|ошибка" | sed 's/^.*AdSkip *: //' | awk '/роликов/{last=$0; next} {print} END{print last}' | cut -c1-900
