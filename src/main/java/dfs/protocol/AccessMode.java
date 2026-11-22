package dfs.protocol;

/**
 * open で指定するアクセスモード。
 *
 * <p>通信上の値は {@link #code()} で明示し、列挙の定義順を変えても変わらないようにする。</p>
 */
public enum AccessMode {
    READ_ONLY(1, true, false),
    WRITE_ONLY(2, false, true),
    READ_WRITE(3, true, true);

    private final int code;
    private final boolean readable;
    private final boolean writable;

    AccessMode(int code, boolean readable, boolean writable) {
        this.code = code;
        this.readable = readable;
        this.writable = writable;
    }

    /** 通信で送る値。 */
    public int code() {
        return code;
    }

    public boolean canRead() {
        return readable;
    }

    public boolean canWrite() {
        return writable;
    }

    /** 通信で受け取った値からモードを求める。未知の値なら null。 */
    public static AccessMode fromCode(int code) {
        for (AccessMode m : values()) {
            if (m.code == code) {
                return m;
            }
        }
        return null;
    }
}
