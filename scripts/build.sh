#!/bin/sh
# src/main/java をコンパイルして out/main に置く。
set -eu
cd "$(dirname "$0")/.."
rm -rf out/main
mkdir -p out/main
find src/main/java -name '*.java' > out/main-sources.txt
javac --release 17 -encoding UTF-8 -d out/main @out/main-sources.txt
rm out/main-sources.txt
echo "built: out/main"
