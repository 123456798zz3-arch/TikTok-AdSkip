#!/bin/bash
# tap.sh "input …" [сек] [имя]: нажать, только если впереди TikTok, подождать и снять экран в mod/neo/имя.png
. ./env.sh; export MSYS_NO_PATHCONV=1; n="${3:-s3}"
if [ -n "$1" ]; then case "$("$ADB" shell "dumpsys window 2>/dev/null | grep -m1 mCurrentFocus")" in *musically/*) "$ADB" shell "$1";; *) echo "впереди не TikTok, не нажимаю"; exit 1;; esac; fi
sleep "${2:-1}"; "$ADB" exec-out screencap -p > mod/neo/$n.png; ls -la mod/neo/$n.png | awk '{print $5,$9}'
