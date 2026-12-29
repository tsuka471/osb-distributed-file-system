package dfs.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * ファイル処理の境界。RequestHandler はこのクラスを通してファイルを扱う。
 *
 * <p>同じ実パスに対する取得と保存を直列化する。Socket の送受信は排他区間の外で行う。</p>
 */
public class FileService {

    private final FileManager files;
    private final ConcurrentMap<Path, Object> fileLocks = new ConcurrentHashMap<>();

    public FileService(FileManager files) {
        this.files = files;
    }

    public FileManager files() {
        return files;
    }

    /** OPEN: ファイル全体を返す。存在しなければ FILE_NOT_FOUND（新規作成はしない）。 */
    public byte[] open(String path) throws IOException {
        Path target = files.resolveExistingFile(path);
        synchronized (fileLocks.computeIfAbsent(target, key -> new Object())) {
            return files.read(target);
        }
    }

    /**
     * CLOSE: ファイル全体を置き換える。内容は呼び出し前に完全に受信しておくこと。
     * open 後にサーバ上で削除されていた場合は FILE_NOT_FOUND（勝手に作り直さない）。
     */
    public void close(String path, byte[] data) throws IOException {
        Path target = files.resolveExistingFile(path);
        synchronized (fileLocks.computeIfAbsent(target, key -> new Object())) {
            files.write(target, data);
        }
    }
}
