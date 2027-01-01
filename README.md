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

## ローカルで試す

JDK 17以上が必要です。リポジトリのルートでビルドし、サーバーを起動します。デモ用のファイルは `out/readme-demo/storage` に作ります。

**macOS・Linux**

```sh
./scripts/build.sh
mkdir -p out/readme-demo/storage
printf '%s' 'Hello' > out/readme-demo/storage/memo.txt
java -cp out/main dfs.server.DfsServer out/readme-demo/storage 9000
```

**Windows PowerShell**

```powershell
$mainSources = @(Get-ChildItem src/main/java -Recurse -Filter *.java -File |
    ForEach-Object { $_.FullName })
javac --release 17 -encoding UTF-8 -d out/main @mainSources
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
New-Item -ItemType Directory -Path out/readme-demo/storage -Force | Out-Null
Set-Content out/readme-demo/storage/memo.txt -Value Hello -Encoding ascii -NoNewline
java -cp out/main dfs.server.DfsServer out/readme-demo/storage 9000
```

サーバーを起動したまま、別のターミナルでリポジトリのルートからデモを起動します。

```sh
java -cp out/main dfs.app.DfsDemo
```

デモの入力欄に次のコマンドを1行ずつ入力します。

```text
open localhost:9000 memo.txt rw
read
write , World
close
open localhost:9000 memo.txt r
read
close
quit
```

最初の `read` で `Hello` を読み、ファイルの現在位置が末尾へ進みます。`write` で `, World` を追記し、`close` で保存します。開き直した後の `read` で `Hello, World` が表示されます。サーバーは `Ctrl+C` で停止します。

### 保存が競合したとき

`close` で保存版の競合が表示されたら、`stash` で手元の編集を新規ローカルファイルに退避してから開き直します。

```text
stash my-edits.txt
open localhost:9000 memo.txt rw
read
```

退避ファイルと最新版を見比べ、残したい編集を適用します。読み書きモードではキャッシュ全体、書き込み専用モードでは自分が書いたバイトだけが退避ファイルに入ります。指定先が既にある場合は、別のファイル名を指定してください。退避に失敗しても編集は手元に残ります。

### 結合テスト

macOS・Linuxでは、ルートで `./scripts/test.sh` を実行します。Windows PowerShellでは、上の手順でビルドした後、次を実行します。

```powershell
$testSources = @(Get-ChildItem src/test/java -Recurse -Filter *.java -File |
    ForEach-Object { $_.FullName })
javac --release 17 -encoding UTF-8 -cp out/main -d out/test @testSources
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
java -cp 'out/main;out/test' dfs.integration.BasicDfsTest
```

テストは一時ディレクトリと空きポートを使ってサーバーを起動し、TCP越しに基本操作、並行接続、保存の競合を確認します。

## 構成と設計資料

```mermaid
flowchart LR
    App["デモCLI"] --> Client["DfsClient"]
    Client <-->|"read / write"| Cache["クライアント側のメモリキャッシュ"]
    Client <-->|"TCP Socket · OPEN / CLOSE"| Server["DFSサーバー"]
    Server <-->|"取得・保存"| Storage["サーバーの保存ディレクトリ"]
```

| 場所 | 役割 |
| --- | --- |
| [`dfs.app`](src/main/java/dfs/app/) | CLIからクライアントAPIを呼び出す |
| [`dfs.client`](src/main/java/dfs/client/) | 公開API、ファイルハンドル、ローカルキャッシュ、サーバーへの接続 |
| [`dfs.protocol`](src/main/java/dfs/protocol/) | クライアントとサーバーで共有する要求・応答の形式 |
| [`dfs.server`](src/main/java/dfs/server/) | 接続受付、要求処理、保存版の比較、ファイルの取得・保存 |

全体の流れは [アーキテクチャ設計](docs/architecture-design.md)、課題で求められる機能は [課題要件](docs/requirements.md) に記載しています。現行実装の詳細は [キャッシュ方式](decisions/ADR-001-cache-storage.md)、[クライアントAPI](decisions/ADR-002-client-api.md)、[通信プロトコル](decisions/ADR-003-protocol.md) を参照してください。

## 開発状況

- **Phase 1 実装済み** — `open/read/write/close`、メモリキャッシュ、TCP通信、デモCLI。
- **Phase 2 実装済み** — 複数クライアントの並行処理と、保存版を使った書き戻し競合の検出。クライアントとサーバーはどちらもプロトコルv2を使用します。
- **Phase 3 設計段階** — 同じテキストファイルを開いているクライアント間で、編集をリアルタイムに共有する共同編集機能。
