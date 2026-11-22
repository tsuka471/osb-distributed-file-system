# osb-distributed-file-system


## 動かし方（Phase 1）

Java 17 以上が必要。ビルドツールは未決定のため、`javac` を呼ぶスクリプトを置いている。

```sh
./scripts/build.sh                                 # out/main にコンパイル
./scripts/test.sh                                  # 結合テスト（src/test/java）を実行
```

サーバを起動し、別のターミナルでデモを動かす。

```sh
mkdir -p storage && echo Hello > storage/memo.txt
java -cp out/main dfs.server.DfsServer storage 9000
```

```sh
java -cp out/main dfs.app.DfsDemo
> open localhost:9000 memo.txt rw
> read
> write , World
> close
```

採用した仕様は [decisions/](decisions/) を参照（API: ADR-002、プロトコル: ADR-003、キャッシュ: ADR-001）。
