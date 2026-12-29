package dfs.server;

import dfs.protocol.ProtocolException;
import dfs.protocol.ResultCode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * ファイル処理の境界。RequestHandler はこのクラスを通してファイルを扱う。
 *
 * <p>同じ実パスに対する取得と保存を直列化する。Socket の送受信は排他区間の外で行う。</p>
 */
public class FileService {

    private final FileManager files;
    private final ConcurrentMap<Path, FileState> fileStates = new ConcurrentHashMap<>();

    private static final class FileState {
        private UUID version = UUID.randomUUID();
    }

    record Snapshot(byte[] contents, UUID version) {
    }

    public FileService(FileManager files) {
        this.files = files;
    }

    public FileManager files() {
        return files;
    }

    /** OPEN: ファイル全体を返す。存在しなければ FILE_NOT_FOUND（新規作成はしない）。 */
    public byte[] open(String path) throws IOException {
        return openSnapshot(path).contents();
    }

    Snapshot openSnapshot(String path) throws IOException {
        Path target = files.resolveExistingFile(path);
        FileState state = fileStates.computeIfAbsent(target, key -> new FileState());
        synchronized (state) {
            return new Snapshot(files.read(target), state.version);
        }
    }

    /**
     * CLOSE: ファイル全体を置き換える。内容は呼び出し前に完全に受信しておくこと。
     * open 後にサーバ上で削除されていた場合は FILE_NOT_FOUND（勝手に作り直さない）。
     */
    public void close(String path, byte[] data) throws IOException {
        close(path, data, null);
    }

    void close(String path, byte[] data, UUID expectedVersion) throws IOException {
        Path target = files.resolveExistingFile(path);
        FileState state = fileStates.computeIfAbsent(target, key -> new FileState());
        synchronized (state) {
            if (expectedVersion != null && !state.version.equals(expectedVersion)) {
                throw new ProtocolException(ResultCode.VERSION_CONFLICT, "file changed since open");
            }
            UUID nextVersion = UUID.randomUUID();
            files.write(target, data);
            state.version = nextVersion;
        }
    }
}
