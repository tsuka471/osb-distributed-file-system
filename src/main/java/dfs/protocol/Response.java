package dfs.protocol;

import java.util.Objects;

/**
 * サーバからクライアントへの応答。
 *
 * <p>結果コード・メッセージ・データの3項目を常に送る。失敗時や CLOSE の応答ではデータは空。
 * こうしておくと、受信側は結果に関係なく同じ手順で読めて、存在しない本文を待ち続けることがない。</p>
 */
public final class Response {

    private static final byte[] EMPTY = new byte[0];

    private final ResultCode code;
    private final String message;
    private final byte[] data;

    public Response(ResultCode code, String message, byte[] data) {
        this.code = Objects.requireNonNull(code, "code");
        this.message = message == null ? "" : message;
        this.data = data == null ? EMPTY : data.clone();
    }

    public static Response success(byte[] data) {
        return new Response(ResultCode.SUCCESS, "ok", data);
    }

    public static Response error(ResultCode code, String message) {
        return new Response(code, message, EMPTY);
    }

    public ResultCode code() {
        return code;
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
