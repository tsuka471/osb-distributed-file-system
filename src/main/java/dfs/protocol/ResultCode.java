package dfs.protocol;

/**
 * サーバ応答の結果コード。docs/protocol.md の候補のうち Phase 1 で使うもの。
 *
 * <p>通信上の値は {@link #code()} で明示する。Phase 2 では VERSION_CONFLICT などを追加する。</p>
 */
public enum ResultCode {
    SUCCESS(0),
    FILE_NOT_FOUND(1),
    INVALID_PATH(2),
    INVALID_MODE(3),
    INVALID_REQUEST(4),
    FILE_TOO_LARGE(5),
    SERVER_ERROR(6),
    UNSUPPORTED_VERSION(7);

    private final int code;

    ResultCode(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    /** 通信で受け取った値から結果コードを求める。未知の値なら null。 */
    public static ResultCode fromCode(int code) {
        for (ResultCode r : values()) {
            if (r.code == code) {
                return r;
            }
        }
        return null;
    }
}
