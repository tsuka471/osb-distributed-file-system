# osb-distributed-file-system

## GitHub Issues の使い方

[新しい Issue を作成](https://github.com/tsuka471/osb-distributed-file-system/issues/new/choose)するときは、内容に合ったフォームを選んでください。フォームに対応する GitHub の Issue Type が設定されます。

| タイプ | 用途 | 検索条件 |
| --- | --- | --- |
| Bug | 動作の不具合。例：変更した内容が `close` 後にサーバへ反映されない | `is:issue type:Bug` |
| Feature | 新しい機能や動作の改善。例：アクセスモードを指定できるようにする | `is:issue type:Feature` |
| Task | テスト、設計資料の更新などの作業。例：同時書き込み時の挙動を検証する | `is:issue type:Task` |

Issue Type は Issue の主な種類を表す分類で、1 件につき 1 つ設定できます。ラベルは複数付けられるので、対象（クライアント・サーバなど）や優先度の補足に使えます。大きな Feature は、実装やテストの Task を Sub-issue として紐づけると進み具合を追いやすくなります。

[参考記事（Qiita）](https://qiita.com/mochi_2225/items/87ad61d48fb928229cbe)の公開時点では Organization 向けの機能でしたが、[2026年11月11日から個人アカウントのリポジトリでも利用できます](https://github.blog/changelog/2026-11-11-issue-types-and-fields-are-available-for-personal-accounts/)。フォームはアカウント側で既定の `Bug`、`Feature`、`Task` が有効であることを前提にしています。タイプ名を変更した場合はフォームの `type` も更新してください。

