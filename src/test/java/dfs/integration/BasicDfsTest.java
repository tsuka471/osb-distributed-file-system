package dfs.integration;

import dfs.client.CloseResult;
import dfs.client.DfsClient;
import dfs.client.DfsException;
import dfs.client.RemoteFileHandle;
import dfs.client.SocketClient;
import dfs.protocol.AccessMode;
import dfs.protocol.MessageCodec;
import dfs.protocol.ResultCode;
import dfs.server.DfsServer;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Phase 1（#11〜#14）の結合テスト。実際にサーバを起動し、Socket 越しに公開APIを確認する。
 *
 * <p>ビルドツールが未決定のため、JUnit を使わず main で実行する。失敗があれば終了コード 1。</p>
 *
 * <pre>
 * ./scripts/test.sh
 * </pre>
 */
public class BasicDfsTest {

    private static final DfsClient dfs = new DfsClient();
    private static final List<String> failures = new ArrayList<>();
    private static int passed;

    private static Path root;
    private static DfsServer server;
    private static String site;

    public static void main(String[] args) throws Exception {
        root = Files.createTempDirectory("dfs-test-");
        server = new DfsServer(root, 0).start();
        site = "localhost:" + server.getPort();
        try {
            run("#11 open: 既存ファイルの内容を持つハンドルを返す", BasicDfsTest::openReturnsContents);
            run("#11 open: 存在しないファイルはエラーでハンドルを作らない", BasicDfsTest::openMissingFileFails);
            run("#11 open: 保存ルート外を指すパスは拒否する", BasicDfsTest::openRejectsTraversal);
            run("#11 open: 書き込み専用でも内容をキャッシュする", BasicDfsTest::writeOnlyStillCaches);
            run("#11 open: 接続できないサイトはエラー", BasicDfsTest::openUnreachableSiteFails);
            run("#12 read: 連続した read は前回の続きから読む", BasicDfsTest::consecutiveReads);
            run("#12 read: 末尾では -1 を返す（空ファイルも）", BasicDfsTest::readReturnsMinusOneAtEof);
            run("#12 read: 書き込み専用ハンドルへの read は EOF と区別できるエラー", BasicDfsTest::readOnWriteOnlyFails);
            run("#12 read: サーバへ要求を送らない（サーバ停止中でも読める）", BasicDfsTest::readWorksWithoutServer);
            run("#12 read: offset は配列内の位置で、ファイル上の位置とは別", BasicDfsTest::readOffsetIsArrayPosition);
            run("#13 write: キャッシュに反映され、close までサーバは変わらない", BasicDfsTest::writeNotVisibleUntilClose);
            run("#13 write: 読み取り専用ハンドルへの write は拒否する", BasicDfsTest::writeOnReadOnlyFails);
            run("#13 write: 現在位置から上書きし、末尾ではファイルを伸ばす", BasicDfsTest::writeOverwritesAndExtends);
            run("#13 write: read と write は同じ現在位置を使う", BasicDfsTest::readAndWriteSharePosition);
            run("#14 close: 変更があれば書き戻す（日本語・任意のバイト列）", BasicDfsTest::closeSavesChanges);
            run("#14 close: 変更がなければ通信しない（サーバ停止中でも閉じられる）", BasicDfsTest::closeUnchangedDoesNotConnect);
            run("#14 close: 閉じたハンドルは使えない（二重 close を含む）", BasicDfsTest::closedHandleIsInvalid);
            run("#14 close: 書き戻しに失敗したらハンドルと編集内容を残す", BasicDfsTest::failedCloseKeepsEdits);
            run("#15 並行接続: 先の要求を受信中でも別クライアントが取得・保存できる",
                    BasicDfsTest::connectionsRunInParallel);
            run("#16 版の競合: 先に保存した内容を残し、後の編集もクライアントに残す",
                    BasicDfsTest::staleCloseKeepsBothEdits);
            run("#16 同時保存: 同じ版から保存できるのは片方だけ", BasicDfsTest::simultaneousCloses);
            run("退避: 競合した編集を保存して最新版を開ける", BasicDfsTest::stashAfterConflict);
            run("退避: 書き込み専用では自分が書いた内容だけを保存する", BasicDfsTest::stashWriteOnlyEdits);
        } finally {
            server.close();
            deleteRecursively(root);
        }

        System.out.println();
        System.out.println(passed + " passed, " + failures.size() + " failed");
        if (!failures.isEmpty()) {
            failures.forEach(f -> System.out.println("  FAILED: " + f));
            System.exit(1);
        }
    }

    // ================================================================ #11 open

    static void openReturnsContents() throws Exception {
        put("a.txt", "Hello World");
        RemoteFileHandle h = dfs.open(site, "a.txt", AccessMode.READ_ONLY);
        assertTrue(h.isOpen(), "handle is open");
        assertEquals(11L, h.size(), "size");
        assertEquals("Hello World", text(h.cachedContents()), "cached contents");
        assertEquals(0L, h.position(), "initial position");
        dfs.close(h);
    }

    static void openMissingFileFails() {
        DfsException e = expectError(() -> dfs.open(site, "no-such-file.txt", AccessMode.READ_WRITE));
        assertEquals(DfsException.Kind.SERVER_ERROR, e.kind(), "kind");
        assertEquals(ResultCode.FILE_NOT_FOUND, e.resultCode(), "result code");
    }

    static void openRejectsTraversal() {
        for (String bad : new String[] {"../secret.txt", "a/../../x", "", "C:/Windows/win.ini"}) {
            DfsException e = expectError(() -> dfs.open(site, bad, AccessMode.READ_ONLY));
            if (!bad.isEmpty()) {
                assertEquals(ResultCode.INVALID_PATH, e.resultCode(), "result code for " + bad);
            }
        }
    }

    static void writeOnlyStillCaches() throws Exception {
        put("w.txt", "abc");
        RemoteFileHandle h = dfs.open(site, "w.txt", AccessMode.WRITE_ONLY);
        assertEquals(3L, h.size(), "write-only handle has the file size");
        assertEquals(DfsException.Kind.ACCESS_MODE_VIOLATION, expectError(h::cachedContents).kind(),
                "write-only handle cannot return the cached bytes");
        dfs.write(h, new byte[] {'X'}, 0, 1);
        assertEquals(CloseResult.SAVED, dfs.close(h), "write only close");
        assertEquals("Xbc", get("w.txt"), "write-back preserves unedited cached bytes");
    }

    static void openUnreachableSiteFails() {
        DfsException e = expectError(() -> dfs.open("localhost:1", "a.txt", AccessMode.READ_ONLY));
        assertEquals(DfsException.Kind.CONNECTION_FAILED, e.kind(), "kind");
        DfsException bad = expectError(() -> dfs.open("localhost:abc", "a.txt", AccessMode.READ_ONLY));
        assertEquals(DfsException.Kind.INVALID_ARGUMENT, bad.kind(), "kind for bad port");
    }

    // ================================================================ #12 read

    static void consecutiveReads() throws Exception {
        put("r.txt", "Hello World");
        RemoteFileHandle h = dfs.open(site, "r.txt", AccessMode.READ_ONLY);
        byte[] buf = new byte[5];
        assertEquals(5, dfs.read(h, buf, 0, 5), "1st read count");
        assertEquals("Hello", text(buf, 5), "1st read");
        assertEquals(5, dfs.read(h, buf, 0, 5), "2nd read count");
        assertEquals(" Worl", text(buf, 5), "2nd read");
        assertEquals(1, dfs.read(h, buf, 0, 5), "3rd read count (only 1 byte left)");
        assertEquals("d", text(buf, 1), "3rd read");
        assertEquals(11L, h.position(), "position after reads");
        dfs.close(h);
    }

    static void readReturnsMinusOneAtEof() throws Exception {
        put("eof.txt", "ab");
        RemoteFileHandle h = dfs.open(site, "eof.txt", AccessMode.READ_ONLY);
        byte[] buf = new byte[10];
        assertEquals(2, dfs.read(h, buf, 0, 10), "read all");
        assertEquals(-1, dfs.read(h, buf, 0, 10), "EOF");
        assertEquals(-1, dfs.read(h, buf, 0, 10), "EOF again");
        assertEquals(0, dfs.read(h, buf, 0, 0), "length 0 returns 0");
        dfs.close(h);

        put("empty.txt", "");
        RemoteFileHandle e = dfs.open(site, "empty.txt", AccessMode.READ_ONLY);
        assertEquals(0L, e.size(), "empty file size");
        assertEquals(-1, dfs.read(e, buf, 0, 10), "empty file is EOF immediately");
        dfs.close(e);
    }

    static void readOnWriteOnlyFails() throws Exception {
        put("wo.txt", "secret");
        RemoteFileHandle h = dfs.open(site, "wo.txt", AccessMode.WRITE_ONLY);
        DfsException e = expectError(() -> dfs.read(h, new byte[10], 0, 10));
        assertEquals(DfsException.Kind.ACCESS_MODE_VIOLATION, e.kind(), "kind");
        assertEquals(0L, h.position(), "position unchanged");
        dfs.close(h);
    }

    static void readWorksWithoutServer() throws Exception {
        put("offline.txt", "cached!");
        RemoteFileHandle h = dfs.open(site, "offline.txt", AccessMode.READ_ONLY);
        restartServerAfter(() -> {
            byte[] buf = new byte[7];
            assertEquals(7, dfs.read(h, buf, 0, 7), "read while server is down");
            assertEquals("cached!", text(buf, 7), "contents");
        });
        dfs.close(h);
    }

    static void readOffsetIsArrayPosition() throws Exception {
        put("off.txt", "XYZ");
        RemoteFileHandle h = dfs.open(site, "off.txt", AccessMode.READ_ONLY);
        byte[] buf = "........".getBytes(StandardCharsets.US_ASCII);
        assertEquals(2, dfs.read(h, buf, 3, 2), "count");
        assertEquals("...XY...", text(buf), "bytes placed at buf[3..5)");
        assertEquals(2L, h.position(), "file position advanced by 2");
        DfsException e = expectError(() -> dfs.read(h, buf, 7, 5));
        assertEquals(DfsException.Kind.INVALID_ARGUMENT, e.kind(), "range past the end of the array");
        dfs.close(h);
    }

    // ================================================================ #13 write

    static void writeNotVisibleUntilClose() throws Exception {
        put("v.txt", "Hello");
        RemoteFileHandle h = dfs.open(site, "v.txt", AccessMode.READ_WRITE);
        dfs.read(h, new byte[5], 0, 5);
        byte[] more = " World".getBytes(StandardCharsets.UTF_8);
        assertEquals(more.length, dfs.write(h, more, 0, more.length), "write count");
        assertTrue(h.isDirty(), "dirty after write");
        assertEquals("Hello World", text(h.cachedContents()), "cache updated");
        assertEquals("Hello", get("v.txt"), "server file unchanged before close");
        assertEquals(CloseResult.SAVED, dfs.close(h), "close result");
        assertEquals("Hello World", get("v.txt"), "server file updated after close");
    }

    static void writeOnReadOnlyFails() throws Exception {
        put("ro.txt", "keep");
        RemoteFileHandle h = dfs.open(site, "ro.txt", AccessMode.READ_ONLY);
        DfsException e = expectError(() -> dfs.write(h, new byte[] {'x'}, 0, 1));
        assertEquals(DfsException.Kind.ACCESS_MODE_VIOLATION, e.kind(), "kind");
        assertTrue(!h.isDirty(), "not dirty");
        assertEquals("keep", text(h.cachedContents()), "cache unchanged");
        assertEquals(CloseResult.UNCHANGED, dfs.close(h), "close result");
        assertEquals("keep", get("ro.txt"), "server file unchanged");
    }

    static void writeOverwritesAndExtends() throws Exception {
        put("ow.txt", "Hello");
        RemoteFileHandle h = dfs.open(site, "ow.txt", AccessMode.WRITE_ONLY);
        dfs.write(h, "J".getBytes(StandardCharsets.UTF_8), 0, 1);
        assertEquals(1L, h.position(), "position after first write");
        dfs.write(h, "ELLO!!".getBytes(StandardCharsets.UTF_8), 0, 6);
        assertEquals(7L, h.position(), "position");
        assertEquals(7L, h.size(), "cache grew to fit both writes");
        assertEquals("Hello", get("ow.txt"), "write does not change the server before close");
        assertEquals(0, dfs.write(h, new byte[0], 0, 0), "length 0");
        dfs.close(h);
        assertEquals("JELLO!!", get("ow.txt"), "saved");
    }

    static void readAndWriteSharePosition() throws Exception {
        put("rw.txt", "Hello World");
        RemoteFileHandle h = dfs.open(site, "rw.txt", AccessMode.READ_WRITE);
        byte[] buf = new byte[20];
        dfs.read(h, buf, 0, 5);
        dfs.write(h, "!!".getBytes(StandardCharsets.UTF_8), 0, 2);
        int n = dfs.read(h, buf, 0, 20);
        assertEquals("orld", text(buf, n), "read continues after the written bytes");
        dfs.close(h);
        assertEquals("Hello!!orld", get("rw.txt"), "saved");
    }

    // ================================================================ #14 close

    static void closeSavesChanges() throws Exception {
        put("jp.txt", "");
        RemoteFileHandle h = dfs.open(site, "jp.txt", AccessMode.READ_WRITE);
        byte[] jp = "こんにちは、分散ファイルシステム".getBytes(StandardCharsets.UTF_8);
        dfs.write(h, jp, 0, jp.length);
        assertEquals(CloseResult.SAVED, dfs.close(h), "close result");
        assertEquals("こんにちは、分散ファイルシステム", get("jp.txt"), "Japanese text saved");

        byte[] bin = new byte[256];
        for (int i = 0; i < bin.length; i++) {
            bin[i] = (byte) i;
        }
        Files.write(root.resolve("bin.dat"), new byte[] {1});
        RemoteFileHandle b = dfs.open(site, "bin.dat", AccessMode.WRITE_ONLY);
        dfs.write(b, bin, 0, bin.length);
        dfs.close(b);
        assertTrue(Arrays.equals(bin, Files.readAllBytes(root.resolve("bin.dat"))), "arbitrary bytes saved");

        Files.createDirectories(root.resolve("dir/sub"));
        put("dir/sub/n.txt", "nested");
        RemoteFileHandle n = dfs.open(site, "/dir//sub/./n.txt", AccessMode.READ_WRITE);
        dfs.write(n, "N".getBytes(StandardCharsets.UTF_8), 0, 1);
        dfs.close(n);
        assertEquals("Nested", get("dir/sub/n.txt"), "normalized path saved to the same file");
    }

    static void closeUnchangedDoesNotConnect() throws Exception {
        put("u.txt", "same");
        RemoteFileHandle h = dfs.open(site, "u.txt", AccessMode.READ_WRITE);
        dfs.read(h, new byte[4], 0, 4);
        restartServerAfter(() -> assertEquals(CloseResult.UNCHANGED, dfs.close(h), "close while server is down"));
        assertTrue(!h.isOpen(), "handle closed");
    }

    static void closedHandleIsInvalid() throws Exception {
        put("c.txt", "x");
        RemoteFileHandle h = dfs.open(site, "c.txt", AccessMode.READ_WRITE);
        dfs.close(h);
        assertTrue(!h.isOpen(), "closed");
        assertEquals(DfsException.Kind.INVALID_HANDLE, expectError(() -> dfs.close(h)).kind(), "double close");
        assertEquals(DfsException.Kind.INVALID_HANDLE,
                expectError(() -> dfs.read(h, new byte[1], 0, 1)).kind(), "read after close");
        assertEquals(DfsException.Kind.INVALID_HANDLE,
                expectError(() -> dfs.write(h, new byte[1], 0, 1)).kind(), "write after close");
        assertEquals(DfsException.Kind.INVALID_HANDLE, expectError(h::cachedContents).kind(), "cache after close");
    }

    static void failedCloseKeepsEdits() throws Exception {
        put("f.txt", "old");
        RemoteFileHandle h = dfs.open(site, "f.txt", AccessMode.READ_WRITE);
        dfs.write(h, "new".getBytes(StandardCharsets.UTF_8), 0, 3);
        restartServerAfter(() -> {
            DfsException e = expectError(() -> dfs.close(h));
            assertEquals(DfsException.Kind.CONNECTION_FAILED, e.kind(), "kind");
            assertTrue(h.isOpen(), "handle still open");
            assertTrue(h.isDirty(), "still dirty");
            assertEquals("new", text(h.cachedContents()), "edits kept");
        });
        assertEquals(CloseResult.VERSION_CONFLICT, dfs.close(h), "restart invalidates the old version");
        assertEquals("old", get("f.txt"), "old handle cannot save after restart");
        assertTrue(h.isOpen() && h.isDirty(), "edits kept after restart");
        RemoteFileHandle fresh = dfs.open(site, "f.txt", AccessMode.READ_WRITE);
        byte[] edits = h.cachedContents();
        dfs.write(fresh, edits, 0, edits.length);
        assertEquals(CloseResult.SAVED, dfs.close(fresh), "fresh handle can save after reopening");
        assertEquals("new", get("f.txt"), "reapplied edits saved");

        put("gone.txt", "x");
        RemoteFileHandle g = dfs.open(site, "gone.txt", AccessMode.READ_WRITE);
        dfs.write(g, "y".getBytes(StandardCharsets.UTF_8), 0, 1);
        Files.delete(root.resolve("gone.txt"));
        DfsException e = expectError(() -> dfs.close(g));
        assertEquals(ResultCode.FILE_NOT_FOUND, e.resultCode(), "file deleted on the server");
        assertTrue(g.isOpen() && g.isDirty(), "edits kept after server error");
    }

    static void connectionsRunInParallel() throws Exception {
        put("parallel-a.txt", "a");
        put("parallel-b.txt", "b");
        DfsClient otherClient = new DfsClient(new SocketClient(2_000, 2_000));
        try (Socket pendingRequest = new Socket("localhost", server.getPort())) {
            // 先に接続し、要求の残りを送らずに待つ。別の接続の処理が完了することを確認する。
            pendingRequest.getOutputStream().write(MessageCodec.PROTOCOL_VERSION);
            RemoteFileHandle b = otherClient.open(site, "parallel-b.txt", AccessMode.READ_WRITE);
            assertEquals("b", text(b.cachedContents()), "second client read");
            otherClient.write(b, new byte[] {'B'}, 0, 1);
            assertEquals(CloseResult.SAVED, otherClient.close(b), "second client saved");
        }
        RemoteFileHandle a = dfs.open(site, "parallel-a.txt", AccessMode.READ_WRITE);
        assertEquals("a", text(a.cachedContents()), "first file read");
        dfs.write(a, new byte[] {'A'}, 0, 1);
        assertEquals(CloseResult.SAVED, dfs.close(a), "first file saved");
        assertEquals("A", get("parallel-a.txt"), "first file on disk");
        assertEquals("B", get("parallel-b.txt"), "second file on disk");
    }

    static void staleCloseKeepsBothEdits() throws Exception {
        put("conflict.txt", "0");
        DfsClient other = new DfsClient();
        RemoteFileHandle first = dfs.open(site, "conflict.txt", AccessMode.READ_WRITE);
        RemoteFileHandle second = other.open(site, "/./conflict.txt", AccessMode.READ_WRITE);
        dfs.write(first, new byte[] {'A'}, 0, 1);
        other.write(second, new byte[] {'B'}, 0, 1);

        assertEquals(CloseResult.SAVED, dfs.close(first), "first close");
        assertEquals(CloseResult.VERSION_CONFLICT, other.close(second), "stale close");
        assertEquals("A", get("conflict.txt"), "first edit stays on disk");
        assertEquals("B", text(second.cachedContents()), "second edit stays in cache");
        assertTrue(second.isOpen() && second.isDirty(), "conflicting handle remains open and dirty");
    }

    static void simultaneousCloses() throws Exception {
        put("simultaneous.txt", "0");
        DfsClient other = new DfsClient();
        RemoteFileHandle a = dfs.open(site, "simultaneous.txt", AccessMode.READ_WRITE);
        RemoteFileHandle b = other.open(site, "simultaneous.txt", AccessMode.READ_WRITE);
        dfs.write(a, new byte[] {'A'}, 0, 1);
        other.write(b, new byte[] {'B'}, 0, 1);

        ExecutorService threads = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<CloseResult> first = threads.submit(() -> {
                ready.countDown();
                start.await();
                return dfs.close(a);
            });
            Future<CloseResult> second = threads.submit(() -> {
                ready.countDown();
                start.await();
                return other.close(b);
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS), "both clients ready to close");
            start.countDown();

            CloseResult aResult = first.get(5, TimeUnit.SECONDS);
            CloseResult bResult = second.get(5, TimeUnit.SECONDS);
            boolean aSaved = aResult == CloseResult.SAVED;
            assertEquals(aSaved ? CloseResult.VERSION_CONFLICT : CloseResult.SAVED, bResult, "second result");
            assertEquals(aSaved ? CloseResult.SAVED : CloseResult.VERSION_CONFLICT, aResult, "first result");
            assertEquals(aSaved ? "A" : "B", get("simultaneous.txt"), "winner's edit stays on disk");
            RemoteFileHandle rejected = aSaved ? b : a;
            assertEquals(aSaved ? "B" : "A", text(rejected.cachedContents()), "rejected edit stays in cache");
            assertTrue(rejected.isOpen() && rejected.isDirty(), "rejected handle remains usable");
        } finally {
            threads.shutdownNow();
        }
    }

    static void stashAfterConflict() throws Exception {
        put("stash.txt", "old text");
        DfsClient other = new DfsClient();
        RemoteFileHandle edited = dfs.open(site, "stash.txt", AccessMode.READ_WRITE);
        RemoteFileHandle newer = other.open(site, "stash.txt", AccessMode.READ_WRITE);
        dfs.write(edited, new byte[] {'M'}, 0, 1);
        other.write(newer, new byte[] {'N'}, 0, 1);
        assertEquals(CloseResult.SAVED, other.close(newer), "newer edit saved");
        assertEquals(CloseResult.VERSION_CONFLICT, dfs.close(edited), "stale close");

        Path recoveryDir = Files.createTempDirectory("dfs-recovery-");
        try {
            Path taken = Files.writeString(recoveryDir.resolve("taken.txt"), "keep", StandardCharsets.UTF_8);
            try {
                dfs.stash(edited, taken);
                throw new AssertionError("existing backup must not be overwritten");
            } catch (FileAlreadyExistsException expected) {
                assertEquals("keep", Files.readString(taken), "existing backup retained");
                assertTrue(edited.isOpen() && edited.isDirty(), "failed stash keeps edits");
            }
            Path backup = recoveryDir.resolve("my edits.txt");
            dfs.stash(edited, backup);
            assertEquals("Mld text", Files.readString(backup), "local snapshot");
            assertTrue(!edited.isOpen(), "stashed handle closed");
            RemoteFileHandle fresh = dfs.open(site, "stash.txt", AccessMode.READ_ONLY);
            assertEquals("Nld text", text(fresh.cachedContents()), "reopen shows the server's latest version");
            dfs.close(fresh);
        } finally {
            deleteRecursively(recoveryDir);
        }
    }

    static void stashWriteOnlyEdits() throws Exception {
        put("stash-write-only.txt", "original bytes");
        RemoteFileHandle edited = dfs.open(site, "stash-write-only.txt", AccessMode.WRITE_ONLY);
        byte[] first = new byte[] {0, (byte) 0xff};
        dfs.write(edited, first, 0, first.length);
        dfs.write(edited, new byte[] {'X'}, 0, 1);

        Path recoveryDir = Files.createTempDirectory("dfs-recovery-");
        try {
            Path backup = recoveryDir.resolve("edited.bin");
            dfs.stash(edited, backup);
            assertTrue(Arrays.equals(new byte[] {0, (byte) 0xff, 'X'}, Files.readAllBytes(backup)),
                    "only newly written bytes are available");
            assertEquals("original bytes", get("stash-write-only.txt"), "stash does not write to the server");
            assertTrue(!edited.isOpen(), "stashed write-only handle closed");
        } finally {
            deleteRecursively(recoveryDir);
        }
    }

    // ================================================================ 補助

    interface Body {
        void run() throws Exception;
    }

    interface Call {
        Object call() throws Exception;
    }

    private static void run(String name, Body body) {
        try {
            body.run();
            passed++;
            System.out.println("ok   " + name);
        } catch (Throwable t) {
            failures.add(name + ": " + t);
            System.out.println("FAIL " + name);
            System.out.println("     " + t);
        }
    }

    /** サーバを止めて body を実行し、同じポートでサーバを再起動する。 */
    private static void restartServerAfter(Body body) throws Exception {
        int port = server.getPort();
        server.close();
        try {
            body.run();
        } finally {
            server = new DfsServer(root, port).start();
        }
    }

    private static DfsException expectError(Call call) {
        try {
            call.call();
        } catch (DfsException e) {
            return e;
        } catch (Exception e) {
            throw new AssertionError("expected DfsException but got " + e, e);
        }
        throw new AssertionError("expected DfsException but nothing was thrown");
    }

    private static void assertEquals(Object expected, Object actual, String what) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(what + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void assertTrue(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }

    private static void put(String name, String contents) throws IOException {
        Path p = root.resolve(name);
        Files.createDirectories(p.getParent());
        Files.writeString(p, contents, StandardCharsets.UTF_8);
    }

    private static String get(String name) throws IOException {
        return Files.readString(root.resolve(name), StandardCharsets.UTF_8);
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String text(byte[] bytes, int length) {
        return new String(bytes, 0, length, StandardCharsets.UTF_8);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }
}
