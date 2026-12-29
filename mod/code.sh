#!/bin/bash
# Собирает наш код и вписывает вызовы. Результат: mod/new/часть/… Запуск из корня исходников.
. ./env.sh; set -e -o pipefail; N=mod/new
rm -rf mod/new mod/jar mod/log mod/cls/stub3 mod/cls/feed mod/out
mkdir -p $N/base/assets/adskip $N/split_config.arm64_v8a/lib/arm64-v8a mod/jar mod/log mod/cls/stub3 mod/cls/feed mod/out
"$J/javac" -encoding UTF-8 -cp "mod/tools/*" -d mod/out mod/java/*.java 2>&1 | quiet
"$J/javac" -encoding UTF-8 --release 11 -cp "$AJ" -d mod/cls/stub3 $(find mod/stub -name '*.java' -not -path 'mod/stub/android/*') 2>&1 | quiet
"$J/javac" -encoding UTF-8 --release 11 -cp "mod/cls/stub3;$AJ;$OJ" -d mod/cls/feed $(find mod/src mod/neo/app -name '*.java') 2>&1 | quiet
[ -e mod/cls/feed/app/adskip/Skip.class ]
"$J/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$AJ" --classpath mod/cls/stub3 --output mod/jar "$OJ" $(find mod/cls/feed -name '*.class') 2>&1 | quiet
cp mod/jar/classes.dex $N/base/classes18.dex
cp mod/lib/models/{find.onnx,read.onnx,chars.json} $N/base/assets/adskip/
cp mod/lib/libonnxruntime.so mod/lib/libonnxruntime4j_jni.so $N/split_config.arm64_v8a/lib/arm64-v8a/
grep -v '^#' mod/edits.txt | awk 'NF {print $1" "$2}' | sort -u | tr -d '\r' > mod/log/files.txt
"$PY" mod/dex.py "$ORIG"
while read -r part dex; do (
  mkdir -p "$N/$part"; awk -v p="$part" -v d="$dex" '$1==p && $2==d {print $3,$4,$5,$6}' mod/edits.txt > "mod/log/$part-$dex.txt"
  "$J/java" -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Dfile.encoding=UTF-8 -Xmx2g -cp "mod/tools/*;mod/out" Patch "mod/dex/${part}__$dex" "$N/$part/$dex" "mod/log/$part-$dex.txt" > "mod/log/$part-$dex.out" 2>&1 || echo "СБОЙ $part $dex" >> "mod/log/$part-$dex.out"
  "$J/java" -Dstdout.encoding=UTF-8 -Xmx2g -cp "mod/tools/*;mod/out" Same "mod/dex/${part}__$dex" "$N/$part/$dex" > "mod/log/$part-$dex.same" 2>&1 ) & done < mod/log/files.txt; wait
# Каждый вызов из мода в TikTok и обратно должен существовать, иначе сборка останавливается
ADSKIP_APKS="$(cygpath -w "$PWD/$ORIG")" "$J/java" -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Xmx3g -cp "mod/tools/*;mod/out" Refs "$AJ" mod/jar/classes.dex $(find $N -name 'classes*.dex' -not -name classes18.dex)
