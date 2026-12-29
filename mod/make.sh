#!/bin/bash
# Собрать всё: make.sh папка-для-подписанного. Запуск из корня исходников.
. ./env.sh; set -e
bash mod/code.sh; if grep -h "СБОЙ\|Exception" mod/log/*.out; then echo "код TikTok не поправлен"; exit 1; fi
[ ! -e mod/same ] || rm -r mod/same; [ ! -e "$1" ] || rm -r "$1"; rm -f mod/quick/base.apk
"$PY" mod/rename.py "$ORIG" mod/same com.zhiliaoapp.musically "TikTok AdSkip" mod/new | tail -1
bash mod/pack.sh mod/same "$1" | tail -1
# Все части подписаны, и одним ключом. Если в env.local.sh записан CERT, то именно этим: с другой подписью поверх мода не встанет
MARKS="$(ls "$1"/*.apk | xargs -P 6 -I{} "$J/java" -jar "$BT/lib/apksigner.jar" verify --print-certs --min-sdk-version 28 {} 2>/dev/null | grep -o "certificate SHA-256 digest: $CERT.*" || true)"
[ "$(echo "$MARKS" | wc -l)" = "$(ls "$ORIG"/*.apk | wc -l)" ] && [ "$(echo "$MARKS" | sort -u | wc -l)" = 1 ] || { echo "подпись не сошлась"; exit 1; }
