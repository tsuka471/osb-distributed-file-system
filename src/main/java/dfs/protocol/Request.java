package dfs.protocol;

import java.util.Objects;
import java.util.UUID;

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
    private final UUID expectedVersion;

    private Request(RequestType type, String path, AccessMode mode, byte[] data, UUID expectedVersion) {
        this.type = Objects.requireNonNull(type, "type");
        this.path = Objects.requireNonNull(path, "path");
        this.mode = mode;
        this.data = data;
        this.expectedVersion = expectedVersion;
    }

    public static Request open(String path, AccessMode mode) {
        return new Request(RequestType.OPEN, path, Objects.requireNonNull(mode, "mode"), null, null);
    }

    public static Request close(String path, UUID expectedVersion, byte[] data) {
        return new Request(RequestType.CLOSE, path, null, Objects.requireNonNull(data, "data").clone(),
                Objects.requireNonNull(expectedVersion, "expectedVersion"));
    }

    /** CLOSE に添える、取得時の保存版。 */
    public UUID expectedVersion() {
        return expectedVersion;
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
