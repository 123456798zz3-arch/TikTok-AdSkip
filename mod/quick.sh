#!/bin/bash
# Быстрая проверочная сборка: quick.sh [ПАПКА_КОДА]. Меняет только наш код в уже собранном моде и ставит одну часть поверх. Для раздачи не годится, для раздачи put.sh.
. ./env.sh; . ./sign.sh; set -e -o pipefail; W=mod/quick; mkdir -p $W/cls $W/jar; [ ! -e $W/cls/app ] || rm -r $W/cls/app
"$J/javac" -encoding UTF-8 --release 11 -cp "$AJ" -d mod/cls/stub3 $(find mod/stub -name '*.java' -not -path 'mod/stub/android/*') 2>&1 | quiet
"$J/javac" -encoding UTF-8 --release 11 -cp "mod/cls/stub3;$AJ;$OJ" -d $W/cls $(find "${SRC:-mod/src}" "${1:-mod/neo/app}" -name '*.java') 2>&1 | quiet
[ -e $W/cls/app/adskip/Skip.class ]
"$J/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$AJ" --classpath mod/cls/stub3 --output $W/jar "$OJ" $(find $W/cls -name '*.class') 2>&1 | quiet
[ -e $W/base.apk ] || cp mod/same/base.apk $W/base.apk
"$PY" - $W/base.apk $W/jar/classes.dex $W/next.apk <<'P'
import sys,zipfile,shutil
a,d,o=sys.argv[1:]; shutil.copyfile(a,o)
with zipfile.ZipFile(o,'a') as z:
    i=z.NameToInfo.pop('classes18.dex'); z.filelist.remove(i); z.write(d,'classes18.dex',zipfile.ZIP_STORED if i.compress_type==0 else zipfile.ZIP_DEFLATED)
P
"$BT/zipalign.exe" -f -P 16 4 $W/next.apk $W/signed.apk; sign $W/signed.apk
export MSYS_NO_PATHCONV=1; "$ADB" install-multiple -r -p com.zhiliaoapp.musically $W/signed.apk 2>&1 | tail -1
"$ADB" logcat -c; "$ADB" shell "am start -W -n com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity" | grep Status
