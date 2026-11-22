#!/bin/sh
# 本体をビルドし、src/test/java の結合テストを実行する。
set -eu
cd "$(dirname "$0")/.."
./scripts/build.sh
rm -rf out/test
mkdir -p out/test
find src/test/java -name '*.java' > out/test-sources.txt
javac --release 17 -encoding UTF-8 -cp out/main -d out/test @out/test-sources.txt
rm out/test-sources.txt
java -cp out/main:out/test -Djava.util.logging.config.file=/dev/null dfs.integration.BasicDfsTest
