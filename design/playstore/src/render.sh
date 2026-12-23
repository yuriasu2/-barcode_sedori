#!/bin/sh
# ストア用の画像を書き出す(Google Chrome と ffmpeg を使う)。使い方: sh design/playstore/src/render.sh [feature|1〜5 …]
# 引数なしで全部。出力は design/playstore/*.png(24ビット、透過なし)。
set -eu
SRC=$(cd "$(dirname "$0")" && pwd); OUT=$(dirname "$SRC"); TMP=$(mktemp -d)
CHROME="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
trap 'rm -rf "$TMP"' EXIT
shot() { # 名前 HTML 幅 高さ
  "$CHROME" --headless=new --disable-gpu --hide-scrollbars --allow-file-access-from-files --user-data-dir="$TMP/p-$1" \
    --force-device-scale-factor=1 --window-size="$3,$4" --virtual-time-budget=3000 --screenshot="$TMP/$1.png" "file://$SRC/$2" >/dev/null 2>&1 &
  pid=$!; i=0
  while [ ! -s "$TMP/$1.png" ] && [ $i -lt 40 ]; do sleep 0.5; i=$((i+1)); done
  sleep 1; kill "$pid" 2>/dev/null || true
  ffmpeg -v error -y -i "$TMP/$1.png" -vf "crop=$3:$4:0:0" -pix_fmt rgb24 "$OUT/$1.png" && echo "$1.png"
}
[ $# -gt 0 ] || set -- feature 1 2 3 4 5
for t in "$@"; do case $t in
  feature) shot feature-graphic feature.html 1024 500;;
  1) shot phone-1-offers 'phone.html?n=1' 1080 1920;;
  2) shot phone-2-graph 'phone.html?n=2' 1080 1920;;
  3) shot phone-3-form 'phone.html?n=3' 1080 1920;;
  4) shot phone-4-alert 'phone.html?n=4' 1080 1920;;
  5) shot phone-5-listing 'phone.html?n=5' 1080 1920;;
esac; done
