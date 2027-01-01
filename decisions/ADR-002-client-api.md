# ADR-002 クライアントAPI（Phase 1）

- 状態：暫定（Phase 1 実装で採用。チームレビュー待ち。#3 の決定で変える場合は実装も合わせる）
- 関連：#3、#11、#12、#13、#14、[docs/api.md](../docs/api.md)

## シグネチャ

`dfs.client.DfsClient` のメソッドとして提供する。

~~~java
RemoteFileHandle open(String siteName, String path, AccessMode mode) throws DfsException;
int  read (RemoteFileHandle handle, byte[] buffer, int offset, int length) throws DfsException;
int  write(RemoteFileHandle handle, byte[] data,   int offset, int length) throws DfsException;
CloseResult close(RemoteFileHandle handle) throws DfsException;
~~~

## 決めたこと

| 項目 | 決定 |
| --- | --- |
| ハンドル | `RemoteFileHandle` オブジェクト。接続先、パス、モード、キャッシュ、現在位置、開閉状態を持つ |
| データ | `byte[]`（テキスト以外も扱える） |
| 現在位置 | ハンドルが持ち、`read` と `write` で**共有**する。処理したバイト数だけ進める |
| `offset` | 引数の配列の中の位置。ファイル上の位置ではない |
| サイト名 | `host` または `host:port`（IPv6 は `[addr]:port`）。ポートを省くと 9000 |
| パス | サーバの保存ルートからの相対。`..` は拒否。先頭の `/` や `//`、`.` は正規化する |
| 存在しないファイル | `open` はエラー（`FILE_NOT_FOUND`）。新規作成はしない |
| `read` の戻り値 | 読んだバイト数。ファイル末尾なら **-1**。`length` が 0 なら 0 |
| `write` | 現在位置から**上書き**。末尾を超えたらファイルを伸ばす。戻り値は書いたバイト数 |
| `close` | 変更なし → 通信せず `UNCHANGED`。変更あり → ファイル全体を送り、成功で `SAVED` |
| エラー | `DfsException`。`kind()` で種類（モード違反、無効なハンドル、接続失敗、結果不明など）、サーバ由来なら `resultCode()` |
| モード違反 | `ACCESS_MODE_VIOLATION` 例外。書き込み専用ハンドルの `read` と `cachedContents()` にも適用する |
| 閉じたハンドル | どの操作も `INVALID_HANDLE` 例外（二重 close を含む） |
| close の失敗 | 例外を送出し、ハンドルとキャッシュを残す。再試行時も取得時の保存版を使う |
| 送信後の応答断 | `OUTCOME_UNKNOWN`。保存済みの可能性があるため自動再送しない |
| スレッド | 1つのハンドルへの操作はハンドル単位で直列化する |
| 同じファイルの複数 open | 許可。ハンドルごとに別のキャッシュと位置を持つ |

## Phase 2 の書き戻し（#16）

- `RemoteFileHandle` は取得時の保存版を持つ。変更のある `close` はその版をサーバへ送る。
- 取得後に別の書き戻しが成功している場合や、サーバが再起動した場合は `close` が `VERSION_CONFLICT` を返す。ハンドルは開いたままで、読み取り可能なモードでは `cachedContents()` から手元の内容を取り出せる。
- `DfsClient.stash(handle, destination)` は未保存の編集をクライアント上の新規ファイルへ退避し、成功時にハンドルを閉じる。読み書きモードはキャッシュ全体、書き込み専用はオフセット0から順に書いたバイトだけを退避する。退避に失敗した場合はハンドルと編集内容を保持する。
- 保存をやり直すには、ファイルを開き直して最新版を取得し、退避した内容から必要な編集を適用する。CLIでは `stash <ローカルの保存先>` に続けて `open` を実行する。
