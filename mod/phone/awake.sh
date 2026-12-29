#!/bin/bash
# awake.sh [минут]: не даёт экрану телефона погаснуть и заблокироваться, пока он на кабеле. По умолчанию 180 минут. Запускать в фоне из корня исходников.
# Если телефон открыт и его 3–4 минуты никто не трогал, посылает пустую клавишу: счётчик бездействия сбрасывается, на экране не меняется ничего.
# Погашенный или заблокированный телефон не будит. Кончается по времени или когда телефона нет на кабеле 10 минут.
. ./env.sh; export MSYS_NO_PATHCONV=1
end=$(( $(date +%s) + ${1:-180} * 60 )); seen=$(date +%s); was=; n=0; step=60; pressed=
say() { [ "$1" = "$was" ] || echo "$(date +%H:%M:%S) $1"; was=$1; }
while now=$(date +%s); [ $now -lt $end ]; do
  a=$("$ADB" shell "dumpsys power | grep -E 'mWakefulness=[A-Z]|lastUserActivityTime=|Screen off timeout: '; dumpsys window | grep mDreamingLockscreen=" 2>/dev/null)
  if [[ $a =~ lastUserActivityTime=[0-9]+\ \(([0-9]+)\ ms ]]; then
    idle=$(( BASH_REMATCH[1] / 1000 )); seen=$now
    [[ $a =~ timeout:\ ([0-9]+) ]] && limit=$(( BASH_REMATCH[1] / 1000 )) || limit=600
    # Обычно экран гаснет через 10 минут. Если человек поставил меньше, нажимать надо чаще
    wait=$(( limit / 3 < 200 ? limit / 3 : 200 )); step=$(( limit / 3 < 60 ? limit / 3 : 60 )); [ $step -ge 1 ] || step=1
    if [[ $a != *mWakefulness=Awake* || $a != *mDreamingLockscreen=false* ]]; then say "телефон погашен или заблокирован, жду, пока его откроют"; pressed=
    elif [ $idle -lt $wait ]; then say "экран держу"; pressed=
    elif [ -n "$pressed" ]; then say "ОШИБКА: нажал, а счётчик бездействия не сбросился, уже $idle с. Экран может погаснуть"; "$ADB" shell "input keyevent 0"
    else "$ADB" shell "input keyevent 0" && n=$((n+1)); pressed=1; say "экран держу"; sleep 1; continue
    fi
  else say "телефона нет на кабеле"; [ $((now - seen)) -lt ${LOST:-600} ] || { echo "$(date +%H:%M:%S) кончил: телефона нет на кабеле, нажатий $n"; exit; }
  fi
  sleep $step
done
echo "$(date +%H:%M:%S) кончил: время вышло, нажатий $n"
