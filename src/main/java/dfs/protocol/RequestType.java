package dfs.protocol;

/**
 * 要求の種別。read と write はクライアントのキャッシュで完結するため、サーバへ送るのは OPEN と CLOSE だけ。
 */
public enum RequestType {
    OPEN(1),
    CLOSE(2);

    private final int code;

    RequestType(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    /** 通信で受け取った値から種別を求める。未知の値なら null。 */
    public static RequestType fromCode(int code) {
        for (RequestType t : values()) {
            if (t.code == code) {
                return t;
            }
        }
        return null;
    }
}
