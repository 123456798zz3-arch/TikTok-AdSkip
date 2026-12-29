#!/bin/bash
# Один APK-установщик из всех частей: build.sh ПАПКА-С-ЧАСТЯМИ ИТОГ.apk. Запуск из корня исходников.
. ./env.sh; . ./sign.sh; set -e -o pipefail; O=mod/setup/out; [ ! -e $O ] || rm -r $O; mkdir -p $O/cls $O/dex
# По относительному пути папку целиком эта программа на Windows молча пропускает, поэтому даём файлы поштучно и с обратной чертой
"$BT/aapt2.exe" compile $(find mod/setup/res -type f | tr / '\\') -o $O/res.zip
"$BT/aapt2.exe" link -o $O/a.apk -I "$AJ" --manifest mod/setup/AndroidManifest.xml $O/res.zip
"$J/javac" -encoding UTF-8 --release 11 -Xlint:deprecation -cp "$AJ" -d $O/cls mod/setup/java/app/adskip/setup/*.java 2>&1 | quiet
"$J/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 28 --lib "$AJ" --output $O/dex $(find $O/cls -name '*.class') 2>&1 | quiet
"$PY" - "$1" $O <<'P'
import sys,zipfile,pathlib
src,out=pathlib.Path(sys.argv[1]),pathlib.Path(sys.argv[2])
parts=sorted(src.glob('*.apk'))
assert parts,'нет частей'
with zipfile.ZipFile(out/'a.apk','a') as z:
    z.write(out/'dex/classes.dex','classes.dex',zipfile.ZIP_DEFLATED)
    z.writestr('assets/parts.txt',''.join(f'{p.name} {p.stat().st_size}\n' for p in parts),zipfile.ZIP_DEFLATED)
    for p in parts: z.write(p,'assets/parts/'+p.name,zipfile.ZIP_DEFLATED,6)
print('частей',len(parts))
P
"$BT/zipalign.exe" -f -P 16 4 $O/a.apk $O/b.apk; sign $O/b.apk
"$J/java" -jar "$BT/lib/apksigner.jar" verify --min-sdk-version 28 --print-certs $O/b.apk 2>&1 | grep -E "SHA-256|ERROR|DOES NOT"
# Программы на Java не понимают русских имён, поэтому на место готовый файл переносит оболочка
mv $O/b.apk "$2"; ls -la "$2"
