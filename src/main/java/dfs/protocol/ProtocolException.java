package dfs.protocol;

import java.io.IOException;

/**
 * 受信したメッセージが取り決めに違反しているときの例外。
 * サーバが応答に使う結果コードを持つ。
 */
public class ProtocolException extends IOException {

    private static final long serialVersionUID = 1L;

    private final ResultCode code;

    public ProtocolException(ResultCode code, String message) {
        super(message);
        this.code = code;
    }

    public ResultCode code() {
        return code;
    }
}
