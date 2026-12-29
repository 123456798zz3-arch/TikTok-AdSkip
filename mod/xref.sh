#!/bin/bash
# xref.sh ПОДСТРОКА…: где в коде TikTok встречается метод, поле, класс или строка. Запуск из корня исходников.
. ./env.sh; export ADSKIP_APKS="$(cygpath -w "$PWD/$ORIG")"; mkdir -p mod/out
"$J/javac" -encoding UTF-8 -cp "mod/tools/*" -d mod/out mod/java/Xref.java 2>&1 | quiet
"$J/java" -Dstdout.encoding=UTF-8 -Xmx5g -cp "mod/out;mod/tools/*" Xref "$@" 2>&1 | quiet
