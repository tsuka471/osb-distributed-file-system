package dfs.protocol;

import java.util.Objects;
import java.util.UUID;

/**
 * サーバからクライアントへの応答。
 *
 * <p>全応答に結果コード・メッセージ・版の有無・データを含める。
 * OPEN の成功時に保存版とファイル内容が入る。</p>
 */
public final class Response {

    private static final byte[] EMPTY = new byte[0];

    private final ResultCode code;
    private final String message;
    private final byte[] data;
    private final UUID version;

    public Response(ResultCode code, String message, byte[] data) {
        this(code, message, data, null);
    }

    Response(ResultCode code, String message, byte[] data, UUID version) {
        this.code = Objects.requireNonNull(code, "code");
        this.message = message == null ? "" : message;
        this.data = data == null ? EMPTY : data.clone();
        this.version = version;
    }

    public static Response opened(byte[] data, UUID version) {
        return new Response(ResultCode.SUCCESS, "ok", data, Objects.requireNonNull(version, "version"));
    }

    public static Response error(ResultCode code, String message) {
        return new Response(code, message, EMPTY);
    }

    public ResultCode code() {
        return code;
    }

    public UUID version() {
        return version;
    }

    public boolean isSuccess() {
        return code == ResultCode.SUCCESS;
    }

    public String message() {
        return message;
    }

    /** ファイル内容のコピー。 */
    public byte[] data() {
        return data.clone();
    }

    @Override
    public String toString() {
        return code + " \"" + message + "\" (" + data.length + " bytes)";
    }
}
