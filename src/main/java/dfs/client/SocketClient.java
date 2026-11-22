package dfs.client;

import dfs.protocol.MessageCodec;
import dfs.protocol.ProtocolException;
import dfs.protocol.Request;
import dfs.protocol.Response;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * サーバへ接続し、要求を1件送って応答を1件受け取り、切断する（1要求1接続）。
 * Socket とストリームは正常時も例外時も閉じる。
 */
public class SocketClient {

    public static final int DEFAULT_CONNECT_TIMEOUT_MILLIS = 5_000;
    public static final int DEFAULT_READ_TIMEOUT_MILLIS = 30_000;

    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;

    public SocketClient() {
        this(DEFAULT_CONNECT_TIMEOUT_MILLIS, DEFAULT_READ_TIMEOUT_MILLIS);
    }

    public SocketClient(int connectTimeoutMillis, int readTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    /**
     * 要求を送り、応答を返す。
     *
     * @param unknownIfLostAfterSend true なら、送信後に通信が途切れたとき
     *        {@link DfsException.Kind#OUTCOME_UNKNOWN} にする（CLOSE 用）
     */
    public Response send(InetSocketAddress address, Request request, boolean unknownIfLostAfterSend)
            throws DfsException {
        try (Socket socket = new Socket()) {
            try {
                socket.connect(address, connectTimeoutMillis);
            } catch (IOException e) {
                throw new DfsException(DfsException.Kind.CONNECTION_FAILED,
                        "cannot connect to " + address + ": " + e.getMessage(), e);
            }
            socket.setSoTimeout(readTimeoutMillis);
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

            boolean sent = false;
            try {
                try {
                    MessageCodec.writeRequest(out, request);
                } catch (ProtocolException e) {
                    // パスが長すぎるなど、送る前に分かる要求の誤り
                    throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, e.getMessage(), e);
                }
                sent = true;
                return MessageCodec.readResponse(in);
            } catch (ProtocolException e) {
                throw new DfsException(DfsException.Kind.PROTOCOL_ERROR, "invalid response: " + e.getMessage(), e);
            } catch (IOException e) {
                DfsException.Kind kind = sent && unknownIfLostAfterSend
                        ? DfsException.Kind.OUTCOME_UNKNOWN
                        : DfsException.Kind.CONNECTION_LOST;
                throw new DfsException(kind, "communication with " + address + " failed: " + e.getMessage(), e);
            }
        } catch (IOException e) {
            // Socket を閉じるときの失敗
            throw new DfsException(DfsException.Kind.CONNECTION_LOST, "socket error: " + e.getMessage(), e);
        }
    }
}
