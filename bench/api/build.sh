#!/bin/bash
# Blast API 시험용 플러그인을 만든다: bash bench/api/build.sh <JDK 25 bin 폴더> <클래스 경로 인자 파일(-cp "...")> <출력 폴더>
# 경로는 저장소 루트를 기준으로 한다.
set -e
J=$1; CP=$2; OUT=$3; SRC=bench/api
for name in plugin second lifecycle; do
    mkdir -p "$OUT/$name"
    "$J/javac" -proc:none -nowarn -Xlint:none --release 25 -encoding UTF-8 "@$CP" -d "$OUT/$name" $(find $SRC/$name -name '*.java')
    (cd $SRC/$name && find . -type f ! -name '*.java' -print0 | tar --null -cf - -T -) | tar -xf - -C "$OUT/$name"
    "$J/jar" cf "$OUT/api-$name.jar" -C "$OUT/$name" .
done
