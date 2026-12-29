# OS-B 分散ファイルシステム

大学の授業「オペレーティングシステムB」のグループ課題で開発している、Javaの分散ファイルシステム（DFS）です。クライアントはTCP Socketでサーバーに接続し、別のコンピューターにあるファイルをJavaのAPIやデモ用CLIから読み書きできます。

## ファイル操作

| API | 動作 |
| --- | --- |
| `open` | 接続先・ファイルパス・アクセスモードを指定し、既存ファイル全体をクライアントのメモリに取得する |
| `read` | キャッシュの現在位置から読み、読み取ったバイト数だけ位置を進める |
| `write` | キャッシュの現在位置から上書きし、書いたバイト数だけ位置を進める。末尾を超えた分はファイルを伸ばす |
| `close` | 変更がある場合にサーバーへ書き戻す。変更がなければ手元のキャッシュを解放する |

`read` と `write` はクライアント内で完結します。アクセスモードは読み取り専用・書き込み専用・読み書きの3種類で、1ファイルの上限は16 MiBです。

サーバーは複数の接続を並行処理します。同じ版を開いた2台が編集した場合は、先に保存したクライアントの内容をサーバーに残します。後から保存した側には `VERSION_CONFLICT` を返し、その編集は手元のキャッシュに残します。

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
