#!/bin/bash
# show.sh КЛАСС…: код классов TikTok вида LX/0BeC; в mod/smali. Ищет во всех частях оригинала. Запуск из корня исходников.
. ./env.sh; export ADSKIP_APKS="$(cygpath -w "$PWD/$ORIG")"; mkdir -p mod/out mod/smali
"$J/javac" -encoding UTF-8 -cp "mod/tools/*" -d mod/out mod/java/Show.java 2>&1 | quiet
"$J/java" -Dstdout.encoding=UTF-8 -Xmx3g -cp "mod/out;mod/tools/*" Show mod/smali "$@" 2>&1 | quiet
