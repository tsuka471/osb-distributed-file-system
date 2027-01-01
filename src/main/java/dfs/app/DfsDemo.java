package dfs.app;

import dfs.client.CloseResult;
import dfs.client.DfsClient;
import dfs.client.DfsException;
import dfs.client.RemoteFileHandle;
import dfs.protocol.AccessMode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * DFS API を対話的に試すデモ。サーバを起動してから実行する。
 *
 * <pre>
 * java -cp out dfs.app.DfsDemo
 *
 * &gt; open localhost:9000 memo.txt rw
 * &gt; read 5
 * &gt; write こんにちは
 * &gt; close
 * </pre>
 */
public class DfsDemo {

    private final DfsClient dfs = new DfsClient();
    private RemoteFileHandle handle;

    public static void main(String[] args) throws IOException {
        new DfsDemo().run();
    }

    private void run() throws IOException {
        System.out.println("DFS demo. 'help' でコマンド一覧を表示します。");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        while (true) {
            System.out.print(handle == null ? "> " : "[" + handle.path() + " @" + handle.position() + "] > ");
            String line = in.readLine();
            if (line == null) {
                if (handle != null && handle.isDirty()) {
                    System.err.println("入力が終了しました。手元の編集は保存されていません。");
                }
                break;
            }
            line = line.strip();
            if (line.isEmpty()) {
                continue;
            }
            String[] words = line.split("\\s+", 2);
            String rest = words.length > 1 ? words[1] : "";
            try {
                switch (words[0]) {
                    case "open" -> open(rest);
                    case "read" -> read(rest);
                    case "write" -> write(rest);
                    case "close" -> close();
                    case "stash" -> stash(rest);
                    case "status" -> status();
                    case "help" -> help();
                    case "quit", "exit" -> {
                        if (handle != null && handle.isDirty()) {
                            System.out.println("未保存の編集があります。先に close または stash を実行してください。");
                        } else {
                            return;
                        }
                    }
                    default -> System.out.println("不明なコマンドです。'help' を見てください。");
                }
            } catch (DfsException e) {
                System.out.println("エラー [" + e.kind() + "] " + e.getMessage());
            } catch (NumberFormatException e) {
                System.out.println("バイト数は数字で指定してください。");
            }
        }
    }

    private void open(String args) throws DfsException {
        if (handle != null) {
            System.out.println("先に close してください。編集を手元に退避する場合は stash <保存先> を使えます。");
            return;
        }
        String[] a = args.split("\\s+");
        if (a.length != 3) {
            System.out.println("使い方: open <サイト> <パス> <r|w|rw>");
            return;
        }
        AccessMode mode = switch (a[2]) {
            case "r" -> AccessMode.READ_ONLY;
            case "w" -> AccessMode.WRITE_ONLY;
            case "rw" -> AccessMode.READ_WRITE;
            default -> null;
        };
        if (mode == null) {
            System.out.println("モードは r / w / rw のどれかです。");
            return;
        }
        handle = dfs.open(a[0], a[1], mode);
        System.out.println("open しました: " + handle.size() + " バイトをキャッシュしました。");
    }

    private void read(String args) throws DfsException {
        if (!requireHandle()) {
            return;
        }
        int n = args.isEmpty() ? (int) Math.max(1, handle.size()) : Integer.parseInt(args.strip());
        byte[] buf = new byte[n];
        int got = dfs.read(handle, buf, 0, n);
        if (got == -1) {
            System.out.println("(EOF) ファイルの末尾です。");
        } else {
            System.out.println(got + " バイト読みました: \"" + new String(buf, 0, got, StandardCharsets.UTF_8) + "\"");
        }
    }

    private void write(String text) throws DfsException {
        if (!requireHandle()) {
            return;
        }
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int n = dfs.write(handle, data, 0, data.length);
        System.out.println(n + " バイト書きました（まだキャッシュだけです。close で書き戻します）。");
    }

    private void close() throws DfsException {
        if (!requireHandle()) {
            return;
        }
        CloseResult r = dfs.close(handle);
        if (r == CloseResult.VERSION_CONFLICT) {
            System.out.println("サーバの保存版が変わったため書き戻せません。stash <保存先> で編集を退避してから、open し直せます。");
            return;
        }
        System.out.println(r == CloseResult.SAVED
                ? "サーバに書き戻して閉じました。"
                : "変更がないので、通信せずに閉じました。");
        handle = null;
    }

    private void stash(String destination) throws DfsException {
        if (!requireHandle()) {
            return;
        }
        if (destination.isBlank()) {
            System.out.println("使い方: stash <ローカルの保存先>");
            return;
        }
        try {
            dfs.stash(handle, Path.of(destination));
            handle = null;
            System.out.println("手元の編集を " + destination + " に退避しました。open で最新版を取得できます。");
        } catch (FileAlreadyExistsException e) {
            System.out.println("保存先が既にあります。別のファイル名を指定してください。編集はキャッシュに残っています。");
        } catch (IOException | InvalidPathException e) {
            System.out.println("退避できませんでした。編集はキャッシュに残っています: " + e.getMessage());
        }
    }

    private void status() throws DfsException {
        if (!requireHandle()) {
            return;
        }
        System.out.println(handle + " size=" + handle.size() + " position=" + handle.position()
                + " dirty=" + handle.isDirty());
        if (handle.mode().canRead()) {
            System.out.println("キャッシュの内容: \"" + new String(handle.cachedContents(), StandardCharsets.UTF_8) + "\"");
        }
    }

    private boolean requireHandle() {
        if (handle == null) {
            System.out.println("先に open してください。");
            return false;
        }
        return true;
    }

    private static void help() {
        System.out.println("""
                open <サイト> <パス> <r|w|rw>  ファイルを開いてキャッシュする（例: open localhost:9000 memo.txt rw）
                read [バイト数]               現在位置から読む（省略するとファイル全体の長さ分）
                write <文字列>                現在位置から書く（キャッシュだけ）
                status                        ハンドルの状態を表示する（読み取り可能ならキャッシュの内容も表示）
                close                         閉じる（変更があればサーバへ書き戻す）
                stash <ローカルの保存先>       未保存の編集を新規ファイルへ退避して閉じる
                quit                          終了する""");
    }
}
