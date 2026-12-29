#!/bin/bash
# Все проверки на ПК: bash mod/test.sh. Запуск из корня исходников, нужны только Java и Python. Ответ не ноль: что-то не прошло.
# Проверки друг от друга не зависят и идут рядом, у каждой своя папка в mod/cls и свой вывод в mod/log/test.
. ./env.sh; N=mod/neo/app/adskip; S=mod/stub/com/ss/android/ugc/aweme; T=mod/log/test; [ ! -e $T ] || rm -r $T; mkdir -p $T
FIND="$N/Words.java $N/Bounds.java $N/Scan.java $N/Montage.java $N/Traits.java $N/Verdict.java $N/Weights.java $N/Speech.java"
CLIP="$FIND $N/Player.java $N/Clip.java $N/Report.java"
# build КЛАСС файлы…: собрать в mod/cls/t-КЛАСС
build() { local dir=mod/cls/t-${1##*.}; shift; [ ! -e $dir ] || rm -r $dir; mkdir -p $dir; "$J/javac" -nowarn -encoding UTF-8 --release 11 -cp "$OJ" -d $dir "$@" 2>&1 | quiet; }
# try НАЗВАНИЕ ФАЙЛ команда…: последняя строка вывода идёт в отчёт, а если проверка не прошла, видно последние двадцать
try() {
  local name=$1 log=$T/$2.txt since=$SECONDS; shift 2
  if "$@" > $log 2>&1; then echo "$name: $(grep -v JDK_JAVA $log | tail -1), $((SECONDS-since)) с"; else echo "$name: НЕ ПРОШЛО
$(grep -v JDK_JAVA $log | tail -20)"; : > $T/bad; fi
}
# java КЛАСС файлы…: собрать и запустить
java() { build "$@"; "$J/java" -Dstdout.encoding=UTF-8 -Xmx3g -cp mod/cls/t-${1##*.} $1; }
# Очередь с настоящим разбором идёт четырьмя частями сразу: отдельные случаи и случайная работа с тремя семенами
queue() {
  local p; build app.adskip.QueueTest "$@"
  for p in cases 1 2 3; do "$J/java" -Dstdout.encoding=UTF-8 -Xmx2g -cp mod/cls/t-QueueTest app.adskip.QueueTest $p > $T/queue-$p 2>&1 & done; wait
  cat $T/queue-*; awk '/^[0-9]+ из [0-9]+/ {n++; a+=$1; b+=$3} END {print a" из "b; exit !(n==4 && a==b)}' $T/queue-*
}
run() { "$J/java" -Dstdout.encoding=UTF-8 -Xmx4g -XX:ActiveProcessorCount=${CORES:-12} $OPT -cp mod/cls/t-Run app.adskip.Run "$@" 2>&1; }
# Записи роликов с телефона: рядом с каждой в .want то, что должно найтись. На телефоне кадры и надписи приходят в разном порядке,
# просмотр прерывают другие ролики, а ответ от этого меняться не должен. Поэтому каждая запись идёт четырьмя способами.
like() {
  local n=0 i=0 o; cat mod/neo/like/*.want > $T/want
  for o in "" "-Dlive=0 -Dspeed=9 -Dpage=.3" "-Dlive=0 -Dspeed=15 -Dpage=.7" "-Dstop=.3 -Dseed=2"; do
    i=$((i+1)); OPT="$o" CORES=4 run mod/neo/like/*.case | grep -P "^R\t" | cut -f2,3 > $T/found-$i &
  done; wait
  for i in 1 2 3 4; do "$PY" mod/test/like.py $T/want $T/found-$i > $T/like-$i || { echo "порядок $i"; cat $T/like-$i; }; n=$((n+$(tail -1 $T/like-$i))); done
  echo "$n из $((4*$(wc -l < $T/want)))"; [ $n = $((4*$(wc -l < $T/want))) ]
}
# Ролики ленты: хуже, чем было при выпуске, стать не должно.
feed() { run mod/neo/feed/*.case > $T/feed || { grep -v JDK_JAVA $T/feed | grep -A 8 "Exception"; return 1; }; "$PY" mod/neo/score.py $T/feed -least=59,58,1 > $T/score; local bad=$?; head -1 $T/score; return $bad; }
# Зритель открыл ролик и смотрит с начала, а кадры и надписи приходят со скоростью телефона, обычной и медленной. Сколько секунд рекламы он
# увидит и сколько сюжета потеряет.
watch() {
  local K=$("$PY" -c "import sys; sys.path.insert(0,'mod/neo'); from score import A; sys.stdout.write(','.join(A))") o i=0
  for o in "-Dload=.8 -Dspeed=7 -Dpage=.3" "-Dload=1.5 -Dspeed=4.7 -Dpage=.7"; do i=$((i+1)); OPT="-Dlive=0 -Donly=$K $o" CORES=6 run mod/neo/feed/*.case mod/neo/like/*.case > $T/live-$i & done; wait
  "$PY" mod/neo/watch.py $T/live-1 $T/live-2 -most=24
}

# Установщик: разница, докачка с плохого сервера, сборка, подпись и капризное хранилище ключей. Подпись проверяет apksigner самого Android
setup() {
  local o=mod/cls/t-SetupTest s=mod/setup/java/app/adskip/setup; [ ! -e $o ] || rm -r $o; mkdir -p $o/tmp
  "$J/keytool" -genkeypair -alias k -keyalg EC -groupname secp256r1 -dname CN=test -storetype PKCS12 -storepass adskip -keystore $o/tmp/ec.p12 2>&1 | quiet
  "$J/keytool" -genkeypair -alias k -keyalg RSA -keysize 2048 -dname CN=test -storetype PKCS12 -storepass adskip -keystore $o/tmp/rsa.p12 2>&1 | quiet
  "$J/javac" -encoding UTF-8 -d $o $(find mod/test/setup/fakes -name '*.java') 2>&1 | quiet
  "$J/javac" -nowarn -encoding UTF-8 -cp "$BT/lib/apksigner.jar;$AJ" -d $o mod/test/setup/SetupTest.java $s/*.java mod/setup/pc/app/adskip/setup/Diff.java 2>&1 | quiet
  "$J/java" -Dstdout.encoding=UTF-8 -cp "$o;$BT/lib/apksigner.jar" app.adskip.setup.SetupTest $o/tmp
}

# Очередь следит за настоящим временем, поэтому тяжёлые прогоны по записям идут после неё.
try "перемотка" player java app.adskip.PlayerTest $N/{Words,Bounds,Player}.java mod/test/player/PlayerTest.java &
try "лента без рекламы и эфиров" filter java FeedTest $(find mod/stub -name '*.java' | xargs grep -L "android\.\(view\|app\|content\|widget\)") $(find mod/src -name '*.java') mod/test/feed/FeedTest.java &
try "речь" speech java app.adskip.SpeechTest $N/{Words,Bounds,Speech}.java mod/test/speech/SpeechTest.java &
try "отчёт и счётчик" report java app.adskip.ReportTest $CLIP $N/Stats.java mod/neo/test/{Off,Run}.java $(find mod/test/report/fakes -name '*.java') mod/test/report/ReportTest.java &
try "нарисованные ролики" plates java app.adskip.PlateTest $FIND mod/test/plates/PlateTest.java &
try "очередь" watch java app.adskip.WatchTest $CLIP $N/Watch.java mod/test/watch/fakes/*.java mod/test/watch/WatchTest.java &
try "очередь с настоящим разбором" queue queue $CLIP $N/{Watch,Film,Tiny,Reader}.java $(find mod/test/queue/fakes -name '*.java') mod/test/queue/QueueTest.java &
try "страна" region java app.adskip.RegionTest $N/{Region,Log}.java mod/stub/com/bytedance/i18n/region/network/model/*.java $(find mod/test/region/fakes -name '*.java') mod/test/region/RegionTest.java &
try "сохранение без знака" save java app.adskip.SaveTest $N/{Version,Pick,Fetch,Kind,Save,Share}.java $S/base/model/UrlModel.java $S/feed/model/{VideoUrlModel,PhotoModeImageInfo,PhotoModeImageUrlModel}.java $S/share/improve/pkg/AwemeSharePackage.java $(find mod/test/save/fakes -name '*.java') mod/test/save/SaveTest.java &
try "место карточки в меню" menu "$PY" mod/test/menu.py &
try "установщик" setup setup &
build app.adskip.Run $FIND mod/neo/test/{Off,Run}.java
wait
# Записи роликов в репозиторий не входят: это чужие видео и личная лента
if ls mod/neo/like/*.case mod/neo/feed/*.case > /dev/null 2>&1; then
  try "свои записи" like like
  try "ролики ленты" feed feed
  try "что видит зритель" live watch
else echo "записей роликов нет, поиск на настоящих роликах не проверен"; fi
[ ! -e $T/bad ]
