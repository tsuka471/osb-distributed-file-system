package dfs.client;

import dfs.protocol.ResultCode;

/**
 * DFSクライアントAPIの失敗。失敗の種類（{@link Kind}）と、サーバ由来なら結果コードを持つ。
 */
public class DfsException extends Exception {

    private static final long serialVersionUID = 1L;

    public enum Kind {
        /** 引数が不正（サイト名の形式、配列の範囲など）。 */
        INVALID_ARGUMENT,
        /** サーバへ接続できない。 */
        CONNECTION_FAILED,
        /** 通信が途中で切断された・タイムアウトした。 */
        CONNECTION_LOST,
        /**
         * 書き戻しを送った後に応答が途切れ、保存されたか分からない。
         * サーバで保存済みの可能性があるため自動再送はしない。キャッシュは保持される。
         */
        OUTCOME_UNKNOWN,
        /** 応答の形式が不正。 */
        PROTOCOL_ERROR,
        /** サーバがエラーを返した。詳細は {@link #resultCode()}。 */
        SERVER_ERROR,
        /** アクセスモードで許可されていない操作（読み取り専用への write など）。 */
        ACCESS_MODE_VIOLATION,
        /** close 済みなど、使えないハンドル。 */
        INVALID_HANDLE
    }

    private final Kind kind;
    private final ResultCode resultCode;

    public DfsException(Kind kind, String message) {
        this(kind, null, message, null);
    }

    public DfsException(Kind kind, String message, Throwable cause) {
        this(kind, null, message, cause);
    }

    private DfsException(Kind kind, ResultCode resultCode, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.resultCode = resultCode;
    }

    /** サーバが返したエラーから作る。 */
    public static DfsException fromServer(ResultCode code, String message) {
        return new DfsException(Kind.SERVER_ERROR, code, code + ": " + message, null);
    }

    public Kind kind() {
        return kind;
    }

    /** サーバ由来の失敗なら結果コード、そうでなければ null。 */
    public ResultCode resultCode() {
        return resultCode;
    }
}
