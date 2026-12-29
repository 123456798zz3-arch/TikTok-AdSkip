#!/bin/bash
# Выравнивает и подписывает все части: pack.sh ОТКУДА КУДА. Запуск из корня исходников.
. ./env.sh; . ./sign.sh; set -e; mkdir -p "$2"; export OUT="$2"
one() { o="$OUT/$(basename "$1")"; "$BT/zipalign.exe" -f -P 16 4 "$1" "$o" && sign "$o"; }
export -f one
ls "$1"/*.apk | xargs -P 6 -I{} bash -c 'one "{}"'
echo "подписано: $(ls "$OUT"/*.apk | wc -l) из $(ls "$1"/*.apk | wc -l)"
