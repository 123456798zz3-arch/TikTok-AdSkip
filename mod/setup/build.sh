#!/bin/bash
# Установщик одним APK. Запуск из корня исходников, мод уже собран (mod/make.sh).
#   build.sh ИТОГ.apk                   для всех: на телефоне скачивает обычный TikTok и сам собирает из него мод. Кода TikTok внутри нет
#   build.sh ПАПКА-С-ЧАСТЯМИ ИТОГ.apk   для своих: готовые подписанные части внутри. Это код TikTok, выкладывать такой файл нельзя
#   PROBE=1 build.sh ИТОГ.apk           проба: ставит мод под другим именем, рядом с настоящим
. ./env.sh; . ./sign.sh; set -e -o pipefail; O=mod/setup/out; [ ! -e $O ] || rm -r $O; mkdir -p $O/cls $O/dex $O/pc
TARGET=com.zhiliaoapp.musically NAME="TikTok AdSkip" OWN=app.adskip.setup
[ -z "$PROBE" ] || { TARGET=$TARGET.probe NAME="AdSkip проба" OWN=$OWN.probe; }
sed "s/com\.zhiliaoapp\.musically/$TARGET/" mod/setup/AndroidManifest.xml > $O/AndroidManifest.xml
# По относительному пути папку целиком эта программа на Windows молча пропускает, поэтому даём файлы поштучно и с обратной чертой
"$BT/aapt2.exe" compile $(find mod/setup/res -type f | tr / '\\') -o $O/res.zip
"$BT/aapt2.exe" link -o $O/a.apk -I "$AJ" --manifest $O/AndroidManifest.xml --rename-manifest-package $OWN $O/res.zip
"$J/javac" -encoding UTF-8 --release 11 -cp "$AJ" -d $O/cls mod/setup/java/app/adskip/setup/*.java 2>&1 | quiet
"$J/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 28 --lib "$AJ" --output $O/dex $(find $O/cls -name '*.class') 2>&1 | quiet
if [ -n "$2" ]; then PARTS=$1; shift; else
  # TikTok целиком должен быть подписан тем же, кто подписал его части
  export ADSKIP_WHOLE="$(cygpath -aw "$WHOLE")" ADSKIP_APKS="$(cygpath -aw "$ORIG")"
  "$J/javac" -encoding UTF-8 -cp "$BT/lib/apksigner.jar" -d $O/pc mod/setup/java/app/adskip/setup/{Zip,Delta,Seal,Recipe,Make}.java mod/setup/pc/app/adskip/setup/*.java 2>&1 | quiet
  "$J/java" -Dstdout.encoding=UTF-8 -Xmx2g -cp "$O/pc;$BT/lib/apksigner.jar" app.adskip.setup.Official 2>&1 | quiet
  "$PY" - $O $TARGET "$NAME" <<'P'
import os,sys,zipfile; sys.path.insert(0,'mod'); import rename
out,target,name=sys.argv[1:]
with zipfile.ZipFile(os.environ['ADSKIP_WHOLE']) as z:
    data,_=rename.manifest(z.read('AndroidManifest.xml'),target,name); open(out+'/AndroidManifest.new','wb').write(data)
    # TikTok ищет ресурсы по имени приложения. У пробы оно другое, значит, и в таблице ресурсов должно стоять оно
    if target!=rename.OLD:
        rename.NEW=target; data,n=rename.table(z.read('resources.arsc')); assert n==1,n; open(out+'/resources.new','wb').write(data)
P
  set -a; . "$KEYS/.env"; set +a
  "$J/java" -Dstdout.encoding=UTF-8 -Xmx3g -cp $O/pc app.adskip.setup.Goods $TARGET $O
fi
"$PY" - "$PARTS" $O <<'P'
import sys,zipfile,pathlib
out=pathlib.Path(sys.argv[2]); parts=sorted(pathlib.Path(sys.argv[1]).glob('*.apk')) if sys.argv[1] else []
assert parts or not sys.argv[1],'нет частей'
with zipfile.ZipFile(out/'a.apk','a') as z:
    z.write(out/'dex/classes.dex','classes.dex',zipfile.ZIP_DEFLATED)
    z.write('THIRD-PARTY.txt','assets/THIRD-PARTY.txt',zipfile.ZIP_DEFLATED)
    if parts:
        libs=sum(i.file_size for p in parts for i in zipfile.ZipFile(p).infolist() if i.filename.startswith('lib/'))
        z.writestr('assets/parts.txt',f'libs {libs}\n'+''.join(f'{p.name} {p.stat().st_size}\n' for p in parts),zipfile.ZIP_DEFLATED)
        for p in parts: z.write(p,'assets/parts/'+p.name,zipfile.ZIP_DEFLATED,6)
        print('частей',len(parts))
    else:
        z.write(out/'recipe.txt','assets/recipe.txt',zipfile.ZIP_DEFLATED)
        z.write(out/'mod.zip','assets/mod.zip',zipfile.ZIP_STORED)
P
"$BT/zipalign.exe" -f -P 16 4 $O/a.apk $O/b.apk; sign $O/b.apk
"$J/java" -jar "$BT/lib/apksigner.jar" verify --min-sdk-version 28 --print-certs $O/b.apk 2>&1 | grep -E "SHA-256|ERROR|DOES NOT"
# Программы на Java не понимают русских имён, поэтому на место готовый файл переносит оболочка
mv $O/b.apk "$1"; ls -la "$1"
