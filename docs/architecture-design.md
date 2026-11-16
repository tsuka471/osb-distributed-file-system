# OS-B 分散ファイルシステム アーキテクチャ設計

設計レビュー用。Phase 1〜3で示すクラス名、APIシグネチャ、通信方式、競合制御は実装に向けた候補とする。

## 1. 目的と適用範囲

Java Socketを使い、アプリケーションが別の計算機上のファイルを操作できるようにする。Phase 1では単一クライアントでファイルの取得と書き戻しを実現する。Phase 2で複数クライアントの競合を扱い、Phase 3で同じテキストを開くクライアント間に編集操作を配信する。

課題の固定条件は [requirements.md](requirements.md) を参照する。クライアントAPIとサーバはJavaのユーザー空間で動作する。NFSにおけるVFSの共通窓口やリモートアクセスの考え方は [既存のシステム概要](architecture.md) に整理されている。実装ではサイト名から接続先を解決し、サーバの保存にはJavaの `Files` APIと既存OSのファイルシステムを使う。

## 2. 全体構成

[ブラウザで開くアーキテクチャ図](architecture.html)

![Phase 1〜2の基本DFS。クライアントがローカルキャッシュで読み書きし、TCPでサーバから取得・書き戻しを行う構成](diagrams/dfs-basic.png)

~~~mermaid
flowchart LR
    subgraph C["クライアント JVM （Phase 2で複数台）"]
        APP["利用アプリ／共同編集エディタ"]
        CLIENT["DfsClient"]
        CACHE["RemoteFileHandle ･ FileCache"]
        SOCKET["SocketClient"]
        EDITOR["CollaborationClient（Phase 3）"]
        APP --> CLIENT
        CLIENT --> CACHE
        CLIENT --> SOCKET
        APP -.-> EDITOR
        EDITOR -.-> CACHE
        EDITOR -.-> SOCKET
    end

    subgraph S["サーバ JVM"]
        LISTEN["DfsServer"]
        HANDLER["RequestHandler"]
        SERVICE["FileService"]
        STORE["FileManager"]
        VERSION["VersionManager（Phase 2）"]
        SESSION["EditSession（Phase 3）"]
        LISTEN --> HANDLER
        HANDLER --> SERVICE
        SERVICE --> STORE
        SERVICE -.-> VERSION
        HANDLER -.-> SESSION
        SESSION -.-> SERVICE
    end
    SOCKET <-->|"TCP Socket"| LISTEN
    STORE --> OS["既存OSのファイルシステム"]
~~~

実線はPhase 1で必要な経路。点線は後から追加する経路。サーバ側のファイル処理、バージョン管理、共同編集セッションは、用途に応じて `FileService` を通じて連携する。

## 3. 責務とJavaクラス構成案

クラスの配置先と実装Issueの対応は [ファイル構成](file-structure.md) を参照。

| パッケージ | クラス・型の候補 | 主な責務 |
| --- | --- | --- |
| `app` | `DfsDemo`、将来の簡易エディタ | DFS APIを呼び出し、取得内容や書き戻し結果を表示する |
| `client` | `DfsClient` | 公開API、サイト名からの接続先解決、モード・ハンドルの検証、通信とキャッシュの取りまとめ |
| `client` | `RemoteFileHandle`、`FileCache` | 接続先やパス、モード、現在位置、状態、取得時の版をハンドルに保持。キャッシュはファイル内容の読み書きを担当 |
| `client` | `SocketClient` | Socketの接続・切断、要求送信と応答受信。Phase 3では継続接続上の送受信も扱う |
| `protocol` | `MessageCodec`、要求／応答の型、`AccessMode` | クライアントとサーバで共通のメッセージ変換と型定義 |
| `server` | `DfsServer`、`RequestHandler` | 接続受付と処理の割り当て。受け取った要求を解釈してファイル処理を呼び出し、結果を返す |
| `server` | `FileService`、`FileManager` | `FileService` はファイル処理と排他の境界を担当。`FileManager` は保存ルート内のパス解決、読込、一時ファイルへの書込と置換を担当 |
| `server` | `VersionManager`（Phase 2） | ファイルごとの保存版を管理。比較、保存、版更新の順は `FileService` が制御する |
| `client.collab`／`server.collab` | `CollaborationClient`、`EditSession`（Phase 3） | クライアントは送信待ち操作と確定済みキャッシュを管理。サーバはファイルごとの本文、操作順、参加者、保存済み位置を管理する |

Phase 1では `FileService` にファイル操作を集約する。Phase 2は同じ箇所にファイル単位の整合性制御を追加する。Phase 3の編集順序は `EditSession` が所有し、保存が必要なときに `FileService` を呼ぶ。これにより、基本DFSのファイル操作の中に共同編集の状態管理が入り込むのを避けられる。

サーバが永続保存の結果を決め、クライアントは編集中の状態とローカル操作の結果を持つ。サーバには保存ルートからの相対パスを渡し、同じファイルを同じキーに解決する。保存領域内に収まることはサーバで検証する。Phase 1〜2は授業用の信頼された環境を前提とし、サーバ側のファイル権限や認証の範囲は別途決める。

## 4. 公開API案

既存の [api.md](api.md) のシグネチャ候補に合わせる。以下は `DfsClient` の公開メソッド案。

~~~java
RemoteFileHandle open(String siteName, String path, AccessMode mode)
        throws DfsException;

int read(RemoteFileHandle handle, byte[] buffer, int offset, int length)
        throws DfsException;

int write(RemoteFileHandle handle, byte[] data, int offset, int length)
        throws DfsException;

CloseResult close(RemoteFileHandle handle) throws DfsException;
~~~

- `open` は既存ファイルを取得し、ファイルごとにハンドルを返す。存在しない場合はエラーとする案。`READ_ONLY`、`WRITE_ONLY`、`READ_WRITE` のいずれでも課題条件に従って内部に内容をキャッシュし、モードに従って公開APIからの読み書きを制限する。
- `read`／`write` の `offset` は受け渡すバイト配列内の位置。ファイル上の位置はハンドルが持ち、操作したバイト数だけ進める。`read` はEOFで `-1` を返す案。`write` は現在位置から上書きし、末尾ではファイルを伸ばす案。追記専用モードや `seek` は拡張候補とする。
- `close` は未変更と保存済みを成功として区別する。既知の競合は `CloseResult`、通信などの失敗は `DfsException` で表す案。正常に閉じたハンドルへの操作はエラーとする。
- Phase 3では共同編集用のAPIを追加する。`joinEdit`、`submitEdit`、更新通知、`closeEdit` が候補。`closeEdit` は課題の書き戻しと同じ保存経路につながる。編集位置の単位は公開ファイルAPIのバイト位置と区別し、文字コードとあわせて決める。

## 5. キャッシュと基本動作

Phase 1では、ファイルサイズに上限を設け、ハンドルごとにファイル全体をメモリへ取得する案を優先する。大きなファイルを扱う場合は一時ファイルを候補にする。取得が完了してからハンドルを利用可能にし、`write` が内容を変更したら `dirty` を立てる。`close` の成功後にキャッシュを解放する。競合や通信失敗時は編集内容を保持して呼び出し側に返す。

~~~mermaid
sequenceDiagram
    participant App as アプリケーション
    participant Client as DfsClient
    participant Cache as FileCache
    participant Server as DfsServer
    participant Disk as OSファイルシステム

    App->>Client: open(siteName, path, mode)
    Client->>Server: OPEN（パス、モード）
    Server->>Disk: 内容を読み込む
    Disk-->>Server: ファイルの内容
    Server-->>Client: 成功、内容（Phase 2では保存版も返す）
    Client->>Cache: 内容を保持
    Client-->>App: RemoteFileHandle

    App->>Client: read(handle, …)
    Client->>Cache: ローカルから読む
    Cache-->>Client: データ
    Client-->>App: 読み取ったバイト数

    opt 編集あり
        App->>Client: write(handle, …)
        Client->>Cache: ローカルに書く、dirtyを立てる
        Client-->>App: 書き込んだバイト数
    end

    App->>Client: close(handle)
    alt dirty
        Client->>Server: CLOSE（変更後の内容、Phase 2では取得時の版）
        alt 保存成功
            Server->>Disk: 一時ファイルから置換
            Server-->>Client: SUCCESS
            Client->>Cache: 解放
            Client-->>App: 保存済み
        else 競合または保存失敗
            Server-->>Client: 失敗結果
            Client-->>App: 編集を保持して失敗を通知
        end
    else 未変更
        Client->>Cache: 解放
        Client-->>App: 更新なし
    end
~~~

Phase 1〜2では `open` 時点の内容をローカルで使い続ける。別のクライアントの変更は、自分が次に `open` したときに読む。書き戻し後に応答が途切れると、保存の成否は確定できない。キャッシュを保持して結果不明を通知し、自動再送は保留する。Phase 2の版比較で古い更新を拒否できても、応答を受け取れなかった要求自身の成功判定には別途要求IDや結果の照会が必要になる。

## 6. Socket通信

[protocol.md](protocol.md) の最小構成案を前提に、初期候補をTCPの1要求1接続とする。`OPEN` で取得し、変更がある場合だけ `CLOSE` で書き戻す。`read` と `write` はローカルで完結する。`SocketClient` と `RequestHandler` は共通の `MessageCodec` を使う。

- `OPEN` はパスとモードを送り、結果・ファイル長・内容を受け取る。Phase 2では保存版を添える。
- 変更済みの `CLOSE` はパス・長さ・変更後のファイル全体を送り、保存結果を待つ。Phase 2では取得時の版を添える。
- TCPはバイトストリームなので、ファイル長と受信上限を定め、その長さまで読み取る。暫定候補は `DataInputStream`／`DataOutputStream` による長さ付き形式とする。フィールドの並び、ポート、文字コード、結果コードの符号化、タイムアウトの値はプロトコル設計で詰める。[RFC 9293 §3.7](https://www.rfc-editor.org/rfc/rfc9293.html#section-3.7)
- Phase 3は共同編集専用の継続接続を候補にする。要求への応答とサーバからの配信を区別し、各接続の送信は単一の書き込み経路へ集約する。長時間つながる編集接続と短いDFS要求で処理枠を分け、編集待機で通常の `OPEN`／`CLOSE` が止まらないようにする。

## 7. 複数クライアントと競合制御

Phase 2では、接続受付と処理を分ける。Thread-per-connectionを候補にし、受付済みの短い接続を上限付きのワーカープールへ割り当てる。プールが満杯になった場合の待ち行列上限と応答は実装前に決める。`open` と `close` は別接続になり得るため、ファイルの状態を担当スレッドに紐づけず、サーバのファイル単位で管理する。

| 場面 | 方式案 |
| --- | --- |
| `OPEN` | 同じファイルの更新と排他し、内容と保存版の対応が取れたスナップショットを返す |
| `CLOSE` | クライアントの内容を完全に受信した後、同じファイルの排他区間内で取得版を比較し、一致したときだけ置換して保存版を進める |
| 競合 | A・Bが同じ版から編集し、Aが先に保存したら、Bの古い版は `VERSION_CONFLICT`。Bのローカル編集は保持する |
| 保存失敗 | 受信途中のデータで保存済みファイルを置き換えない。一時ファイルは同じ保存先のファイルシステムに作り、置換成功後に保存版を進める。利用する環境で安全な置換ができるか検証する |
| 再起動 | MVPではサーバ起動ごとに異なるIDとファイルごとの番号の組を版として扱う案。旧起動で取得したハンドルは再取得を求める。永続化した版が必要なら保存方式を別途検討する |

## 8. リアルタイム共同編集への拡張

![Phase 3の共同編集。左下のクライアントAと右上のクライアントBが、右下のサーバに個別のTCP接続でつながる構成](diagrams/dfs-collaboration.png)

### 8.1 サーバが順序を決める

対象は小規模なテキストファイルから始める。同じファイルへの参加者は、サーバが持つ確定本文と編集リビジョンを受け取る。編集操作にはセッションID、再送時にも同じ操作ID、操作位置の基準となるリビジョンを付ける。サーバはファイルごとに直列処理し、受理した操作へ次のリビジョンを付け、送信元を含む参加者へ配信する。同じ操作IDの再送には元の結果を返す。参加者は確定済みのキャッシュを順に更新し、重複を無視する。欠番や再接続時にはスナップショットを取り直し、結果不明の操作があれば確認する。

### 8.2 同じ位置の編集と通信遅延

例えば本文が「AB」のとき、Aさんが先頭に「X」を挿入し、Bさんが元の2文字目「B」を削除する。Aさんの操作で本文は「XAB」になるため、Bさんの削除を元の位置にそのまま適用すると「A」を消してしまう。サーバの順序付けに加え、操作がどの本文を前提にしていたかを検証する。

最小案では、基準リビジョンが最新の場合だけ受理する。同じ基準・同じ位置の編集が同時に来た場合は、先にサーバが受理した操作を配信し、後の操作は古い基準として拒否する。拒否された編集はクライアントに保持し、最新版に対して利用者が位置と内容を確認してから再送する。最初のエディタは同時に送信中の操作を各クライアント1件に制限し、確定後の表示から作ると、未確定操作を画面上で再配置する処理を省ける。

この案では確定した操作の内容は収束するが、古い版に対する編集は自動統合されない。自動統合まで進める場合は、確定操作で未確定操作の位置を変換するOTや、安定した要素識別子を使うテキスト向けCRDTを比較する。同位置挿入の順序、重複・交差する削除、文字位置の単位、再接続時の未確定編集の扱いを検証してから方式を決める。[Jupiter方式の仕様と実装に関する研究](https://arxiv.org/abs/1708.04754)

### 8.3 確定済み編集とclose時の保存

`editRevision` はサーバが受理済みの編集位置、`persistedRevision` はディスクに反映した編集位置。Phase 2のファイル保存版は、永続ファイルの置換結果を表す。サーバは新たに参加するクライアントへセッションの最新確定本文を返す。

1. `closeEdit` に入ったクライアントは新規入力を止め、送信中の操作の受理・拒否を確認する。結果不明や再編集が必要な操作が残る場合はキャッシュを保持し、閉じる処理を保留する。
2. 書き戻しが必要な場合は、同期済みのキャッシュ・編集リビジョンを送る。サーバはその版の確定内容と一致することを確認する。照合には保持した版のハッシュを使う案。照合できない場合は再同期を要求する。
3. ファイル単位の処理順に `CLOSE_EDIT` を入れ、その時点のサーバ確定本文を保存する。送信した版より先に他の編集が処理されていた場合、その編集も含めた本文を保存する。保存に成功した版を `persistedRevision` として記録し、ACKを返す。
4. 成功後はそのクライアントだけ離脱する。他の参加者は同じセッションで編集を継続する。保存の後から確定した編集は次回の書き戻し対象となる。編集中のファイルへの通常DFSの書き戻しは拒否し、通常モードの古いキャッシュによる上書きを防ぐ。セッションの開始・終了判定と通常DFSの書き戻しは、同じファイル単位の処理順で調整する。

編集操作のACKはサーバが操作を受理したことを表す。保存ACKはディスク反映を表す。最後の参加者が切断した場合も、サーバは未保存の確定本文を保持する案とし、再接続や保存処理に備える。保持期限と切断時の自動保存は別途決める。初期案ではディスク反映前の編集はサーバ障害で失われ得る。復旧要件を上げる場合は、編集ログまたは定期チェックポイントを追加する。

## 9. 実装計画と確認項目

| 段階 | 実装する範囲 | 完了時に確認すること |
| --- | --- | --- |
| Phase 1 基本DFS | 1クライアント、Socket接続、`OPEN` とキャッシュ、`read`／`write`、`close` で保存 | localhostでファイルを取得できる。ローカル変更は閉じるまでサーバファイルに反映されず、変更済みの `close` の後に内容が一致する。3種のモード制約を確認する |
| Phase 2 複数クライアント | 接続単位の処理、処理数の上限、保存版、同一ファイルの排他 | 同じ版を取得した2クライアントのうち、先の書き戻しだけ成功する。失敗側の編集が残る。別ファイルの処理は並行できる |
| Phase 3 共同編集 | テキストの編集セッション、基準版検証、確定操作の配信、同期後の書き戻し | 2クライアントの確定本文が一致する。同じ位置の編集と遅延を検証する。一方の `closeEdit` 後も他方が作業を続けられ、先に確定していた変更が保存時に消えない |

- **中間発表（2026年11月23日頃）**：構成図、各コンポーネントの責務、Javaクラス構成、API案、プロトコルの初期設計を示す。接続テストを行い、可能なら `open`／`read` の取得デモを用意する。Phase 2〜3は候補と検証項目を発表する。
- **最終発表（2027年1月25日）**：基本DFSの動作と競合制御を確認したうえで、テキストの共同編集と書き戻しをデモする。自動統合方式の採用は、基準版検証方式を動かしてから判断する。
