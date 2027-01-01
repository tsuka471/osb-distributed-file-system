package dfs.client;

import dfs.protocol.AccessMode;
import dfs.protocol.MessageCodec;
import dfs.protocol.Request;
import dfs.protocol.Response;
import dfs.protocol.ResultCode;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 分散ファイルシステムのクライアントAPI。
 *
 * <pre>{@code
 * DfsClient dfs = new DfsClient();
 * RemoteFileHandle h = dfs.open("localhost:9000", "memo.txt", AccessMode.READ_WRITE);
 *
 * byte[] buf = new byte[100];
 * int n = dfs.read(h, buf, 0, buf.length);          // キャッシュから読む（通信なし）
 * dfs.write(h, "Hello".getBytes(), 0, 5);            // キャッシュに書く（通信なし）
 * CloseResult r = dfs.close(h);                      // 変更があれば書き戻す
 * }</pre>
 *
 * <ul>
 *   <li>{@link #open}: サーバからファイル全体を取得してキャッシュし、ハンドルを返す（#11）</li>
 *   <li>{@link #read}: ハンドルの現在位置からキャッシュを読む（#12）</li>
 *   <li>{@link #write}: ハンドルの現在位置からキャッシュに上書きする（#13）</li>
 *   <li>{@link #close}: 変更があればファイル全体をサーバへ書き戻す（#14）</li>
 * </ul>
 *
 * <p>1つのハンドルへの操作はハンドル単位で直列化するので、複数スレッドから呼んでも壊れない。</p>
 */
public class DfsClient {

    /** サイト名にポートを書かなかったときのポート。 */
    public static final int DEFAULT_PORT = 9000;

    private final SocketClient socketClient;

    public DfsClient() {
        this(new SocketClient());
    }

    public DfsClient(SocketClient socketClient) {
        this.socketClient = socketClient;
    }

    // ================================================================ open (#11)

    /**
     * ファイルを開く。サーバからファイル全体を取得し終えてからハンドルを返す。
     * どのモードでも内容を取得してキャッシュする（課題要件）。
     *
     * @param siteName ファイルがあるサイト。{@code "host"} または {@code "host:port"}
     * @param path     サーバの保存ルートからのパス
     * @param mode     アクセスモード
     * @throws DfsException ファイルがない（SERVER_ERROR / FILE_NOT_FOUND）、接続できないなど。
     *                      失敗したときはハンドルを作らない
     */
    public RemoteFileHandle open(String siteName, String path, AccessMode mode) throws DfsException {
        if (mode == null) {
            throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "mode is null");
        }
        if (path == null || path.isBlank()) {
            throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "path is empty");
        }
        InetSocketAddress address = resolveSite(siteName);
        Response response = socketClient.send(address, Request.open(path, mode), false);
        if (!response.isSuccess()) {
            throw DfsException.fromServer(response.code(), response.message());
        }
        if (response.version() == null) {
            throw new DfsException(DfsException.Kind.PROTOCOL_ERROR, "OPEN response is missing the file version");
        }
        return new RemoteFileHandle(siteName, address, path, mode, response.version(), new FileCache(response.data()));
    }

    // ================================================================ read (#12)

    /**
     * ハンドルの現在位置から最大 {@code length} バイトを読み、{@code buffer[offset..]} に入れる。
     * 読んだバイト数だけ現在位置を進める。サーバとは通信しない。
     *
     * @param offset {@code buffer} の中の書き込み開始位置（ファイル上の位置ではない）
     * @return 読んだバイト数。ファイル末尾に達していれば -1。{@code length} が 0 なら 0
     * @throws DfsException 書き込み専用のハンドル（ACCESS_MODE_VIOLATION）、
     *                      close 済み（INVALID_HANDLE）、配列の範囲が不正（INVALID_ARGUMENT）
     */
    public int read(RemoteFileHandle handle, byte[] buffer, int offset, int length) throws DfsException {
        checkHandle(handle);
        synchronized (handle) {
            checkOpen(handle);
            if (!handle.mode().canRead()) {
                throw new DfsException(DfsException.Kind.ACCESS_MODE_VIOLATION,
                        "cannot read: " + handle.path() + " was opened " + handle.mode());
            }
            checkRange(buffer, offset, length);
            int n = handle.cache.read(handle.position, buffer, offset, length);
            if (n > 0) {
                handle.position += n;
            }
            return n;
        }
    }

    // ================================================================ write (#13)

    /**
     * ハンドルの現在位置から {@code data[offset..offset+length)} を上書きする。
     * 末尾を超えた分はファイルを伸ばす。書いたバイト数だけ現在位置を進め、変更済み（dirty）にする。
     * サーバとは通信しない（close まで他のクライアントには見えない）。
     *
     * @param offset {@code data} の中の読み出し開始位置（ファイル上の位置ではない）
     * @return 書いたバイト数
     * @throws DfsException 読み取り専用のハンドル（ACCESS_MODE_VIOLATION）、
     *                      close 済み（INVALID_HANDLE）、配列の範囲や上限サイズの超過（INVALID_ARGUMENT）
     */
    public int write(RemoteFileHandle handle, byte[] data, int offset, int length) throws DfsException {
        checkHandle(handle);
        synchronized (handle) {
            checkOpen(handle);
            if (!handle.mode().canWrite()) {
                throw new DfsException(DfsException.Kind.ACCESS_MODE_VIOLATION,
                        "cannot write: " + handle.path() + " was opened " + handle.mode());
            }
            checkRange(data, offset, length);
            try {
                int n = handle.cache.write(handle.position, data, offset, length, MessageCodec.MAX_FILE_SIZE);
                handle.position += n;
                return n;
            } catch (IllegalArgumentException e) {
                throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, e.getMessage());
            }
        }
    }

    // ================================================================ close (#14)

    /**
     * ファイルを閉じる。変更があればファイル全体をサーバへ書き戻す。
     *
     * <ul>
     *   <li>変更なし: 通信せずに閉じる → {@link CloseResult#UNCHANGED}</li>
     *   <li>変更あり: 書き戻しに成功したら閉じる → {@link CloseResult#SAVED}</li>
     *   <li>版の競合: 編集を保持して開いたままにする → {@link CloseResult#VERSION_CONFLICT}</li>
     * </ul>
     *
     * 書き戻しに失敗したら {@link DfsException} を送出し、ハンドルとキャッシュはそのまま残す
     * （読み取り可能なハンドルでは {@link RemoteFileHandle#cachedContents()} で確認できる）。
     * 送信後に応答が途切れたら OUTCOME_UNKNOWN（自動では再送しない）。
     *
     * @throws DfsException close 済みのハンドル（INVALID_HANDLE）、通信失敗、サーバのエラーなど
     */
    public CloseResult close(RemoteFileHandle handle) throws DfsException {
        checkHandle(handle);
        synchronized (handle) {
            checkOpen(handle);
            if (!handle.cache.isDirty()) {
                release(handle);
                return CloseResult.UNCHANGED;
            }
            Request request = Request.close(handle.path(), handle.version, handle.cache.contents());
            Response response = socketClient.send(handle.address(), request, true);
            if (response.code() == ResultCode.VERSION_CONFLICT) {
                return CloseResult.VERSION_CONFLICT;
            }
            if (!response.isSuccess()) {
                throw DfsException.fromServer(response.code(), response.message());
            }
            release(handle);
            return CloseResult.SAVED;
        }
    }

    /**
     * 未保存の編集をクライアント上の新規ファイルへ退避し、ハンドルを閉じる。
     * 読み書きモードではキャッシュ全体、書き込み専用では呼び出し側が書いたバイトだけを保存する。
     * 保存先を作れない、または書き込みに失敗した場合は編集とハンドルを保持する。
     */
    public void stash(RemoteFileHandle handle, Path destination) throws DfsException, IOException {
        checkHandle(handle);
        synchronized (handle) {
            checkOpen(handle);
            if (!handle.cache.isDirty()) {
                throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "no unsaved edits to stash");
            }
            byte[] edits;
            if (handle.mode().canRead()) {
                edits = handle.cache.contents();
            } else {
                // 書き込み専用では read や seek で位置を移動できない。先頭から現在位置までが利用者の書いた範囲。
                edits = new byte[(int) handle.position];
                handle.cache.read(0, edits, 0, edits.length);
            }
            OutputStream output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
            try (output) {
                output.write(edits);
            } catch (IOException e) {
                try {
                    Files.deleteIfExists(destination);
                } catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
                throw e;
            }
            release(handle);
        }
    }

    // ================================================================ 補助

    private static void release(RemoteFileHandle handle) {
        handle.cache.release();
        handle.open = false;
    }

    private static void checkHandle(RemoteFileHandle handle) throws DfsException {
        if (handle == null) {
            throw new DfsException(DfsException.Kind.INVALID_HANDLE, "handle is null");
        }
    }

    private static void checkOpen(RemoteFileHandle handle) throws DfsException {
        if (!handle.open) {
            throw new DfsException(DfsException.Kind.INVALID_HANDLE, "handle is already closed: " + handle.path());
        }
    }

    private static void checkRange(byte[] array, int offset, int length) throws DfsException {
        if (array == null) {
            throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "buffer is null");
        }
        if (offset < 0 || length < 0 || offset > array.length - length) {
            throw new DfsException(DfsException.Kind.INVALID_ARGUMENT,
                    "invalid range: offset=" + offset + ", length=" + length + ", array length=" + array.length);
        }
    }

    /**
     * サイト名を接続先に変換する。{@code "host"}、{@code "host:port"}、{@code "[IPv6]:port"} に対応する。
     */
    static InetSocketAddress resolveSite(String siteName) throws DfsException {
        if (siteName == null || siteName.isBlank()) {
            throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "site name is empty");
        }
        String site = siteName.trim();
        String host = site;
        int port = DEFAULT_PORT;
        if (site.startsWith("[")) {
            int end = site.indexOf(']');
            if (end < 0) {
                throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "invalid site name: " + siteName);
            }
            host = site.substring(1, end);
            if (end + 1 < site.length()) {
                if (site.charAt(end + 1) != ':') {
                    throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "invalid site name: " + siteName);
                }
                port = parsePort(site.substring(end + 2), siteName);
            }
        } else if (site.indexOf(':') >= 0) {
            int colon = site.lastIndexOf(':');
            if (site.indexOf(':') != colon) {
                throw new DfsException(DfsException.Kind.INVALID_ARGUMENT,
                        "write IPv6 addresses as [address]:port: " + siteName);
            }
            host = site.substring(0, colon);
            port = parsePort(site.substring(colon + 1), siteName);
        }
        if (host.isEmpty()) {
            throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "host is empty: " + siteName);
        }
        InetSocketAddress address = new InetSocketAddress(host, port);
        if (address.isUnresolved()) {
            throw new DfsException(DfsException.Kind.CONNECTION_FAILED, "unknown host: " + host);
        }
        return address;
    }

    private static int parsePort(String text, String siteName) throws DfsException {
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
            return port;
        } catch (NumberFormatException e) {
            throw new DfsException(DfsException.Kind.INVALID_ARGUMENT, "invalid port in site name: " + siteName);
        }
    }
}
