package dfs.server;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.file.Path;
import java.util.logging.Logger;

/**
 * DFSサーバ。接続を受け付け、RequestHandler に処理を割り当てる。
 *
 * <p>Phase 1 は受付スレッドで1接続ずつ順番に処理する。
 * Phase 2（#15）で、接続ごとの処理をワーカープールへ割り当てるように変える。</p>
 *
 * <pre>
 * 起動: java -cp out dfs.server.DfsServer [保存ルート] [ポート]
 *   保存ルートの既定は storage、ポートの既定は {@value #DEFAULT_PORT}
 * </pre>
 */
public class DfsServer implements AutoCloseable {

    static {
        if (System.getProperty("java.util.logging.SimpleFormatter.format") == null) {
            System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tT %4$s %5$s%6$s%n");
        }
    }

    private static final Logger LOG = Logger.getLogger(DfsServer.class.getName());

    public static final int DEFAULT_PORT = 9000;
    /** 要求の受信が途中で止まったときに諦めるまでの時間。 */
    public static final int READ_TIMEOUT_MILLIS = 30_000;

    private final ServerSocket serverSocket;
    private final RequestHandler handler;
    private final Thread acceptThread;
    private volatile boolean running = true;

    /**
     * @param root 保存ルート
     * @param port 待受ポート。0 なら空いているポートを使う（テスト用）
     */
    public DfsServer(Path root, int port) throws IOException {
        FileService service = new FileService(new FileManager(root));
        this.handler = new RequestHandler(service, READ_TIMEOUT_MILLIS);
        this.serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(port));
        this.acceptThread = new Thread(this::acceptLoop, "dfs-accept");
        LOG.info("DFS server listening on port " + serverSocket.getLocalPort() + ", root=" + service.files().root());
    }

    /** 受付を開始する（ポートは コンストラクタの時点で待受済み）。 */
    public DfsServer start() {
        acceptThread.start();
        return this;
    }

    public int getPort() {
        return serverSocket.getLocalPort();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                handler.handle(socket);
            } catch (SocketException e) {
                if (running) {
                    LOG.warning("accept failed: " + e.getMessage());
                }
                // close() で ServerSocket が閉じられたら終了する
                if (serverSocket.isClosed()) {
                    break;
                }
            } catch (IOException e) {
                LOG.warning("accept failed: " + e.getMessage());
            }
        }
    }

    /** 受付を止めてポートを解放する。 */
    @Override
    public void close() {
        running = false;
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // 閉じるときの失敗は無視する
        }
        try {
            acceptThread.join(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length > 0 ? args[0] : "storage");
        int port = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_PORT;
        DfsServer server = new DfsServer(root, port).start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::close));
        System.out.println("DFS server started on port " + server.getPort()
                + " (root: " + root.toAbsolutePath() + "). Ctrl+C to stop.");
        server.acceptThread.join();
    }
}
