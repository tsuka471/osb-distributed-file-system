package dfs.client;

/**
 * close の結果。通信などの失敗は {@link DfsException} で表す。
 */
public enum CloseResult {
    /** 変更がなかったので、サーバと通信せずに閉じた。 */
    UNCHANGED,
    /** 変更をサーバへ書き戻して閉じた。 */
    SAVED,
    /** 取得時の版が古いため保存できなかった。ハンドルと編集は保持する。 */
    VERSION_CONFLICT
}
