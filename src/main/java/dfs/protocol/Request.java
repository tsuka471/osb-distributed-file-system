package dfs.protocol;

import java.util.Objects;

/**
 * クライアントからサーバへの要求。
 *
 * <ul>
 *   <li>OPEN: パスとアクセスモード</li>
 *   <li>CLOSE: パスと、書き戻すファイル全体</li>
 * </ul>
 */
public final class Request {

    private final RequestType type;
    private final String path;
    private final AccessMode mode;
    private final byte[] data;

    private Request(RequestType type, String path, AccessMode mode, byte[] data) {
        this.type = Objects.requireNonNull(type, "type");
        this.path = Objects.requireNonNull(path, "path");
        this.mode = mode;
        this.data = data;
    }

    public static Request open(String path, AccessMode mode) {
        return new Request(RequestType.OPEN, path, Objects.requireNonNull(mode, "mode"), null);
    }

    public static Request close(String path, byte[] data) {
        return new Request(RequestType.CLOSE, path, null, Objects.requireNonNull(data, "data").clone());
    }

    public RequestType type() {
        return type;
    }

    public String path() {
        return path;
    }

    /** OPEN のときだけ値を持つ。 */
    public AccessMode mode() {
        return mode;
    }

    /** CLOSE のときだけ値を持つ（コピーを返す）。 */
    public byte[] data() {
        return data == null ? null : data.clone();
    }

    @Override
    public String toString() {
        return type == RequestType.OPEN
                ? "OPEN " + path + " " + mode
                : "CLOSE " + path + " (" + data.length + " bytes)";
    }
}
