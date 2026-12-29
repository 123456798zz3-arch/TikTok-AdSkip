#!/bin/bash
# rows.sh: заново посчитать приметы всех записанных роликов текущим кодом и веса по ним. Нужно, когда меняются приметы или варианты краёв
# (Traits, Montage, Bounds). Около двух минут. Прежние таблицы и веса остаются в mod/neo/train/прежние. Запуск из корня исходников.
# t31-н и t31b-н не пересчитываются: это нарисованная реклама, самих роликов уже нет. Так же и строки роликов из t31-с, у которых нет записи в mod/neo/like.
. ./env.sh; set -e -o pipefail; N=mod/neo/app/adskip; D=mod/neo/train; C=mod/cls/t-Run; O=mod/log/rows; [ ! -e $C ] || rm -r $C; [ ! -e $O ] || rm -r $O; mkdir -p $C $O $D/прежние
"$J/javac" -nowarn -encoding UTF-8 --release 11 -d $C $N/{Words,Bounds,Scan,Montage,Traits,Verdict,Weights,Speech}.java mod/neo/test/{Off,Run}.java 2>&1 | quiet
rows() { local out=$1; shift; "$J/java" -Dstdout.encoding=UTF-8 -Xmx3g -XX:ActiveProcessorCount=7 -Dplaces=1 -Dtrain=1 $OPT -cp $C app.adskip.Run "$@" > $O/$out 2>>$O/errors; }
( rows л mod/neo/feed/*.case; rows с mod/neo/like/*.case ) & ( OPT=-Dblank=1 rows лb mod/neo/feed/*.case; OPT=-Dblank=1 rows сb mod/neo/like/*.case ) & wait
[ "$(cut -f2 $O/л | sort -u | wc -l)" = 441 ] && [ "$(cut -f2 $O/лb | sort -u | wc -l)" = 441 ] || { echo "разобраны не все ролики, смотрите $O/errors"; exit 1; }
cp $D/*.gz $N/Weights.java $D/прежние/
"$PY" - <<'P'
import gzip,os
D='mod/neo/train/'; O='mod/log/rows/'; have={n[:-5] for n in os.listdir('mod/neo/like') if n.endswith('.case')}
def save(name,rows):
    with gzip.open(D+name+'.txt.gz','wt',encoding='utf8',newline='\n') as f: f.writelines(rows)
for b in ('','b'):
    s=lambda n:list(open(O+n+b,encoding='utf8'))
    old=[l for l in gzip.open(D+'t31%s-с.txt.gz'%b,'rt',encoding='utf8') if l.split('\t')[1] not in have]
    save('t31%s-л'%b,s('л')); save('t31%s-с'%b,old+[l for l in s('с') if l.split('\t')[1]!='r1']); print('t31%s: лента %d строк, свои %d'%(b,len(s('л')),len(s('с'))+len(old)))
P
"$PY" -W ignore mod/neo/weights.py $D/*.gz
