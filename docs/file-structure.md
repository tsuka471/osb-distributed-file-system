# リポジトリのファイル構成

Javaのソースは `src/main/java`、テストは `src/test/java` に置く。パッケージの起点は `dfs` とし、サーバとクライアントは同じプロジェクト内で別のJavaプロセスとして起動する構成を想定する。下のクラス名は実装時の候補。ディレクトリに置いた `package-info.java` は、そのパッケージの役割を示す。

~~~text
osb-distributed-file-system/
├── docs/                         設計書、API・プロトコル仕様、構成図
├── decisions/                    採用した仕様とその理由
└── src/
    ├── main/java/dfs/
    │   ├── app/                  実行例・デモ
    │   │   └── DfsDemo.java
    │   ├── client/               アプリが呼ぶDFS APIとローカル処理
    │   │   ├── DfsClient.java
    │   │   ├── RemoteFileHandle.java
    │   │   ├── FileCache.java
    │   │   ├── SocketClient.java
    │   │   └── collab/           Phase 3の共同編集クライアント
    │   │       └── CollaborationClient.java
    │   ├── protocol/             両端で共有する要求・応答と変換処理
    │   │   ├── MessageCodec.java
    │   │   ├── Request.java
    │   │   ├── Response.java
    │   │   ├── AccessMode.java
    │   │   └── collab/           共同編集用のメッセージ
    │   │       ├── EditOperation.java
    │   │       └── EditEvent.java
    │   └── server/               接続受付、要求処理と永続保存
    │       ├── DfsServer.java
    │       ├── RequestHandler.java
    │       ├── FileService.java
    │       ├── FileManager.java
    │       ├── VersionManager.java    Phase 2で追加
    │       └── collab/                Phase 3の編集セッション管理
    │           └── EditSession.java
    └── test/java/dfs/
        └── integration/          実際にSocketでつないだ確認
            ├── BasicDfsTest.java
            ├── ConcurrentWriteTest.java
            └── CollaborationTest.java
~~~

`app` は `client` の公開APIを利用する。クライアントとサーバは `protocol` を共有し、相手側の実装クラスを参照せずにSocketでやり取りする。Phase 3の通信や編集状態は各担当の `collab` に置き、共同編集の永続保存はサーバの `FileService` に委ねる。実行中のサーバ保存先は起動時に指定する。テストでは一時ディレクトリを保存先にし、確認用のファイルをテストごとに用意する。

| 段階 | Issue | 主な置き場所 |
| --- | --- | --- |
| Phase 1 | [#10 Socketの往復](https://github.com/tsuka471/osb-distributed-file-system/issues/10) | `client/SocketClient`、`protocol/MessageCodec`、`server/DfsServer` |
| Phase 1 | [#11 open](https://github.com/tsuka471/osb-distributed-file-system/issues/11)、[#12 read](https://github.com/tsuka471/osb-distributed-file-system/issues/12)、[#13 write](https://github.com/tsuka471/osb-distributed-file-system/issues/13)、[#14 close](https://github.com/tsuka471/osb-distributed-file-system/issues/14) | `client/DfsClient`、`client/RemoteFileHandle`、`client/FileCache`。取得・書き戻しの受信側は `server/RequestHandler`、`server/FileService`、`server/FileManager` |
| Phase 2 | [#15 並行接続](https://github.com/tsuka471/osb-distributed-file-system/issues/15)、[#16 古い版の拒否](https://github.com/tsuka471/osb-distributed-file-system/issues/16) | `server/DfsServer`、`server/FileService`、`server/VersionManager`。保存版を伝える変更は `protocol` と `client` |
| Phase 3 | [#17 参加](https://github.com/tsuka471/osb-distributed-file-system/issues/17)、[#18 編集順序](https://github.com/tsuka471/osb-distributed-file-system/issues/18)、[#19 配信](https://github.com/tsuka471/osb-distributed-file-system/issues/19)、[#20 再同期](https://github.com/tsuka471/osb-distributed-file-system/issues/20)、[#21 保存](https://github.com/tsuka471/osb-distributed-file-system/issues/21) | `client/collab`、`protocol/collab`、`server/collab`。#21は `server/FileService` と連携 |

各Phaseの動作確認は `src/test/java/dfs/integration` に置く。Phase 1の取得と書き戻し、Phase 2の2台からの保存競合、Phase 3の途中参加・再同期・片方の離脱後の継続を検証対象とする。
