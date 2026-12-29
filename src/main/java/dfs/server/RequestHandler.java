package dfs.server;

import dfs.protocol.MessageCodec;
import dfs.protocol.ProtocolException;
import dfs.protocol.Request;
import dfs.protocol.Response;
import dfs.protocol.ResultCode;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 1つの接続から要求を1件読み、FileService を呼び出して応答を返し、接続を閉じる（1要求1接続）。
 */
public class RequestHandler {

    private static final Logger LOG = Logger.getLogger(RequestHandler.class.getName());

    private final FileService service;
    private final int readTimeoutMillis;

    public RequestHandler(FileService service, int readTimeoutMillis) {
        this.service = service;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    /** 接続を処理する。正常時も例外時も Socket を閉じる。 */
    public void handle(Socket socket) {
        try (socket) {
            socket.setSoTimeout(readTimeoutMillis);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            Request request;
            try {
                request = MessageCodec.readRequest(in);
            } catch (ProtocolException e) {
                // 形式が不正な要求には理由を返してから切断する
                LOG.info(() -> "bad request from " + socket.getRemoteSocketAddress() + ": " + e.getMessage());
                MessageCodec.writeResponse(out, Response.error(e.code(), e.getMessage()));
                return;
            } catch (EOFException e) {
                // 受信途中で切断された。保存済みファイルには何もしていない
                LOG.info(() -> "connection closed mid-request from " + socket.getRemoteSocketAddress());
                return;
            }

            Response response = process(request);
            LOG.info(() -> request + " -> " + response.code() + " (" + socket.getRemoteSocketAddress() + ")");
            MessageCodec.writeResponse(out, response);
        } catch (IOException e) {
            LOG.log(Level.FINE, "connection error", e);
        }
    }

    /** 要求の種類に応じて処理し、応答を作る。例外は結果コードに変換する。 */
    Response process(Request request) {
        try {
            return switch (request.type()) {
                case OPEN -> {
                    FileService.Snapshot snapshot = service.openSnapshot(request.path());
                    yield Response.opened(snapshot.contents(), snapshot.version());
                }
                case CLOSE -> {
                    service.close(request.path(), request.data(), request.expectedVersion());
                    yield new Response(ResultCode.SUCCESS, "saved", null);
                }
            };
        } catch (ProtocolException e) {
            return Response.error(e.code(), e.getMessage());
        } catch (IOException e) {
            // サーバ内部の詳細（ファイルの絶対パスなど）はクライアントへ返さない
            LOG.log(Level.WARNING, "failed to process " + request, e);
            return Response.error(ResultCode.SERVER_ERROR, "server error");
        }
    }
}
