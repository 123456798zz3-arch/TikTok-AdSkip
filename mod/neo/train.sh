#!/bin/bash
# train.sh [КЛЮЧ…]: пересчитать веса мода. КЛЮЧ: запись из mod/neo/like, которую добавляем к обучению; её реклама уже записана в labels.txt.
# Прежние веса остаются в mod/neo/train/Weights-прежние.java. После пересчёта: hope.py mod/neo/train/*.gz и mod/test.sh. Запуск из корня исходников.
. ./env.sh; set -e -o pipefail; N=mod/neo/app/adskip; D=mod/neo/train; C=mod/cls/t-Run; [ ! -e $C ] || rm -r $C; mkdir -p $C mod/log
"$J/javac" -nowarn -encoding UTF-8 --release 11 -d $C $N/{Words,Bounds,Scan,Montage,Traits,Verdict,Weights,Speech}.java mod/neo/test/{Off,Run}.java 2>&1 | quiet
for k in "$@"; do
  "$J/java" -Dstdout.encoding=UTF-8 -Dplaces=1 -Dtrain=1 -cp $C app.adskip.Run mod/neo/like/$k.case 2>/dev/null | gzip -9 > $D/$k.txt.gz
  "$J/java" -Dstdout.encoding=UTF-8 -Dplaces=1 -Dtrain=1 -Dblank=1 -cp $C app.adskip.Run mod/neo/like/$k.case 2>/dev/null | gzip -9 > $D/${k}b-.txt.gz
  echo "$k: мест $(zcat $D/$k.txt.gz | grep -c '^P'), без названий $(zcat $D/${k}b-.txt.gz | grep -c '^P')"
done
cp $N/Weights.java $D/Weights-прежние.java; "$PY" mod/neo/weights.py $D/*.gz
