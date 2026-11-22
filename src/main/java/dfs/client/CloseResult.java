package dfs.client;

/**
 * close が正常に終わったときの結果。通信などの失敗は {@link DfsException} で表す。
 *
 * <p>Phase 2（#16）で、版の競合（VERSION_CONFLICT）を追加する。</p>
 */
public enum CloseResult {
    /** 変更がなかったので、サーバと通信せずに閉じた。 */
    UNCHANGED,
    /** 変更をサーバへ書き戻して閉じた。 */
    SAVED
}
